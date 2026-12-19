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
	static final String[] SOUNDS = {"No sound", "Computer sound", "Computer sound and microphone", "Microphone only"};
	/** Index into SOUNDS. */
	static int sound = 1;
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
		sound = index(p.getProperty("sound"), SOUNDS.length, 1);
		encoder = index(p.getProperty("encoder"), ENCODERS.length, 0);
		titleButton = !"false".equals(p.getProperty("titleButton"));
	}

	static void save() {
		Properties p = new Properties();
		p.setProperty("frameRate", String.valueOf(frameRate));
		p.setProperty("quality", String.valueOf(quality));
		p.setProperty("showDot", String.valueOf(showDot));
		p.setProperty("showTime", String.valueOf(showTime));
		p.setProperty("sound", String.valueOf(sound));
		p.setProperty("encoder", String.valueOf(encoder));
		p.setProperty("titleButton", String.valueOf(titleButton));
		try {
			Files.createDirectories(file().getParent());
			try (Writer out = Files.newBufferedWriter(file(), StandardCharsets.UTF_8)) {
				p.store(out, "Jace Record (frameRate: 0 = 24, 1 = 30, 2 = 60 a second; quality: 0 = small, 1 = balanced, 2 = sharp; sound: 0 none, 1 computer, 2 computer and microphone, 3 microphone; encoder: 0 graphics card when it can, 1 processor)");
			}
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't save Jace Record's settings", e);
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
