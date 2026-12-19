package company.jace.zoom;

import net.minecraft.client.Minecraft;

/** How far in the camera is right now, gliding toward where the key says it should be. */
public final class Zoom {
	private Zoom() {}

	/** Zoomed in now (held, or toggled on). */
	static boolean active;
	/** Where it's going while active (Settings.zoom, changed by scrolling). */
	static float wanted = Settings.zoom;
	/** Where it is now: 1 is no zoom. */
	private static float now = 1f;
	private static long lastFrame;
	private static Boolean cinematicBefore;

	static void start() {
		if (active) return;
		active = true;
		if (Settings.resetScroll || wanted < 1f) wanted = Settings.zoom;
		if (Settings.cinematic) {
			Minecraft mc = Minecraft.getInstance();
			cinematicBefore = mc.options.smoothCamera;
			mc.options.smoothCamera = true;
		}
	}

	static void stop() {
		if (!active) return;
		active = false;
		if (cinematicBefore != null) {
			Minecraft.getInstance().options.smoothCamera = cinematicBefore;
			cinematicBefore = null;
		}
	}

	/** A scroll while zoomed in: one step in (up) or out (down). */
	public static boolean scroll(double amount) {
		if (!active || !Settings.scroll || amount == 0) return false;
		float step = Math.max(1.01f, Settings.scrollStep);
		wanted = (float) (wanted * Math.pow(step, Math.signum(amount)));
		wanted = Math.max(1f, Math.min(Math.max(1f, Settings.maxZoom), wanted));
		return true;
	}

	/** The zoom for this frame (once a frame, from the camera's field of view). */
	public static float frame() {
		long t = System.nanoTime();
		float seconds = lastFrame == 0 ? 1 : (t - lastFrame) / 1e9f;
		lastFrame = t;
		float target = active ? Math.max(1f, wanted) : 1f;
		if (!Settings.smooth) {
			now = target;
		} else {
			// glide in log space, so going 2x -> 4x feels as quick as 1x -> 2x
			float step = Math.min(1f, seconds * Math.max(1f, Settings.smoothSpeed));
			double log = Math.log(now) + (Math.log(target) - Math.log(now)) * step;
			now = (float) Math.exp(log);
			if (Math.abs(now - target) < 0.001f) now = target;
		}
		return now;
	}

	/** The last frame's zoom (for the mouse). */
	public static float current() {
		return now;
	}

	/** How much slower the mouse turns. */
	public static double mouseFactor() {
		return Settings.slowerMouse && now > 1f ? 1.0 / now : 1.0;
	}
}
