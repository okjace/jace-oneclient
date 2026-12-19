package company.jace.socialhud;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** OneClient's look: navy panels with rounded corners, a soft blue accent. */
final class Look {
	private Look() {}

	static final int NAVY = 0xE61C2347;
	static final int HOVERED = 0xF02A3670;
	static final int ACCENT = 0xFF7C9CFF;
	static final int TEXT = 0xFFFFFFFF;
	static final int MUTED = 0xFFA9B4D6;
	static final int ONLINE = 0xFF4ADE80;
	static final int AWAY = 0xFF5B6488;
	static final int RED = 0xFFF87171;

	static final int PAD = 5;
	static final int LINE = 11;

	/** A color with its alpha scaled (0 to 1), never fully gone while drawn. */
	static int fade(int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha)));
		return (a << 24) | (argb & 0xFFFFFF);
	}

	/** The panel color, as see-through as set. */
	static int panel(int argb, float alpha) {
		float solid = 1f - Math.max(0f, Math.min(100f, Settings.seeThrough)) / 100f;
		return fade(argb, alpha * Math.min(1f, solid / 0.9f));
	}

	/**
	 * A filled rectangle with rounded corners. Each row is drawn once, so see-through colors
	 * stay even (no darker overlaps at the corners).
	 */
	static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Settings.rounded ? Math.min(r, Math.min(w, h) / 2) : 0;
		if (r == 0) {
			g.fill(x, y, x + w, y + h, color);
			return;
		}
		for (int i = 0; i < r; i++) {
			double dy = r - i - 0.5;
			int inset = (int) Math.round(r - Math.sqrt(Math.max(0, r * r - dy * dy)));
			g.fill(x + inset, y + i, x + w - inset, y + i + 1, color);
			g.fill(x + inset, y + h - i - 1, x + w - inset, y + h - i, color);
		}
		g.fill(x, y + r, x + w, y + h - r, color);
	}

	/** A small round dot (online, speaking). */
	static void dot(GuiGraphicsExtractor g, int x, int y, int color) {
		g.fill(x + 1, y, x + 4, y + 5, color);
		g.fill(x, y + 1, x + 5, y + 4, color);
	}

	static void text(GuiGraphicsExtractor g, Font font, String s, int x, int y, int color) {
		g.text(font, s, x, y, color, false);
	}
}
