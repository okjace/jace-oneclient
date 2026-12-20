package company.jace.record;

import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;
import java.util.List;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.GpuFormat;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;

import net.minecraft.ChatFormatting;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.ClickEvent;
import net.minecraft.network.chat.Component;

/**
 * Records the game, in a world or in the menus. After each frame is drawn (see MinecraftMixin), up
 * to the chosen frame rate (RecordSettings), the
 * picture is copied from the graphics card into a buffer; once the card is done, its pixels go to
 * a writer thread that feeds them to ffmpeg. Slow frames are repeated so the video keeps time.
 */
final class Recorder {
	private Recorder() {}

	static final Logger LOG = LoggerFactory.getLogger("Jace Record");
	private static final int GPU_BUFFERS = 3;
	private static final int CPU_FRAMES = 4;
	private static final DateTimeFormatter NAME = DateTimeFormatter.ofPattern("yyyy-MM-dd_HH.mm.ss");

	private static Session session;
	/** Recordings stopped but still being finished by ffmpeg. */
	private static volatile int saving;
	/** When the last recording started or stopped (for the indicator's fade). */
	static volatile long changedAt;

	static boolean recording() {
		return session != null;
	}

	/** ffmpeg has started and frames are going in (before that: "Starting"). */
	static boolean rolling() {
		Session s = session;
		return s != null && s.ready;
	}

	static boolean saving() {
		return saving > 0;
	}

	/** How long the recording that's going has run, in seconds (0 when none is). */
	static long seconds() {
		Session s = session;
		return s == null || !s.ready ? 0 : (System.nanoTime() - s.start) / 1_000_000_000L;
	}

	/** The microphone is in this recording. */
	static boolean hasMic() {
		Session s = session;
		return s != null && s.micSource != null;
	}

	static boolean micMuted() {
		Session s = session;
		return s != null && s.muted;
	}

	/** The microphone's loudness just now, 0 (silent) to 1 (as loud as it goes). */
	static float micLevel() {
		Session s = session;
		Meter m = s == null ? null : s.meter;
		return m == null ? 0 : m.level();
	}

	/** Mutes or unmutes the microphone (for every program, as the system does it). */
	static void toggleMute() {
		Session s = session;
		if (s == null || s.micSource == null) {
			Mc.toast("No microphone", "Turn on Microphone on Jace Record's page (Right Shift), then record.");
			return;
		}
		s.setMuted(!s.muted);
	}

	/** The file being recorded to now, or null. */
	static Path current() {
		Session s = session;
		return s == null ? null : s.file;
	}

	/** The record key: stops what's recording, or starts the way the player chose (asking the first time). */
	static void toggle() {
		if (session != null) {
			stop(null);
		} else if (Flashback.recording()) {
			Flashback.finish();
		} else if (RecordSettings.style < 0) {
			Mc.setScreen(new StyleScreen(Mc.screen(), true));
		} else if (RecordSettings.style == 1) {
			Flashback.start();
		} else {
			start();
		}
	}

	/** The folder recordings go in: "recordings" in the game folder. */
	static Path folder() {
		return Minecraft.getInstance().gameDirectory.toPath().resolve("recordings");
	}

	/** Where the Jace Record app (whole-screen recordings) saves: Videos/Jace Record. */
	static Path screenFolder() {
		String home = System.getProperty("user.home");
		String os = System.getProperty("os.name", "").toLowerCase(java.util.Locale.ROOT);
		Path videos;
		if (os.contains("mac")) videos = Path.of(home, "Movies");
		else if (os.contains("win")) videos = Path.of(home, "Videos");
		else videos = xdgVideos(home);
		return videos.resolve("Jace Record");
	}

	private static Path xdgVideos(String home) {
		String config = System.getenv("XDG_CONFIG_HOME");
		Path dirs = (config != null && !config.isEmpty() ? Path.of(config) : Path.of(home, ".config")).resolve("user-dirs.dirs");
		try {
			for (String line : java.nio.file.Files.readAllLines(dirs)) {
				line = line.trim();
				if (!line.startsWith("XDG_VIDEOS_DIR=")) continue;
				String v = line.substring("XDG_VIDEOS_DIR=".length()).replace("\"", "").replace("$HOME", home);
				if (!v.isEmpty() && !v.equals(home) && !v.equals(home + "/")) return Path.of(v);
			}
		} catch (java.io.IOException | RuntimeException ignored) {
		}
		return Path.of(home, "Videos");
	}

	/** Every folder with recordings: the game's, then the Jace Record app's. */
	static List<Path> folders() {
		return List.of(folder(), screenFolder());
	}

	private static void start() {
		String ffmpeg = Ffmpeg.find();
		if (ffmpeg == null) {
			Mc.toast("Can't record", "Recording needs ffmpeg. Install it, then try again.");
			return;
		}
		Minecraft mc = Minecraft.getInstance();
		RenderTarget target = mc.gameRenderer.mainRenderTarget();
		GpuTexture texture = target.getColorTexture();
		if (texture == null || texture.getFormat() != GpuFormat.RGBA8_UNORM) {
			Mc.toast("Can't record", "The game's picture isn't in a format Jace Record can read.");
			return;
		}
		try {
			Path dir = folder();
			Files.createDirectories(dir);
			String name = LocalDateTime.now().format(NAME);
			Path file = dir.resolve(name + ".mp4");
			for (int i = 2; Files.exists(file); i++) file = dir.resolve(name + "_" + i + ".mp4");
			Path log = mc.gameDirectory.toPath().resolve("logs").resolve("jace-record-ffmpeg.log");
			Files.createDirectories(log.getParent());
			session = new Session(ffmpeg, file, log, target.width, target.height);
			changedAt = System.nanoTime();
		} catch (IOException e) {
			LOG.error("Couldn't start recording", e);
			Mc.toast("Can't record", "ffmpeg didn't start: " + e.getMessage());
		}
	}

	/** Stops recording; the video is finished on another thread and announced when saved. */
	static void stop(String why) {
		Session s = session;
		if (s == null) return;
		session = null;
		changedAt = System.nanoTime();
		saving++;
		s.finish(why);
	}

	/** When the game closes: stop and give ffmpeg a few seconds to finish the file. */
	static void stopAndWait() {
		Session s = session;
		stop(null);
		if (s != null) s.join(15_000);
	}

	/** Called on the render thread after each frame has been drawn. */
	static void onFrame() {
		Session s = session;
		if (s == null) return;
		try {
			s.capture(Minecraft.getInstance().gameRenderer.mainRenderTarget());
		} catch (RuntimeException e) {
			LOG.error("Recording failed", e);
			stop("Recording stopped because of an error: " + e.getMessage());
		}
	}

	private record Frame(byte[] pixels, long index) {}

	private static final Frame END = new Frame(null, -1);

	private static final class Session {
		final Path file;
		final int width;
		final int height;
		final int size;
		final String micSource;
		final Path levelFile;
		volatile Process ffmpeg;
		volatile OutputStream out;
		final Thread writer;
		/** ffmpeg is running; frames are taken from here on. */
		volatile boolean ready;
		volatile long start;
		volatile boolean muted;
		volatile Meter meter;
		final int fps = RecordSettings.fps();
		final long frameNanos = 1_000_000_000L / fps;
		final GpuBuffer[] buffers = new GpuBuffer[GPU_BUFFERS];
		final boolean[] busy = new boolean[GPU_BUFFERS];
		final BlockingQueue<byte[]> spare = new ArrayBlockingQueue<>(CPU_FRAMES);
		final BlockingQueue<Frame> frames = new LinkedBlockingQueue<>();
		volatile int allocated;
		long nextIndex;
		volatile long endIndex = -1;
		volatile String stopReason;
		volatile String writeError;
		volatile boolean finished;

		Session(String ffmpegPath, Path file, Path log, int width, int height) throws IOException {
			this.file = file;
			this.width = width;
			this.height = height;
			this.size = width * height * 4;
			this.micSource = RecordSettings.microphone && Ffmpeg.canUseMicrophone() ? RecordSettings.micSource() : null;
			this.levelFile = micSource == null ? null
					: Path.of(System.getProperty("java.io.tmpdir"), "jace-record-level-" + ProcessHandle.current().pid() + ".txt");
			// ffmpeg starts on this thread, so the game doesn't stop for it
			this.writer = new Thread(() -> {
				// the frames' memory is made here too, not in the game's frame
				for (int i = 0; i < CPU_FRAMES; i++) spare.offer(new byte[size]);
				allocated = CPU_FRAMES;
				try {
					if (levelFile != null) Files.deleteIfExists(levelFile);
					ffmpeg = Ffmpeg.start(ffmpegPath, width, height, fps, file, log, micSource, levelFile);
					out = ffmpeg.getOutputStream();
				} catch (IOException e) {
					LOG.error("Couldn't start ffmpeg", e);
					writeError = e.getMessage();
					Minecraft.getInstance().execute(() -> {
						if (session == this) stop("ffmpeg didn't start: " + e.getMessage());
						saving--;
						Mc.toast("Can't record", "ffmpeg didn't start: " + e.getMessage());
					});
					return;
				}
				start = System.nanoTime();
				ready = true;
				if (levelFile != null) startMeter();
				write();
			}, "Jace Record writer");
			writer.setDaemon(true);
			writer.start();
		}

		/** Reads the microphone's loudness, which ffmpeg writes to levelFile. */
		private void startMeter() {
			meter = new Meter(levelFile);
		}

		void setMuted(boolean on) {
			muted = on;
			Ffmpeg.setSourceMute(micSource, on);
		}

		/** Copies this frame off the graphics card, if it's time for one and there's room. */
		void capture(RenderTarget target) {
			if (finished) return;
			if (target.width != width || target.height != height) {
				stop("The window changed size, so the recording stopped. Start it again to keep going.");
				return;
			}
			if (!ready) {
				// while ffmpeg starts, make the graphics card's buffers, one a frame, so none comes all at once
				for (int i = 0; i < GPU_BUFFERS; i++) {
					if (buffers[i] == null) {
						buffers[i] = RenderSystem.getDevice().createBuffer(() -> "Jace Record frame",
								GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
						break;
					}
				}
				return;
			}
			if (!ffmpeg.isAlive() || writeError != null) {
				stop("ffmpeg stopped. See logs/jace-record-ffmpeg.log (a microphone that isn't there, say).");
				return;
			}
			long index = (System.nanoTime() - start) / frameNanos;
			if (index < nextIndex) return;
			int slot = -1;
			for (int i = 0; i < GPU_BUFFERS; i++) {
				if (!busy[i]) {
					slot = i;
					break;
				}
			}
			if (slot < 0) return; // the card is behind; this frame is repeated in the video instead
			GpuTexture texture = target.getColorTexture();
			if (texture == null) return;
			if (buffers[slot] == null) {
				buffers[slot] = RenderSystem.getDevice().createBuffer(() -> "Jace Record frame",
						GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
			}
			GpuBuffer buffer = buffers[slot];
			busy[slot] = true;
			nextIndex = index + 1;
			int s = slot;
			Runnable copied = () -> {
				try {
					if (!finished) read(buffer, index);
				} finally {
					busy[s] = false;
					if (finished) closeBuffers();
				}
			};
			//#if MC >= 26.4
			RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture, buffer, 0, 0);
			RenderSystem.queueFencedTask(copied);
			//#else
			RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture, buffer, 0, copied, 0);
			//#endif
		}

		private void read(GpuBuffer buffer, long index) {
			byte[] pixels = spare.poll();
			if (pixels == null && allocated < CPU_FRAMES) {
				pixels = new byte[size];
				allocated++;
			}
			if (pixels == null) return; // ffmpeg is behind; this frame is repeated instead
			try (GpuBufferSlice.MappedView view = buffer.map(true, false)) {
				view.data().get(0, pixels, 0, size);
			}
			frames.add(new Frame(pixels, index));
		}

		/** The writer thread: frames in order, each one repeated until the next one's time. */
		private void write() {
			byte[] last = null;
			long written = 0;
			try {
				while (true) {
					Frame f = frames.take();
					if (f == END) break;
					byte[] fill = last != null ? last : f.pixels;
					while (written < f.index) {
						out.write(fill, 0, size);
						written++;
					}
					out.write(f.pixels, 0, size);
					written++;
					if (last != null) spare.offer(last);
					last = f.pixels;
				}
				if (last != null) {
					while (written < endIndex) {
						out.write(last, 0, size);
						written++;
					}
				}
			} catch (IOException e) {
				writeError = e.getMessage();
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
			try {
				out.close();
			} catch (IOException ignored) {
			}
			if (meter != null) meter.stop();
			if (muted) Ffmpeg.setSourceMute(micSource, false); // as it was before
			boolean done;
			try {
				done = ffmpeg.waitFor(60, TimeUnit.SECONDS);
			} catch (InterruptedException e) {
				done = false;
			}
			if (!done) ffmpeg.destroy();
			boolean ok = done && ffmpeg.exitValue() == 0 && written > 0 && Files.exists(file);
			long frameCount = written;
			try {
				if (levelFile != null) Files.deleteIfExists(levelFile);
			} catch (IOException ignored) {
			}
			Minecraft.getInstance().execute(() -> {
				saving--;
				changedAt = System.nanoTime();
				saved(ok, frameCount);
			});
		}

		void finish(String why) {
			finished = true;
			stopReason = why;
			endIndex = ready ? (System.nanoTime() - start) / frameNanos : 0;
			frames.add(END);
			closeBuffers();
		}

		private void closeBuffers() {
			for (int i = 0; i < GPU_BUFFERS; i++) {
				if (buffers[i] != null && !busy[i]) {
					buffers[i].close();
					buffers[i] = null;
				}
			}
		}

		void join(long millis) {
			try {
				writer.join(millis);
			} catch (InterruptedException e) {
				Thread.currentThread().interrupt();
			}
		}

		private void saved(boolean ok, long frameCount) {
			if (!ok && frameCount == 0 && writeError == null) {
				Mc.toast("Recording not saved", stopReason != null ? stopReason : "It stopped before anything was recorded.");
				try {
					Files.deleteIfExists(file);
				} catch (IOException ignored) {
				}
				return;
			}
			if (!ok) {
				LOG.warn("Recording to {} failed ({} frames written, write error: {})", file, frameCount, writeError);
				Mc.toast("Recording not saved", stopReason != null ? stopReason
						: "ffmpeg couldn't make the video. See logs/jace-record-ffmpeg.log.");
				return;
			}
			long seconds = frameCount / fps;
			String name = file.getFileName().toString();
			String key = JaceRecord.keyName(JaceRecord.recordingsKey).getString();
			Path saved = file;
			boolean shown = OneConfigPage.notify("Recording saved",
					name + " (" + Indicator.time(seconds) + ")" + (stopReason != null ? ". " + stopReason : ""), false,
					new String[] {"Watch", "Edit"},
					new Runnable[] {() -> Mc.setScreen(new VideoScreen(Mc.screen(), saved, false)),
							() -> JaceDesignScreen.edit(Mc.screen(), saved)});
			if (!shown) {
				Indicator.notice("Saved  " + Indicator.time(seconds), "Press " + key + " to see it", Indicator.GREEN);
				if (stopReason != null) Mc.toast("Recording saved", stopReason);
			}
			Thumbnails.forget(file);
			if (Mc.screen() instanceof RecordingsScreen screen) screen.reload();
			Mc.chat(Component.literal("Saved recording (" + seconds / 60 + ":" + String.format("%02d", seconds % 60) + "): ")
					.append(Component.literal(name).withStyle(ChatFormatting.UNDERLINE)
							.withStyle(style -> style.withClickEvent(new ClickEvent.OpenFile(file.toAbsolutePath()))))
					.append(Component.literal(" — press " + key + " for Recordings.").withStyle(ChatFormatting.GRAY)));
		}
	}
}
