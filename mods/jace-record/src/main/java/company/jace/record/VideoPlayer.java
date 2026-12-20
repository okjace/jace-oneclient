package company.jace.record;

import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Plays a video inside the game. ffmpeg decodes it in real time: the picture comes back as frames
 * (shown by VideoScreen through a VideoTexture) and the sound goes straight to the speakers
 * (PulseAudio/PipeWire). Pausing stops ffmpeg; playing or seeking starts it again at that point.
 */
final class VideoPlayer {
	static final int FPS = 30;
	private static final Pattern DURATION = Pattern.compile("Duration: (\\d+):(\\d\\d):(\\d\\d(?:\\.\\d+)?)");
	private static final Pattern SIZE = Pattern.compile("Video: .*?, (\\d{2,5})x(\\d{2,5})");

	/** A video's length, size and whether it has sound. */
	record Info(double seconds, int width, int height, boolean sound) {}

	/** Asks ffmpeg about a video (blocks briefly). Null if it isn't a video ffmpeg can read. */
	static Info probe(String ffmpeg, Path file) {
		try {
			ProcessBuilder pb = new ProcessBuilder(ffmpeg, "-hide_banner", "-nostdin", "-i", file.toString());
			Ffmpeg.cleanEnvironment(pb);
			pb.redirectErrorStream(true);
			Process p = pb.start();
			String text = new String(p.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
			p.waitFor();
			Matcher d = DURATION.matcher(text);
			Matcher s = SIZE.matcher(text);
			if (!d.find() || !s.find()) return null;
			double seconds = Integer.parseInt(d.group(1)) * 3600 + Integer.parseInt(d.group(2)) * 60 + Double.parseDouble(d.group(3));
			return new Info(seconds, Integer.parseInt(s.group(1)), Integer.parseInt(s.group(2)), text.contains("Audio:"));
		} catch (IOException | NumberFormatException e) {
			return null;
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			return null;
		}
	}

	/** Volume for all playback, 0 to 1. */
	static float volume = 1;

	final Path file;
	final Info info;
	/** The size frames are decoded at: at most 1280 wide, to keep the computer light. */
	final int width;
	final int height;
	private final int frameSize;
	private final String ffmpeg;

	private Process process;
	private int generation;
	private volatile double startAt;
	private volatile long frames;
	private volatile byte[] latest;
	private byte[] shown;
	private volatile boolean playing;

	VideoPlayer(String ffmpeg, Path file, Info info) {
		this.ffmpeg = ffmpeg;
		this.file = file;
		this.info = info;
		int w = Math.min(1280, info.width());
		int h = Math.max(2, Math.round(info.height() * (w / (float) info.width())));
		this.width = w / 2 * 2;
		this.height = h / 2 * 2;
		this.frameSize = width * height * 4;
	}

	boolean playing() {
		return playing;
	}

	/** Where playback is, in seconds. */
	double position() {
		return Math.min(info.seconds(), startAt + (playing ? frames / (double) FPS : 0));
	}

	void play() {
		if (playing) return;
		double at = position();
		if (at >= info.seconds() - 0.05) at = 0; // at the end: from the start again
		launch(at, true);
	}

	void pause() {
		if (!playing) return;
		double at = position();
		stopProcess();
		startAt = at;
		frames = 0;
		playing = false;
	}

	void toggle() {
		if (playing) pause();
		else play();
	}

	/** Goes to a point; keeps playing if it was, else shows that frame. */
	void seek(double seconds) {
		double at = Math.max(0, Math.min(info.seconds(), seconds));
		boolean was = playing;
		stopProcess();
		playing = false;
		startAt = at;
		frames = 0;
		launch(at, was);
	}

	/** The newest frame if it hasn't been taken yet, else null. Call on the game's thread. */
	byte[] takeFrame() {
		byte[] f = latest;
		if (f == null || f == shown) return null;
		shown = f;
		return f;
	}

	void close() {
		stopProcess();
		playing = false;
	}

	private synchronized void stopProcess() {
		generation++;
		if (process != null) process.destroy();
		process = null;
	}

	private synchronized void launch(double at, boolean realtime) {
		int gen = ++generation;
		if (process != null) process.destroy();
		List<String> cmd = new ArrayList<>();
		cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin"));
		if (realtime) cmd.add("-re");
		cmd.addAll(List.of("-ss", String.format(java.util.Locale.ROOT, "%.3f", at), "-i", file.toString(),
				"-map", "0:v:0", "-vf", "scale=" + width + ":" + height, "-r", String.valueOf(FPS)));
		if (!realtime) cmd.addAll(List.of("-frames:v", "1"));
		cmd.addAll(List.of("-f", "rawvideo", "-pix_fmt", "rgba", "pipe:1"));
		if (realtime && info.sound() && Ffmpeg.LINUX && volume > 0) {
			cmd.addAll(List.of("-map", "0:a:0", "-af", String.format(java.util.Locale.ROOT, "volume=%.2f", volume),
					"-f", "pulse", "-name", "Jace Record", "Replay"));
		}
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd);
			Ffmpeg.cleanEnvironment(pb);
			pb.redirectError(ProcessBuilder.Redirect.DISCARD);
			Process p = pb.start();
			process = p;
			startAt = at;
			frames = 0;
			playing = realtime;
			Thread t = new Thread(() -> read(p, gen, realtime), "Jace Record player");
			t.setDaemon(true);
			t.start();
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't play {}", file, e);
			playing = false;
		}
	}

	private void read(Process p, int gen, boolean realtime) {
		byte[][] buffers = {new byte[frameSize], new byte[frameSize], new byte[frameSize]};
		int slot = 0;
		try (InputStream in = p.getInputStream()) {
			while (true) {
				byte[] buf = buffers[slot];
				if (in.readNBytes(buf, 0, frameSize) < frameSize) break;
				if (gen != generation) return;
				latest = buf;
				slot = (slot + 1) % buffers.length;
				if (realtime) frames++;
			}
		} catch (IOException ignored) {
		}
		synchronized (this) {
			if (gen != generation || !realtime) return;
			// played to the end
			startAt = info.seconds();
			frames = 0;
			playing = false;
			process = null;
		}
	}
}
