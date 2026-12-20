package company.jace.record;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
//#if MC >= 26.4
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
//#else
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
//#endif

/**
 * Small pictures of recordings for the Recordings screen, with how long each runs. ffmpeg takes one
 * frame from a second in, a recording at a time, in the background; the picture is kept while
 * the game runs (and made again if the file changes).
 */
final class Thumbnails {
	private Thumbnails() {}

	static final int WIDTH = 192;
	static final int HEIGHT = 108;
	private static final Pattern DURATION = Pattern.compile("Duration: (\\d+):(\\d\\d):(\\d\\d)");

	/** A recording's picture (null id: ffmpeg couldn't make one) and length in seconds (-1: unknown). */
	record Thumb(Identifier id, int width, int height, long seconds) {}

	private static final Map<String, Thumb> done = new ConcurrentHashMap<>();
	private static final Set<String> asked = ConcurrentHashMap.newKeySet();
	private static final ExecutorService worker = Executors.newSingleThreadExecutor(r -> {
		Thread t = new Thread(r, "Jace Record thumbnails");
		t.setDaemon(true);
		t.setPriority(Thread.MIN_PRIORITY);
		return t;
	});
	private static int next;

	private static String key(Path file) {
		try {
			return file.toAbsolutePath() + "|" + Files.getLastModifiedTime(file).toMillis();
		} catch (IOException e) {
			return file.toAbsolutePath().toString();
		}
	}

	/** The recording's picture, or null while it's being made. */
	static Thumb get(Path file) {
		String key = key(file);
		Thumb t = done.get(key);
		if (t != null || !asked.add(key)) return t;
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) {
			done.put(key, new Thumb(null, 0, 0, -1));
			return null;
		}
		worker.execute(() -> make(ffmpeg, file, key));
		return null;
	}

	/** What ffmpeg gave for a recording: a PNG picture (or null) and its length in seconds (-1: unknown). */
	record Grab(byte[] png, long seconds) {}

	private static final Map<String, Grab> grabs = new ConcurrentHashMap<>();

	/** The recording's picture and length, made now if needed (blocks: call it off the game's thread). */
	static Grab grab(Path file) {
		String key = key(file);
		Grab g = grabs.get(key);
		if (g != null) return g;
		String ffmpeg = Ffmpeg.find();
		g = ffmpeg == null ? new Grab(null, -1) : run(ffmpeg, file);
		grabs.put(key, g);
		return g;
	}

	/** Makes a recording's picture and length in the background, to be ready when asked. */
	static void warm(Path file) {
		if (grabs.containsKey(key(file))) return;
		worker.execute(() -> grab(file));
	}

	/** The length in seconds if it's known already, else -1. */
	static long knownSeconds(Path file) {
		Grab g = grabs.get(key(file));
		return g == null ? -1 : g.seconds();
	}

	private static void make(String ffmpeg, Path file, String key) {
		Grab g = grabs.computeIfAbsent(key, k -> run(ffmpeg, file));
		Minecraft.getInstance().execute(() -> upload(key, g.png(), g.seconds()));
	}

	private static Grab run(String ffmpeg, Path file) {
		byte[] png = null;
		long seconds = -1;
		// a second in shows the game better than its first frame; a very short one has no second second
		for (String at : new String[] {"1", "0"}) {
			List<String> cmd = new ArrayList<>();
			if (Ffmpeg.LINUX) cmd.addAll(List.of("nice", "-n", "15"));
			cmd.addAll(List.of(ffmpeg, "-hide_banner", "-nostdin", "-ss", at, "-i", file.toString(), "-frames:v", "1",
					"-vf", "scale=" + WIDTH + ":" + HEIGHT + ":force_original_aspect_ratio=decrease",
					"-f", "image2pipe", "-c:v", "png", "-"));
			try {
				ProcessBuilder pb = new ProcessBuilder(cmd);
				Ffmpeg.cleanEnvironment(pb);
				Process p = pb.start();
				ByteArrayOutputStream err = new ByteArrayOutputStream();
				Thread errs = new Thread(() -> copy(p.getErrorStream(), err));
				errs.setDaemon(true);
				errs.start();
				ByteArrayOutputStream out = new ByteArrayOutputStream();
				copy(p.getInputStream(), out);
				p.waitFor();
				errs.join(2000);
				Matcher m = DURATION.matcher(err.toString(StandardCharsets.UTF_8));
				if (m.find()) {
					seconds = Long.parseLong(m.group(1)) * 3600 + Long.parseLong(m.group(2)) * 60 + Long.parseLong(m.group(3));
				}
				if (out.size() > 0) {
					png = out.toByteArray();
					break;
				}
			} catch (IOException e) {
				break;
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
				break;
			}
		}
		return new Grab(png, seconds);
	}

	private static void copy(InputStream in, ByteArrayOutputStream out) {
		byte[] buf = new byte[8192];
		try (in) {
			for (int n; (n = in.read(buf)) > 0; ) out.write(buf, 0, n);
		} catch (IOException ignored) {
		}
	}

	private static void upload(String key, byte[] png, long seconds) {
		if (png == null) {
			done.put(key, new Thumb(null, 0, 0, seconds));
			return;
		}
		try {
			NativeImage image = NativeImage.read(png);
			int w = image.getWidth();
			int h = image.getHeight();
			Identifier id = Identifier.fromNamespaceAndPath(JaceRecord.ID, "thumbnail/" + next++);
			//#if MC >= 26.4
			Minecraft.getInstance().getTextureManager().registerProvider(id,
					new ExternalTextureProvider(TextureResources.from2dImage(() -> "Jace Record thumbnail", image)));
			//#else
			Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Jace Record thumbnail", image));
			//#endif
			done.put(key, new Thumb(id, w, h, seconds));
		} catch (IOException | RuntimeException e) {
			Recorder.LOG.warn("Couldn't load a recording's picture", e);
			done.put(key, new Thumb(null, 0, 0, seconds));
		}
	}

	/** Draws a picture scaled into the box (x, y, w, h). */
	static void draw(GuiGraphicsExtractor g, Thumb t, int x, int y, int w, int h) {
		blit(g, t.id(), x, y, w, h, t.width(), t.height());
	}

	/** Draws a whole texture (tw × th) scaled into the box (x, y, w, h). */
	static void blit(GuiGraphicsExtractor g, Identifier id, int x, int y, int w, int h, int tw, int th) {
		//#if MC >= 26.4
		g.blit(GuiPipeline.TEXTURED, id, x, y, 0, 0, w, h, tw, th, tw, th);
		//#else
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, w, h, tw, th, tw, th);
		//#endif
	}

	/** Drops a recording's picture (it was renamed, deleted or saved again). */
	static void forget(Path file) {
		String prefix = file.toAbsolutePath() + "|";
		Set<String> gone = new HashSet<>();
		for (String k : done.keySet()) if (k.startsWith(prefix) || k.equals(file.toAbsolutePath().toString())) gone.add(k);
		grabs.keySet().removeIf(k -> k.startsWith(prefix));
		for (String k : gone) {
			Thumb t = done.remove(k);
			asked.remove(k);
			if (t != null && t.id() != null) Minecraft.getInstance().getTextureManager().release(t.id());
		}
	}
}
