package company.jace.keystrokes;

import java.util.ArrayDeque;

import com.mojang.blaze3d.platform.InputConstants;

/** Clicks per second: the presses of the last second, for the left and right buttons. */
public final class Clicks {
	private Clicks() {}

	private static final ArrayDeque<Long> LEFT = new ArrayDeque<>();
	private static final ArrayDeque<Long> RIGHT = new ArrayDeque<>();

	/** From the mouse (the game's thread). Clicks in menus don't count. */
	public static void press(int button) {
		if (Mc.screen() != null) return;
		long now = System.currentTimeMillis();
		if (button == InputConstants.MOUSE_BUTTON_LEFT) LEFT.addLast(now);
		else if (button == InputConstants.MOUSE_BUTTON_RIGHT) RIGHT.addLast(now);
	}

	static int left() {
		return count(LEFT);
	}

	static int right() {
		return count(RIGHT);
	}

	private static int count(ArrayDeque<Long> presses) {
		long since = System.currentTimeMillis() - 1000;
		while (!presses.isEmpty() && presses.peekFirst() < since) presses.pollFirst();
		return presses.size();
	}
}
