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
 */
final class Ffmpeg {
	private Ffmpeg() {}

	private static final boolean WINDOWS = System.getProperty("os.name", "").toLowerCase().contains("win");
	private static String found;
	private static boolean looked;
	private static Boolean x264;

	/** The ffmpeg program, or null when there is none. */
	static synchronized String find() {
		if (looked && found != null) return found;
		looked = true;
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

	/** H.264 if this ffmpeg has it (it plays everywhere), else plain MPEG-4. */
	private static synchronized boolean hasX264(String ffmpeg) {
		if (x264 == null) {
			try {
				Process p = new ProcessBuilder(ffmpeg, "-hide_banner", "-encoders").redirectErrorStream(true).start();
				String out;
				try (InputStream in = p.getInputStream()) {
					out = new String(in.readAllBytes(), StandardCharsets.UTF_8);
				}
				p.waitFor(10, TimeUnit.SECONDS);
				x264 = out.contains("libx264");
			} catch (IOException | InterruptedException e) {
				x264 = false;
			}
		}
		return x264;
	}

	/** Starts ffmpeg reading raw RGBA frames (bottom row first) from its input and writing an MP4. */
	static Process start(String ffmpeg, int width, int height, int fps, Path out, Path log) throws IOException {
		List<String> cmd = new ArrayList<>();
		if (!WINDOWS && new File("/usr/bin/nice").canExecute()) {
			cmd.addAll(List.of("/usr/bin/nice", "-n", "10"));
		}
		cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-y",
				"-f", "rawvideo", "-pix_fmt", "rgba", "-s", width + "x" + height, "-r", String.valueOf(fps),
				"-i", "-",
				// the game's picture is upside down; also keep it at most 1920 wide, with even sizes
				"-vf", "vflip,scale='trunc(min(1920,iw)/2)*2':-2"));
		if (hasX264(ffmpeg)) {
			cmd.addAll(List.of("-c:v", "libx264", "-preset", "ultrafast", "-crf", "23", "-pix_fmt", "yuv420p"));
		} else {
			cmd.addAll(List.of("-c:v", "mpeg4", "-q:v", "4", "-pix_fmt", "yuv420p"));
		}
		cmd.addAll(List.of("-movflags", "+faststart", out.toString()));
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
