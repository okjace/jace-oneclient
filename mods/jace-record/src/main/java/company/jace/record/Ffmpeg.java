package company.jace.record;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * Finds the ffmpeg already on the computer; recordings are encoded by it, so nothing is
 * bundled with the mod. On Linux and macOS it runs at a lower priority, to keep the game smooth.
 * When the game starts, a short check in the background finds what this ffmpeg can do here:
 * encode on the graphics card (VAAPI, NVENC) and record the computer's sound (PulseAudio or
 * PipeWire). Anything that doesn't work is simply not used.
 */
final class Ffmpeg {
	private Ffmpeg() {}

	private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
	static final boolean LINUX = System.getProperty("os.name", "").toLowerCase().contains("linux");
	private static String found;

	/** What the background check found (until it's done: nothing extra, so plain x264, no sound). */
	private static volatile boolean x264;
	private static volatile String vaapiDevice;
	private static volatile boolean nvenc;
	private static volatile boolean pulse;
	/** ffmpeg can read PulseAudio/PipeWire inputs (microphones). */
	private static volatile boolean pulseInput;
	private static volatile boolean checked;

	/** The ffmpeg program, or null when there is none. */
	static synchronized String find() {
		if (found != null && new File(found).canExecute()) return found;
		String exe = WINDOWS ? "ffmpeg.exe" : "ffmpeg";
		List<String> dirs = new ArrayList<>();
		String path = System.getenv("PATH");
		if (path != null) dirs.addAll(List.of(path.split(File.pathSeparator)));
		dirs.addAll(List.of("/usr/bin", "/usr/local/bin", "/opt/homebrew/bin", "/opt/local/bin",
				System.getProperty("user.home") + "/.local/bin"));
		for (String dir : dirs) {
			if (dir.isEmpty()) continue;
			File f = new File(dir, exe);
			if (f.isFile() && f.canExecute()) {
				found = f.getAbsolutePath();
				return found;
			}
		}
		return null;
	}

	/** Runs the check in the background, once, when the game starts. */
	static void checkInBackground() {
		Thread t = new Thread(Ffmpeg::check, "Jace Record: ffmpeg check");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		t.start();
	}

	private static void check() {
		String ffmpeg = find();
		if (ffmpeg == null) return;
		String encoders = output(List.of(ffmpeg, "-hide_banner", "-encoders"));
		x264 = encoders.contains("libx264");
		if (LINUX && encoders.contains("h264_vaapi")) {
			File[] nodes = new File("/dev/dri").listFiles((dir, name) -> name.startsWith("renderD"));
			if (nodes != null) {
				for (File node : nodes) {
					if (works(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-vaapi_device", node.getPath(),
							"-f", "lavfi", "-i", "color=c=black:s=256x144:d=0.2",
							"-vf", "format=nv12,hwupload", "-c:v", "h264_vaapi", "-f", "null", "-"))) {
						vaapiDevice = node.getPath();
						break;
					}
				}
			}
		}
		if (encoders.contains("h264_nvenc") && (WINDOWS || new File("/proc/driver/nvidia").exists())) {
			nvenc = works(List.of(ffmpeg, "-hide_banner", "-loglevel", "error",
					"-f", "lavfi", "-i", "color=c=black:s=256x144:d=0.2", "-c:v", "h264_nvenc", "-f", "null", "-"));
		}
		// only the computer's sound is tried here: opening a microphone can switch a Bluetooth
		// headset into its low-quality call mode, so that waits until someone picks it
		if (LINUX && output(List.of(ffmpeg, "-hide_banner", "-devices")).contains(" pulse ")) {
			pulseInput = true;
			pulse = works(List.of(ffmpeg, "-hide_banner", "-loglevel", "error",
					"-f", "pulse", "-i", "@DEFAULT_MONITOR@", "-t", "0.1", "-f", "null", "-"));
		}
		checked = true;
		Recorder.LOG.info("ffmpeg at {}: x264 {}, VAAPI {}, NVENC {}, sound {}", ffmpeg, x264, vaapiDevice, nvenc, pulse);
	}

	private static String output(List<String> cmd) {
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd).redirectErrorStream(true);
			cleanEnvironment(pb);
			Process p = pb.start();
			String out;
			try (InputStream in = p.getInputStream()) {
				out = new String(in.readAllBytes(), StandardCharsets.UTF_8);
			}
			p.waitFor(10, TimeUnit.SECONDS);
			return out;
		} catch (IOException | InterruptedException e) {
			return "";
		}
	}

	private static boolean works(List<String> cmd) {
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD)
					.redirectError(ProcessBuilder.Redirect.DISCARD);
			cleanEnvironment(pb);
			Process p = pb.start();
			if (!p.waitFor(10, TimeUnit.SECONDS)) {
				p.destroyForcibly();
				return false;
			}
			return p.exitValue() == 0;
		} catch (IOException | InterruptedException e) {
			return false;
		}
	}

	/** This computer can record its own sound. */
	static boolean canRecordSound() {
		return pulse;
	}

	/** ffmpeg here can take a microphone (Linux, PulseAudio or PipeWire). */
	static boolean canUseMicrophone() {
		return LINUX && (pulseInput || !checked);
	}

	/** A microphone (or other sound input) on this computer. */
	record Source(String name, String description) {}

	/** The computer's microphones and other sound inputs (not the "monitor" copies of its outputs). */
	static List<Source> sources() {
		List<Source> list = new ArrayList<>();
		if (!LINUX) return list;
		String text = output(List.of("pactl", "list", "sources"));
		String name = null;
		for (String raw : text.split("\n")) {
			String line = raw.strip();
			if (line.startsWith("Source #")) {
				name = null;
			} else if (line.startsWith("Name:")) {
				name = line.substring(5).strip();
			} else if (line.startsWith("Description:") && name != null) {
				if (!name.endsWith(".monitor")) list.add(new Source(name, line.substring(12).strip()));
				name = null;
			}
		}
		return list;
	}

	/** Listens to a microphone without recording, writing its loudness to levelFile (for a test). */
	static Process listen(String ffmpeg, String source, Path levelFile) throws IOException {
		List<String> cmd = new ArrayList<>();
		if (LINUX) cmd.addAll(List.of("nice", "-n", "10"));
		cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-f", "pulse", "-i", source,
				"-af", "astats=metadata=1:reset=1,ametadata=mode=print:key=lavfi.astats.Overall.Peak_level:file="
						+ levelFile.toString().replace("\\", "/").replace(":", "\\:"),
				"-f", "null", "-"));
		ProcessBuilder pb = new ProcessBuilder(cmd);
		cleanEnvironment(pb);
		pb.redirectErrorStream(true);
		pb.redirectOutput(ProcessBuilder.Redirect.DISCARD);
		return pb.start();
	}

	/** Mutes or unmutes a sound input for the whole computer (in the background). */
	static void setSourceMute(String source, boolean mute) {
		if (source == null) return;
		Thread t = new Thread(() -> {
			if (!works(List.of("pactl", "set-source-mute", source, mute ? "1" : "0"))) {
				Recorder.LOG.warn("Couldn't {} the microphone {} (is pactl installed?)", mute ? "mute" : "unmute", source);
			}
		}, "Jace Record: microphone mute");
		t.setDaemon(true);
		t.start();
	}

	/** Where encoding happens, for the settings page and the log. */
	static String encoderName() {
		if (!checked) return "checking";
		if (vaapiDevice != null) return "graphics card (VAAPI)";
		if (nvenc) return "graphics card (NVENC)";
		return x264 ? "processor (x264)" : "processor (MPEG-4)";
	}

	/**
	 * Starts ffmpeg reading raw RGBA frames (bottom row first) from its input and writing an MP4,
	 * with the sound RecordSettings asks for, if this computer can record it.
	 */
	static Process start(String ffmpeg, int width, int height, int fps, Path out, Path log,
			String micSource, Path levelFile) throws IOException {
		int crf = RecordSettings.crf();
		int maxWidth = RecordSettings.maxWidth();
		boolean card = RecordSettings.encoder == 0;
		String vaapi = card ? vaapiDevice : null;
		boolean useNvenc = card && vaapi == null && nvenc;
		boolean computerSound = pulse && RecordSettings.computerSound;
		boolean mic = micSource != null;

		List<String> cmd = new ArrayList<>();
		if (!WINDOWS && new File("/usr/bin/nice").canExecute()) {
			cmd.addAll(List.of("/usr/bin/nice", "-n", "10"));
		}
		cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y"));
		if (vaapi != null) cmd.addAll(List.of("-vaapi_device", vaapi));
		cmd.addAll(List.of("-f", "rawvideo", "-pix_fmt", "rgba", "-s", width + "x" + height,
				"-r", String.valueOf(fps), "-i", "-"));
		int inputs = 1;
		if (computerSound) {
			cmd.addAll(List.of("-f", "pulse", "-i", "@DEFAULT_MONITOR@"));
			inputs++;
		}
		if (mic) {
			cmd.addAll(List.of("-f", "pulse", "-i", micSource));
			inputs++;
		}

		// the game's picture is upside down; also keep it at most maxWidth wide, with even sizes
		String video = "[0:v]vflip," + (maxWidth > 0 ? "scale='trunc(min(" + maxWidth + ",iw)/2)*2':-2"
				: "scale='trunc(iw/2)*2':'trunc(ih/2)*2'");
		if (vaapi != null) video += ",format=nv12,hwupload";
		String graph = video + "[v]";
		if (mic) {
			// the microphone also goes to a meter: its loudness, written to levelFile for the indicator
			int m = inputs - 1;
			String meter = levelFile == null ? "" : ";[meter]astats=metadata=1:reset=1,ametadata=mode=print:key=lavfi.astats.Overall.Peak_level:file="
					+ levelFile.toString().replace("\\", "/").replace(":", "\\:") + ",anullsink";
			graph += ";[" + m + ":a]" + (levelFile == null ? "anull" : "asplit=2") + "[mic]" + (levelFile == null ? "" : "[meter]") + meter;
			graph += computerSound ? ";[1:a][mic]amix=inputs=2:duration=longest:normalize=0[a]" : ";[mic]anull[a]";
		}
		cmd.addAll(List.of("-filter_complex", graph, "-map", "[v]"));
		if (mic) {
			cmd.addAll(List.of("-map", "[a]"));
		} else if (computerSound) {
			cmd.addAll(List.of("-map", "1:a"));
		}

		if (vaapi != null) {
			cmd.addAll(List.of("-c:v", "h264_vaapi", "-qp", String.valueOf(crf)));
		} else if (useNvenc) {
			cmd.addAll(List.of("-c:v", "h264_nvenc", "-preset", "p4", "-rc", "vbr", "-cq", String.valueOf(crf), "-pix_fmt", "yuv420p"));
		} else if (x264 || !checked) {
			cmd.addAll(List.of("-c:v", "libx264", "-preset", "ultrafast", "-crf", String.valueOf(crf), "-pix_fmt", "yuv420p"));
		} else {
			cmd.addAll(List.of("-c:v", "mpeg4", "-q:v", "4", "-pix_fmt", "yuv420p"));
		}
		if (inputs > 1) {
			// the sound never ends by itself: stop with the picture
			cmd.addAll(List.of("-c:a", "aac", "-b:a", "160k", "-shortest"));
		}
		cmd.addAll(List.of("-movflags", "+faststart", out.toString()));
		Recorder.LOG.info("Recording with {}{}", encoderName(), inputs > 1 ? ", with sound" : ", no sound");
		ProcessBuilder pb = new ProcessBuilder(cmd)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.to(log.toFile()));
		cleanEnvironment(pb);
		return pb.start();
	}

	/** Programs we start get the user's own libraries, not ones a launcher pointed the game at. */
	static void cleanEnvironment(ProcessBuilder pb) {
		pb.environment().remove("LD_LIBRARY_PATH");
		pb.environment().remove("LD_PRELOAD");
	}
}
