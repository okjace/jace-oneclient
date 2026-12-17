package company.jace.record;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.Minecraft;

/**
 * Hands a recording to Jace Design. Its desktop app takes `--import <video>` and makes a new
 * video design from it (the app serves the file to its Create page, which uploads it). A Jace
 * Design from before that only opens on its Create page, so then the recordings folder opens
 * too, for dragging the video in, and its location is copied.
 */
final class JaceDesign {
	private JaceDesign() {}

	static final String SITE = "https://jace-design.vercel.app";
	static final String CREATE = SITE + "/new";

	enum Result {
		/** The app is making a video design from the recording. */
		IMPORTING,
		/** An older app opened on its Create page; the video has to be dragged in. */
		CREATE_PAGE,
		/** No app: the website opened in the browser; the video has to be dragged in. */
		BROWSER,
	}

	/** Starts the hand-over on another thread; done gets the result on the game's thread. */
	static void open(Path recording, Consumer<Result> done) {
		Minecraft mc = Minecraft.getInstance();
		mc.keyboardHandler.setClipboard(recording.toAbsolutePath().toString());
		Thread t = new Thread(() -> {
			Result result = launch(recording);
			mc.execute(() -> {
				if (result == Result.BROWSER) Blaze3D.openUri(URI.create(CREATE));
				if (result != Result.IMPORTING) Blaze3D.openPath(recording.getParent());
				done.accept(result);
			});
		}, "Jace Record: open Jace Design");
		t.setDaemon(true);
		t.start();
	}

	private static Result launch(Path recording) {
		File exe = findApp();
		if (exe == null) return Result.BROWSER;
		boolean imports = canImport(exe);
		List<String> cmd = new ArrayList<>(List.of(exe.getAbsolutePath()));
		if (imports) cmd.addAll(List.of("--import", recording.toAbsolutePath().toString()));
		cmd.add(CREATE); // an app without --import opens this page instead
		try {
			ProcessBuilder pb = new ProcessBuilder(cmd)
					.redirectOutput(ProcessBuilder.Redirect.DISCARD)
					.redirectError(ProcessBuilder.Redirect.DISCARD);
			Ffmpeg.cleanEnvironment(pb);
			pb.start();
			return imports ? Result.IMPORTING : Result.CREATE_PAGE;
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't start Jace Design at {}", exe, e);
			return Result.BROWSER;
		}
	}

	/** This Jace Design lists --import in its --help. */
	private static boolean canImport(File exe) {
		try {
			ProcessBuilder pb = new ProcessBuilder(exe.getAbsolutePath(), "--help").redirectErrorStream(true);
			Ffmpeg.cleanEnvironment(pb);
			Process p = pb.start();
			String out;
			try (InputStream in = p.getInputStream()) {
				out = new String(in.readNBytes(16_384), StandardCharsets.UTF_8);
			}
			if (!p.waitFor(20, TimeUnit.SECONDS)) p.destroy();
			return out.contains("--import");
		} catch (IOException | InterruptedException e) {
			return false;
		}
	}

	/** The installed Jace Design desktop app, if there is one. */
	static File findApp() {
		String home = System.getProperty("user.home");
		String os = System.getProperty("os.name", "").toLowerCase();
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
}
