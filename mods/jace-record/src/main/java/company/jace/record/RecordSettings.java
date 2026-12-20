package company.jace.record;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;

import net.fabricmc.loader.api.FabricLoader;

/** Jace Record's settings, kept in config/jace-record.properties (and shown on its OneConfig page). */
final class RecordSettings {
	private RecordSettings() {}

	static final String[] FRAME_RATES = {"24 a second", "30 a second", "60 a second"};
	private static final int[] FPS = {24, 30, 60};
	static final String[] QUALITIES = {"Small files (720p)", "Balanced (1080p)", "Sharp (full size)"};
	private static final int[] CRF = {28, 23, 18};
	private static final int[] MAX_WIDTH = {1280, 1920, 0};

	/** Index into FRAME_RATES. */
	static int frameRate = 1;
	/** Index into QUALITIES. */
	static int quality = 1;
	static boolean showDot = true;
	static boolean showTime = true;
	static boolean titleButton = true;
	/** How to record: -1 not asked yet, 0 a video (like OBS), 1 a replay of the world (like Flashback). */
	static int style = -1;
	/** Record what the computer plays (the game, music, a call). */
	static boolean computerSound = true;
	/** Record a microphone too. */
	static boolean microphone = false;
	/** Which microphone (its PulseAudio/PipeWire name); empty: the computer's default one. */
	static String micName = "";
	/** Where the indicator is, set in OneConfig's HUD editor (GUI pixels; NaN: the top right corner). */
	static float hudX = Float.NaN;
	static float hudY = Float.NaN;
	static float hudScale = 1;
	static final String[] ENCODERS = {"Graphics card when it can (lighter)", "Processor (x264)"};
	/** Index into ENCODERS. */
	static int encoder = 0;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("jace-record.properties");
	}

	static void load() {
		Properties p = new Properties();
		try (Reader in = Files.newBufferedReader(file(), StandardCharsets.UTF_8)) {
			p.load(in);
		} catch (IOException e) {
			return; // not saved yet: the defaults
		}
		frameRate = index(p.getProperty("frameRate"), FRAME_RATES.length, 1);
		quality = index(p.getProperty("quality"), QUALITIES.length, 1);
		showDot = !"false".equals(p.getProperty("showDot"));
		showTime = !"false".equals(p.getProperty("showTime"));
		if (p.getProperty("computerSound") != null || p.getProperty("microphone") != null) {
			computerSound = !"false".equals(p.getProperty("computerSound"));
			microphone = "true".equals(p.getProperty("microphone"));
		} else {
			// before: one "sound" choice (0 none, 1 computer, 2 computer and microphone, 3 microphone)
			int sound = index(p.getProperty("sound"), 4, 1);
			computerSound = sound == 1 || sound == 2;
			microphone = sound == 2 || sound == 3;
		}
		micName = p.getProperty("micName", "").strip();
		style = p.getProperty("style") == null ? -1 : index(p.getProperty("style"), 2, 0);
		hudX = number(p.getProperty("hudX"), Float.NaN);
		hudY = number(p.getProperty("hudY"), Float.NaN);
		hudScale = Math.max(0.5f, Math.min(4, number(p.getProperty("hudScale"), 1)));
		encoder = index(p.getProperty("encoder"), ENCODERS.length, 0);
		titleButton = !"false".equals(p.getProperty("titleButton"));
	}

	static void save() {
		Properties p = new Properties();
		p.setProperty("frameRate", String.valueOf(frameRate));
		p.setProperty("quality", String.valueOf(quality));
		p.setProperty("showDot", String.valueOf(showDot));
		p.setProperty("showTime", String.valueOf(showTime));
		p.setProperty("computerSound", String.valueOf(computerSound));
		p.setProperty("microphone", String.valueOf(microphone));
		p.setProperty("micName", micName);
		if (style >= 0) p.setProperty("style", String.valueOf(style));
		if (!Float.isNaN(hudX) && !Float.isNaN(hudY)) {
			p.setProperty("hudX", String.valueOf(hudX));
			p.setProperty("hudY", String.valueOf(hudY));
		}
		p.setProperty("hudScale", String.valueOf(hudScale));
		p.setProperty("encoder", String.valueOf(encoder));
		p.setProperty("titleButton", String.valueOf(titleButton));
		try {
			Files.createDirectories(file().getParent());
			try (Writer out = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
				p.store(out, "Jace Record (frameRate: 0 = 24, 1 = 30, 2 = 60 a second; quality: 0 = small, 1 = balanced, 2 = sharp; micName: empty for the default microphone; encoder: 0 graphics card when it can, 1 processor)");
			}
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't save Jace Record's settings", e);
		}
	}

	private static float number(String value, float fallback) {
		try {
			float f = Float.parseFloat(value == null ? "" : value.trim());
			return Float.isFinite(f) ? f : fallback;
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	private static int index(String value, int count, int fallback) {
		try {
			int i = Integer.parseInt(value == null ? "" : value.trim());
			return i >= 0 && i < count ? i : fallback;
		} catch (NumberFormatException e) {
			return fallback;
		}
	}

	/** The sound input ffmpeg records from. */
	static String micSource() {
		return micName.isEmpty() ? "@DEFAULT_SOURCE@" : micName;
	}

	/** A Bluetooth headset's microphone: opening it switches the headset to call mode. */
	static boolean bluetooth(String source) {
		return source != null && source.startsWith("bluez_");
	}

	static int fps() {
		return FPS[frameRate];
	}

	/** x264's quality number: lower is sharper and bigger. */
	static int crf() {
		return CRF[quality];
	}

	/** The widest a video gets (0: the window's own size). */
	static int maxWidth() {
		return MAX_WIDTH[quality];
	}
}
