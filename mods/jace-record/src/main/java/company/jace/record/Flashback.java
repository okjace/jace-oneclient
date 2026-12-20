package company.jace.record;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * The Flashback mod, for "replay" style recording: it records the world itself, so the camera can
 * go anywhere afterwards. Reached by name (as Poly+ does), so Jace Record works without it.
 */
final class Flashback {
	private Flashback() {}

	private static final String MAIN = "com.moulberry.flashback.Flashback";
	private static final String SELECT = "com.moulberry.flashback.screen.select_replay.SelectReplayScreen";

	static boolean installed() {
		return FabricLoader.getInstance().isModLoaded("flashback");
	}

	private static Class<?> main() throws ClassNotFoundException {
		return Class.forName(MAIN, true, Flashback.class.getClassLoader());
	}

	private static Field recorder;
	private static boolean looked;

	/** Flashback is recording a replay now. */
	static boolean recording() {
		if (!looked) {
			looked = true;
			if (installed()) {
				try {
					Field f = main().getField("RECORDER");
					if (Modifier.isStatic(f.getModifiers())) recorder = f;
				} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
					Recorder.LOG.warn("Flashback has no RECORDER: {}", e.toString());
				}
			}
		}
		if (recorder == null) return false;
		try {
			return recorder.get(null) != null;
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	private static boolean call(String name) {
		try {
			Method m = main().getMethod(name);
			m.invoke(null);
			return true;
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			Recorder.LOG.warn("Flashback's {} didn't work: {}", name, e.toString());
			return false;
		}
	}

	/** Starts a replay recording; says why not if it can't. */
	static void start() {
		if (!installed()) {
			Mc.toast("Flashback isn't in this game", "Add the Flashback mod in the launcher, or choose video recording on Jace Record's page.");
			return;
		}
		if (Minecraft.getInstance().level == null) {
			Mc.toast("Join a world first", "Replays record a world, so they start once you're in one.");
			return;
		}
		if (call("startRecordingReplay")) Mc.toast("Recording a replay", "Flashback is recording the world. Press the record key again to finish.");
	}

	static void finish() {
		if (call("finishRecordingReplay")) Mc.toast("Replay saved", "Watch and edit it in Flashback's replays (or Play, Replays in the lobby).");
	}

	/** Flashback's own list of replays, where they open in the game; false if it can't be opened. */
	static boolean openReplays(Screen parent) {
		if (!installed()) return false;
		try {
			Class<?> c = Class.forName(SELECT, true, Flashback.class.getClassLoader());
			for (Constructor<?> k : c.getConstructors()) {
				Class<?>[] p = k.getParameterTypes();
				if (p.length == 1 && p[0].isAssignableFrom(Screen.class)) {
					Mc.setScreen((Screen) k.newInstance(parent));
					return true;
				}
			}
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			Recorder.LOG.warn("Couldn't open Flashback's replays: {}", e.toString());
		}
		return false;
	}
}
