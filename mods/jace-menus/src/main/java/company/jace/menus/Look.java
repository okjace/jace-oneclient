package company.jace.menus;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** OneClient's look, drawn with plain fills: navy panels with rounded corners. */
public final class Look {
	/** Poly+'s navy (its settings sidebar), the brighter one for hovered, and the faded one for off. */
	public static final int NAVY = 0xE61C2347;
	public static final int NAVY_LIT = 0xF02A3670;
	public static final int NAVY_OFF = 0x8014192E;
	/** The lobby's light accent (selected hotbar slot, slider handle). */
	public static final int ACCENT = 0xFF7C9CFF;

	/** What container pictures are multiplied by in the dark inventory: Minecraft's light grey becomes navy. */
	private static final int DARK_R = 0x2C, DARK_G = 0x37, DARK_B = 0x6C;
	/** Label text on a dark container: light, instead of Minecraft's dark grey (0xFF404040). */
	public static final int LABEL = 0xFFDDE3F5;

	private Look() {}

	/** A container picture's colour, darkened to OneClient's navy. */
	public static int dark(int color) {
		int r = ((color >> 16) & 0xFF) * DARK_R / 255;
		int g = ((color >> 8) & 0xFF) * DARK_G / 255;
		int b = (color & 0xFF) * DARK_B / 255;
		return (color & 0xFF000000) | (r << 16) | (g << 8) | b;
	}

	/** A filled panel; each of the top and bottom three rows is inset a little for round corners. */
	public static void panel(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int fill) {
		int[] inset = {3, 1, 1};
		for (int row = 0; row < h; row++) {
			int in = row < inset.length ? inset[row] : h - 1 - row < inset.length ? inset[h - 1 - row] : 0;
			graphics.fill(x + in, y + row, x + w - in, y + row + 1, fill);
		}
	}

	/** A one-pixel frame with cut corners. */
	public static void frame(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int color) {
		graphics.fill(x + 2, y, x + w - 2, y + 1, color);
		graphics.fill(x + 2, y + h - 1, x + w - 2, y + h, color);
		graphics.fill(x, y + 2, x + 1, y + h - 2, color);
		graphics.fill(x + w - 1, y + 2, x + w, y + h - 2, color);
		graphics.fill(x + 1, y + 1, x + 2, y + 2, color);
		graphics.fill(x + w - 2, y + 1, x + w - 1, y + 2, color);
		graphics.fill(x + 1, y + h - 2, x + 2, y + h - 1, color);
		graphics.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, color);
	}
}
