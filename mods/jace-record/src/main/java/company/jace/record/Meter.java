package company.jace.record;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * How loud a microphone is just now. ffmpeg writes the loudest point of each moment to a small
 * file (its astats filter); this reads the file's end a dozen times a second.
 */
final class Meter {
	private final Path file;
	private volatile boolean running = true;
	private volatile float level;

	Meter(Path file) {
		this.file = file;
		Thread t = new Thread(this::run, "Jace Record microphone meter");
		t.setDaemon(true);
		t.start();
	}

	/** 0 (silent, or quieter than -60 dB) to 1 (as loud as it goes). */
	float level() {
		return level;
	}

	void stop() {
		running = false;
		level = 0;
	}

	private void run() {
		byte[] tail = new byte[256];
		while (running) {
			try {
				Thread.sleep(80);
				if (!Files.exists(file)) continue;
				try (RandomAccessFile f = new RandomAccessFile(file.toFile(), "r")) {
					long length = f.length();
					int n = (int) Math.min(tail.length, length);
					f.seek(length - n);
					f.readFully(tail, 0, n);
					String text = new String(tail, 0, n, StandardCharsets.US_ASCII);
					int at = text.lastIndexOf("Peak_level=");
					if (at < 0) continue;
					int end = text.indexOf('\n', at);
					if (end < 0) continue;
					String db = text.substring(at + "Peak_level=".length(), end).trim();
					double value = db.contains("inf") ? -90 : Double.parseDouble(db);
					if (running) level = (float) Math.max(0, Math.min(1, (value + 60) / 60));
				}
			} catch (InterruptedException e) {
				return;
			} catch (IOException | NumberFormatException ignored) {
			}
		}
	}
}
