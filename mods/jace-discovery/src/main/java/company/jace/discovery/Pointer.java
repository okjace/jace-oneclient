package company.jace.discovery;

import net.minecraft.client.Minecraft;

/**
 * Makes clicks on Server Discovery's screens and button work even when another mod takes the mouse first.
 * Some mods (PolyCompose, under OneConfig and Poly+) can swallow a click before the game hands it
 * to the open screen, which left our buttons doing nothing. So each frame this also reads the left
 * mouse button straight from the window (SDL), and when it went down or up without the screen
 * hearing about it, the screen is told then.
 */
final class Pointer {
	static final int NONE = 0;
	static final int MISSED_PRESS = 1;
	static final int MISSED_RELEASE = 2;

	private static boolean sdlBroken;

	private boolean down;
	private boolean heardPress;
	private boolean heardRelease;

	/** Starts from the button as it is (still down from the click that opened the screen, say). */
	Pointer() {
		Boolean now = leftDown();
		down = now != null && now;
	}

	/** The screen got a left-button press from the game. */
	void heardPress() {
		heardPress = true;
		down = true;
	}

	/** The screen got a left-button release from the game. */
	void heardRelease() {
		heardRelease = true;
		down = false;
	}

	/** Once a frame: a press or release the game didn't pass on, if any. */
	int poll() {
		Boolean now = leftDown();
		if (now == null) return NONE;
		int missed = NONE;
		if (now && !down) missed = heardPress ? NONE : MISSED_PRESS;
		else if (!now && down) missed = heardRelease ? NONE : MISSED_RELEASE;
		down = now;
		heardPress = false;
		heardRelease = false;
		return missed;
	}

	static double x() {
		Minecraft mc = Minecraft.getInstance();
		return mc.mouseHandler.getScaledXPos(mc.getWindow());
	}

	static double y() {
		Minecraft mc = Minecraft.getInstance();
		return mc.mouseHandler.getScaledYPos(mc.getWindow());
	}

	/** The left button is down now, or null if the window can't say. */
	private static Boolean leftDown() {
		if (sdlBroken) return null;
		try {
			int buttons = org.lwjgl.sdl.SDLMouse.nSDL_GetMouseState(0L, 0L);
			return (buttons & org.lwjgl.sdl.SDLMouse.SDL_BUTTON_LMASK) != 0;
		} catch (LinkageError | RuntimeException e) {
			sdlBroken = true;
			JaceDiscovery.LOG.warn("Server Discovery can't read the mouse directly: {}", e.toString());
			return null;
		}
	}
}
