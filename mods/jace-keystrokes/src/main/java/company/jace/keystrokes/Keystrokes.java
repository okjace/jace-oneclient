package company.jace.keystrokes;

import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Draws the keys: W on top, A S D under it, the two mouse buttons, then space. Each key
 * lights up while it's held and fades back when it's let go.
 */
final class Keystrokes {
	private Keystrokes() {}

	static final int KEY = 22;
	static final int GAP = 2;
	static final int WIDTH = KEY * 3 + GAP * 2;

	/** How lit each key is, 0 to 1: W A S D, left, right, space. */
	private static final float[] LIT = new float[7];
	private static long lastFrame;

	/** The size before scaling. */
	static int height() {
		int h = KEY * 2 + GAP;
		if (Settings.showMouse) h += GAP + KEY;
		if (Settings.showSpace) h += GAP + 12;
		return h;
	}

	/** The top left corner on this screen, in GUI units. */
	static int left(int screenWidth) {
		int w = Math.round(WIDTH * Settings.scale);
		return Math.max(0, Math.min(screenWidth - w, Math.round(Settings.x / 100f * screenWidth)));
	}

	static int top(int screenHeight) {
		int h = Math.round(height() * Settings.scale);
		return Math.max(0, Math.min(screenHeight - h, Math.round(Settings.y / 100f * screenHeight)));
	}

	static void draw(GuiGraphicsExtractor g) {
		if (!Settings.enabled) return;
		drawAt(g, left(g.guiWidth()), top(g.guiHeight()));
	}

	static void drawAt(GuiGraphicsExtractor g, int x, int y) {
		Minecraft mc = Minecraft.getInstance();
		long now = System.nanoTime();
		float step = lastFrame == 0 ? 1 : Math.min(1, (now - lastFrame) / 1e9f * Math.max(0.5f, Settings.fadeSpeed));
		lastFrame = now;
		boolean inGame = Mc.screen() == null;
		var o = mc.options;
		boolean[] down = {
			inGame && o.keyUp.isDown(), inGame && o.keyLeft.isDown(), inGame && o.keyDown.isDown(), inGame && o.keyRight.isDown(),
			inGame && o.keyAttack.isDown(), inGame && o.keyUse.isDown(), inGame && o.keyJump.isDown(),
		};
		for (int i = 0; i < LIT.length; i++) {
			float target = down[i] ? 1 : 0;
			LIT[i] += (target - LIT[i]) * step;
			if (Math.abs(target - LIT[i]) < 0.01f) LIT[i] = target;
		}

		g.pose().pushMatrix();
		g.pose().translate(x, y);
		g.pose().scale(Settings.scale, Settings.scale);
		Font font = mc.font;
		key(g, font, KEY + GAP, 0, KEY, KEY, name(o.keyUp, "W"), null, 0);
		int row = KEY + GAP;
		key(g, font, 0, row, KEY, KEY, name(o.keyLeft, "A"), null, 1);
		key(g, font, KEY + GAP, row, KEY, KEY, name(o.keyDown, "S"), null, 2);
		key(g, font, (KEY + GAP) * 2, row, KEY, KEY, name(o.keyRight, "D"), null, 3);
		row += KEY + GAP;
		if (Settings.showMouse) {
			int half = (WIDTH - GAP) / 2;
			String l = Settings.showCps ? Clicks.left() + " CPS" : null;
			String r = Settings.showCps ? Clicks.right() + " CPS" : null;
			key(g, font, 0, row, half, KEY, "LMB", l, 4);
			key(g, font, half + GAP, row, WIDTH - half - GAP, KEY, "RMB", r, 5);
			row += KEY + GAP;
		}
		if (Settings.showSpace) {
			key(g, font, 0, row, WIDTH, 12, null, null, 6);
		}
		g.pose().popMatrix();
	}

	private static void key(GuiGraphicsExtractor g, Font font, int x, int y, int w, int h, String label, String small, int index) {
		float lit = LIT[index];
		g.fill(x, y, x + w, y + h, mix(Settings.keyColor, Settings.pressedColor, lit));
		int text = mix(Settings.textColor, Settings.pressedTextColor, lit);
		if (label == null) {
			// the space bar: a short line in the middle
			int line = w / 3;
			g.fill(x + (w - line) / 2, y + h / 2 - 1, x + (w + line) / 2, y + h / 2, text);
			return;
		}
		if (small == null) {
			g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2, text, Settings.textShadow);
		} else {
			g.text(font, label, x + (w - font.width(label)) / 2, y + 3, text, Settings.textShadow);
			g.pose().pushMatrix();
			g.pose().translate(x + w / 2f, y + 13);
			g.pose().scale(0.6f, 0.6f);
			g.text(font, small, -font.width(small) / 2, 0, text, Settings.textShadow);
			g.pose().popMatrix();
		}
	}

	/** The key's name as set in Controls (short ones only), or the usual letter. */
	private static String name(KeyMapping key, String usual) {
		if (!Settings.boundNames || key.isUnbound()) return usual;
		String name = key.getTranslatedKeyMessage().getString();
		return name.isEmpty() || name.length() > 3 ? usual : name.toUpperCase();
	}

	/** a to b by t (0 to 1), each of A, R, G and B. */
	static int mix(int a, int b, float t) {
		if (t <= 0) return a;
		if (t >= 1) return b;
		int out = 0;
		for (int shift = 0; shift < 32; shift += 8) {
			int ca = (a >>> shift) & 0xFF, cb = (b >>> shift) & 0xFF;
			out |= (Math.round(ca + (cb - ca) * t) & 0xFF) << shift;
		}
		return out;
	}
}
