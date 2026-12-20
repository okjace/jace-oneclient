package company.jace.record;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Makes a new video from the parts of a recording that the editor kept, joined in order. The
 * original stays as it was; the new one is "<name> (edited).mp4" beside it. Runs ffmpeg in the
 * background, gently (nice), and reports how far it has got.
 */
final class Exporter {
	/** A kept part, in seconds. */
	record Part(double from, double to) {}

	private final Path file;
	private final List<Part> parts;
	private final boolean sound;
	private volatile float progress;
	private volatile boolean done;
	private volatile String problem;
	private volatile Path result;
	private volatile Process process;

	Exporter(Path file, List<Part> parts, boolean sound) {
		this.file = file;
		this.parts = List.copyOf(parts);
		this.sound = sound;
	}

	float progress() {
		return progress;
	}

	boolean done() {
		return done;
	}

	/** Why it failed, or null. */
	String problem() {
		return problem;
	}

	Path result() {
		return result;
	}

	void cancel() {
		Process p = process;
		if (p != null) p.destroy();
		problem = "Cancelled.";
	}

	void start(Runnable whenDone) {
		Thread t = new Thread(() -> {
			try {
				run();
			} catch (IOException e) {
				problem = e.getMessage();
			} catch (InterruptedException e) {
				problem = "Stopped.";
				Thread.currentThread().interrupt();
			}
			done = true;
			whenDone.run();
		}, "Jace Record export");
		t.setDaemon(true);
		t.start();
	}

	private void run() throws IOException, InterruptedException {
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) throw new IOException("Exporting needs ffmpeg.");
		if (parts.isEmpty()) throw new IOException("Every part is cut out: keep at least one.");
		String base = file.getFileName().toString().replaceFirst("(?i)\\.mp4$", "");
		Path out = file.resolveSibling(base + " (edited).mp4");
		for (int i = 2; Files.exists(out); i++) out = file.resolveSibling(base + " (edited " + i + ").mp4");
		Path temp = file.resolveSibling("." + out.getFileName() + ".part");

		StringBuilder graph = new StringBuilder();
		StringBuilder join = new StringBuilder();
		double total = 0;
		for (int i = 0; i < parts.size(); i++) {
			Part p = parts.get(i);
			total += p.to() - p.from();
			graph.append(String.format(Locale.ROOT, "[0:v]trim=%.3f:%.3f,setpts=PTS-STARTPTS[v%d];", p.from(), p.to(), i));
			join.append("[v").append(i).append(']');
			if (sound) {
				graph.append(String.format(Locale.ROOT, "[0:a]atrim=%.3f:%.3f,asetpts=PTS-STARTPTS[a%d];", p.from(), p.to(), i));
				join.append("[a").append(i).append(']');
			}
		}
		graph.append(join).append("concat=n=").append(parts.size()).append(":v=1:a=").append(sound ? 1 : 0)
				.append(sound ? "[v][a]" : "[v]");

		List<String> cmd = new ArrayList<>();
		if (Ffmpeg.LINUX) cmd.addAll(List.of("nice", "-n", "10"));
		cmd.addAll(List.of(ffmpeg, "-hide_banner", "-loglevel", "error", "-nostdin", "-y", "-i", file.toString(),
				"-filter_complex", graph.toString(), "-map", "[v]"));
		if (sound) cmd.addAll(List.of("-map", "[a]", "-c:a", "aac", "-b:a", "160k"));
		cmd.addAll(List.of("-c:v", "libx264", "-preset", "veryfast", "-crf", "20", "-pix_fmt", "yuv420p",
				"-movflags", "+faststart", "-progress", "pipe:1", "-f", "mp4", temp.toString()));
		ProcessBuilder pb = new ProcessBuilder(cmd);
		Ffmpeg.cleanEnvironment(pb);
		Path log = file.getParent().getParent().resolve("logs").resolve("jace-record-export.log");
		Files.createDirectories(log.getParent());
		pb.redirectError(log.toFile());
		Process p = pb.start();
		process = p;
		try (BufferedReader in = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.US_ASCII))) {
			for (String line; (line = in.readLine()) != null; ) {
				if (line.startsWith("out_time_us=")) {
					try {
						double s = Long.parseLong(line.substring(12).trim()) / 1e6;
						progress = (float) Math.max(0, Math.min(1, s / total));
					} catch (NumberFormatException ignored) {
					}
				}
			}
		}
		int code = p.waitFor();
		if (problem != null) {
			Files.deleteIfExists(temp);
			return;
		}
		if (code != 0 || !Files.exists(temp)) {
			Files.deleteIfExists(temp);
			throw new IOException("ffmpeg couldn't make it. See logs/jace-record-export.log.");
		}
		Files.move(temp, out, StandardCopyOption.ATOMIC_MOVE);
		progress = 1;
		result = out;
	}
}
