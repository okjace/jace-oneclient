package company.jace.screenshots;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.Minecraft;

/** What the buttons do: copy the picture, and open it in Jace Design. */
final class Actions {
	private Actions() {}

	static final String DESIGN_SITE = "https://jace-design.vercel.app";
	static final String DESIGN_CREATE = DESIGN_SITE + "/new";

	/**
	 * Puts the picture itself on the clipboard (Minecraft runs without Java's desktop clipboard,
	 * so it's the system's own tool: wl-copy or xclip on Linux, osascript on macOS, PowerShell
	 * on Windows). Without one, the file's location is copied instead.
	 */
	static void copy(Path file, Consumer<String> done) {
		run("Jace Screenshots: copy", () -> copyNow(file), ok -> {
			if (!ok) Minecraft.getInstance().keyboardHandler.setClipboard(file.toAbsolutePath().toString());
			done.accept(ok ? "Copied" : "Copied its location");
		});
	}

	/** Copies the picture; true if it worked. Off the game's thread. */
	static boolean copyNow(Path file) {
		String path = file.toAbsolutePath().toString();
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		if (os.contains("win")) {
			return exec(List.of("powershell", "-NoProfile", "-STA", "-Command",
				"Add-Type -AssemblyName System.Windows.Forms,System.Drawing; "
					+ "$i=[System.Drawing.Image]::FromFile($env:JACE_SHOT); [System.Windows.Forms.Clipboard]::SetImage($i); $i.Dispose()"),
				path, null);
		}
		if (os.contains("mac")) {
			return exec(List.of("osascript", "-e",
				"set the clipboard to (read (POSIX file (system attribute \"JACE_SHOT\")) as «class PNGf»)"), path, null);
		}
		if (System.getenv("WAYLAND_DISPLAY") != null && exec(List.of("wl-copy", "--type", "image/png"), path, file)) {
			return true;
		}
		return exec(List.of("xclip", "-selection", "clipboard", "-t", "image/png", "-i", path), path, null);
	}

	/** Runs a command (the picture's path in JACE_SHOT, or the file on its input); true if it ended well. */
	private static boolean exec(List<String> cmd, String path, Path input) {
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.DISCARD);
			if (input != null) pb.redirectInput(input.toFile());
			pb.environment().put("JACE_SHOT", path);
			cleanEnvironment(pb);
			Process p = pb.start();
			if (!p.waitFor(10, TimeUnit.SECONDS)) {
				// wl-copy and xclip stay to hand the picture out; the copy worked
				return true;
			}
			return p.exitValue() == 0;
		} catch (IOException | InterruptedException e) {
			return false;
		}
	}

	/**
	 * Opens the picture in Jace Design: its desktop app's `--import <file>` when that takes
	 * pictures (its --help says so), else Jace Design opens on its Create page (the app, or the
	 * website) with the screenshots folder beside it and the picture copied, to drop or paste in.
	 */
	static void jaceDesign(Path file, Consumer<String> done) {
		run("Jace Screenshots: Jace Design", () -> {
			File exe = findDesign();
			if (exe != null && importsPictures(exe)) {
				return start(List.of(exe.getAbsolutePath(), "--import", file.toAbsolutePath().toString(), DESIGN_CREATE)) ? 2 : 0;
			}
			boolean app = exe != null && start(List.of(exe.getAbsolutePath(), DESIGN_CREATE));
			copyNow(file);
			return app ? 1 : 0;
		}, how -> {
			if (how == 2) {
				done.accept("Opening in Jace Design");
				return;
			}
			if (how == 0) Blaze3D.openUri(URI.create(DESIGN_CREATE));
			Blaze3D.openPath(file.getParent());
			done.accept("Drop it into Jace Design");
		});
	}

	static void openFolder() {
		try {
			Files.createDirectories(Shots.folder());
		} catch (IOException e) {
			// opened anyway
		}
		Blaze3D.openPath(Shots.folder());
	}

	private static boolean start(List<String> cmd) {
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd)
				.redirectOutput(ProcessBuilder.Redirect.DISCARD)
				.redirectError(ProcessBuilder.Redirect.DISCARD);
			cleanEnvironment(pb);
			pb.start();
			return true;
		} catch (IOException e) {
			return false;
		}
	}

	/** This Jace Design's --help says its --import takes pictures (today's takes only videos). */
	private static boolean importsPictures(File exe) {
		try {
			ProcessBuilder pb = new ProcessBuilder(exe.getAbsolutePath(), "--help").redirectErrorStream(true);
			cleanEnvironment(pb);
			Process p = pb.start();
			String out;
			try (InputStream in = p.getInputStream()) {
				out = new String(in.readNBytes(16_384), StandardCharsets.UTF_8).toLowerCase(Locale.ROOT);
			}
			if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroy();
			for (String line : out.split("\n")) {
				if (line.contains("--import") && (line.contains("picture") || line.contains("image") || line.contains("png"))) return true;
			}
			return false;
		} catch (IOException | InterruptedException e) {
			return false;
		}
	}

	/** The installed Jace Design desktop app, if there is one (the places Jace Record looks too). */
	static File findDesign() {
		String home = System.getProperty("user.home");
		String os = System.getProperty("os.name", "").toLowerCase(Locale.ROOT);
		List<File> candidates = new ArrayList<>();
		if (os.contains("win")) {
			String local = System.getenv("LOCALAPPDATA");
			if (local != null) {
				candidates.add(new File(local, "Programs/JaceDesign/JaceDesign.exe"));
				candidates.add(new File(local, "JaceDesign/JaceDesign.exe"));
			}
		} else if (os.contains("mac")) {
			candidates.add(new File("/Applications/Jace Design.app/Contents/MacOS/Jace Design"));
			candidates.add(new File(home, "Applications/Jace Design.app/Contents/MacOS/Jace Design"));
		} else {
			candidates.add(new File(home, ".local/bin/jace-design"));
			candidates.add(new File(home, "Applications/JaceDesign.AppImage"));
			File[] more = new File(home, "Applications").listFiles((dir, name) ->
				name.startsWith("JaceDesign") && name.endsWith(".AppImage"));
			if (more != null) candidates.addAll(List.of(more));
		}
		for (File f : candidates) {
			if (f.isFile() && f.canExecute()) return f;
		}
		return null;
	}

	/** The game's own libraries mustn't leak into other programs. */
	private static void cleanEnvironment(ProcessBuilder pb) {
		pb.environment().remove("LD_LIBRARY_PATH");
		pb.environment().remove("LD_PRELOAD");
	}

	/** Work on its own thread, then the answer on the game's thread. */
	static <T> void run(String name, java.util.function.Supplier<T> work, Consumer<T> then) {
		Minecraft mc = Minecraft.getInstance();
		Thread t = new Thread(() -> {
			T result = work.get();
			mc.execute(() -> then.accept(result));
		}, name);
		t.setDaemon(true);
		t.start();
	}
}
