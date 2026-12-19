package company.jace.record;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.time.temporal.ChronoUnit;

/**
 * Deleting a recording moves it to the Trash where there is one (the freedesktop.org Trash on
 * Linux, which file managers show), so it can be brought back. Elsewhere it's deleted.
 */
final class Trash {
	private Trash() {}

	/** Returns true if it went to the Trash, false if it was deleted. */
	static boolean remove(Path file) throws IOException {
		String os = System.getProperty("os.name", "").toLowerCase();
		if (os.contains("linux")) {
			String data = System.getenv("XDG_DATA_HOME");
			Path trash = (data != null && !data.isEmpty() ? Paths.get(data) : Paths.get(System.getProperty("user.home"), ".local", "share")).resolve("Trash");
			Path files = trash.resolve("files");
			Path info = trash.resolve("info");
			Files.createDirectories(files);
			Files.createDirectories(info);
			String name = file.getFileName().toString();
			String base = name;
			for (int i = 2; Files.exists(files.resolve(name)) || Files.exists(info.resolve(name + ".trashinfo")); i++) {
				name = base + "." + i;
			}
			String when = LocalDateTime.now().truncatedTo(ChronoUnit.SECONDS).format(DateTimeFormatter.ISO_LOCAL_DATE_TIME);
			Files.writeString(info.resolve(name + ".trashinfo"), "[Trash Info]\nPath=" + encode(file.toAbsolutePath().toString())
					+ "\nDeletionDate=" + when + "\n", StandardCharsets.UTF_8);
			try {
				Files.move(file, files.resolve(name));
			} catch (IOException e) {
				Files.deleteIfExists(info.resolve(name + ".trashinfo"));
				throw e;
			}
			return true;
		}
		Files.delete(file);
		return false;
	}

	/** Percent-encodes a path the way .trashinfo files want it. */
	private static String encode(String path) {
		StringBuilder out = new StringBuilder();
		for (byte b : path.getBytes(StandardCharsets.UTF_8)) {
			int c = b & 0xFF;
			if ((c >= 'a' && c <= 'z') || (c >= 'A' && c <= 'Z') || (c >= '0' && c <= '9') || "/-_.~".indexOf(c) >= 0) {
				out.append((char) c);
			} else {
				out.append('%').append(String.format("%02X", c));
			}
		}
		return out.toString();
	}
}
