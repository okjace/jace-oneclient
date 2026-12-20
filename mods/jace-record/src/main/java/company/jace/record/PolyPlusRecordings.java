package company.jace.record;

import java.io.IOException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import com.mojang.blaze3d.Blaze3D;

import org.polyfrost.polyplus.compat.replay.RecordingState;
import org.polyfrost.polyplus.compat.replay.ReplayEntry;
import org.polyfrost.polyplus.compat.replay.ReplayProvider;

import net.minecraft.client.Minecraft;

/**
 * Jace Record's recordings in Poly+'s lobby: on the Play page, "Replays" (next to Singleplayer and
 * Multiplayer) lists them with their pictures, length and size, plays one, opens the folder, and
 * starts and stops recording, in the lobby's own look. Only loaded from inside Poly+ (see
 * mixin/PolyPlusReplaysMixin), and only added when this Poly+ asks for nothing it doesn't answer.
 */
public final class PolyPlusRecordings implements ReplayProvider {
	private static final PolyPlusRecordings INSTANCE = new PolyPlusRecordings();
	private static List<?> lastIn;
	private static List<Object> lastOut;
	private static Boolean fits;

	/** Poly+'s providers with Jace Record's added (the same list object each time it's asked). */
	@SuppressWarnings("unchecked")
	public static synchronized <T> List<T> with(List<T> providers) {
		if (providers == null || !fits()) return providers;
		if (providers == lastIn) return (List<T>) lastOut;
		List<Object> out = new ArrayList<>(providers);
		out.add(INSTANCE);
		lastIn = providers;
		lastOut = List.copyOf(out);
		return (List<T>) lastOut;
	}

	/** Every method this Poly+'s ReplayProvider needs is one this class has. */
	private static boolean fits() {
		if (fits == null) {
			boolean ok = true;
			for (Method m : ReplayProvider.class.getMethods()) {
				if (!Modifier.isAbstract(m.getModifiers())) continue;
				try {
					PolyPlusRecordings.class.getMethod(m.getName(), m.getParameterTypes());
				} catch (NoSuchMethodException e) {
					ok = false;
					Recorder.LOG.warn("Poly+ asks recordings for {}, which Jace Record doesn't have: not adding them to its lobby", m.getName());
				}
			}
			fits = ok;
		}
		return fits;
	}

	private static void onGame(Runnable r) {
		Minecraft.getInstance().execute(r);
	}

	@Override
	public String getId() {
		return "jace_record";
	}

	@Override
	public String getName() {
		return "Jace Record";
	}

	@Override
	public boolean getAvailable() {
		return true;
	}

	@Override
	public boolean getInReplay() {
		return false;
	}

	@Override
	public List<ReplayEntry> list() {
		List<ReplayEntry> list = new ArrayList<>();
		Path recording = Recorder.current();
		List<Path> files = new ArrayList<>();
		for (Path dir : Recorder.folders()) {
			if (!Files.isDirectory(dir)) continue;
			try (Stream<Path> s = Files.list(dir)) {
				s.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".mp4") && Files.isRegularFile(p))
						.filter(p -> !p.equals(recording))
						.forEach(files::add);
			} catch (IOException e) {
				Recorder.LOG.warn("Couldn't list recordings in {}", dir, e);
			}
		}
		files.sort(Comparator.comparingLong(PolyPlusRecordings::modified).reversed());
		for (Path p : files) {
			String name = p.getFileName().toString().replaceFirst("(?i)\\.mp4$", "");
			// the length comes from making its picture: known once that's been made (in the background)
			long seconds = Thumbnails.knownSeconds(p);
			if (seconds < 0) Thumbnails.warm(p);
			Long millis = seconds >= 0 ? seconds * 1000 : null;
			long size;
			try {
				size = Files.size(p);
			} catch (IOException e) {
				size = 0;
			}
			list.add(new ReplayEntry(this, p, name, p.startsWith(Recorder.screenFolder()) ? "Screen recording" : "Video recording", millis, modified(p), size,
					() -> Thumbnails.grab(p).png(), true, null));
		}
		return list;
	}

	private static long modified(Path p) {
		try {
			return Files.getLastModifiedTime(p).toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	@Override
	public void watch(ReplayEntry entry) {
		Path p = entry.getPath();
		if (p != null) onGame(() -> Mc.setScreen(new VideoScreen(Mc.screen(), p, false)));
	}

	@Override
	public void openFolder() {
		onGame(() -> {
			try {
				Files.createDirectories(Recorder.folder());
			} catch (IOException ignored) {
			}
			Blaze3D.openPath(Recorder.folder());
		});
	}

	@Override
	public void openNativeBrowser() {
		onGame(() -> Mc.setScreen(new RecordingsScreen(Mc.screen())));
	}

	@Override
	public RecordingState getRecording() {
		return Recorder.recording() ? new RecordingState(false, Recorder.seconds() * 1000) : null;
	}

	@Override
	public boolean getCanStart() {
		return !Recorder.recording();
	}

	@Override
	public boolean getCanPause() {
		return false;
	}

	@Override
	public boolean getCanDiscard() {
		return false;
	}

	@Override
	public List<String> getControlKeyPrefixes() {
		return List.of("key.jace_record");
	}

	@Override
	public String getFinishLabel() {
		return "Stop recording";
	}

	@Override
	public void start() {
		onGame(() -> {
			if (!Recorder.recording()) Recorder.toggle();
		});
	}

	@Override
	public void setPaused(boolean paused) {
	}

	@Override
	public void finish() {
		onGame(() -> {
			if (Recorder.recording()) Recorder.toggle();
		});
	}

	@Override
	public void discard() {
		finish();
	}
}
