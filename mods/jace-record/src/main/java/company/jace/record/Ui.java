package company.jace.record;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/** OneClient's look, for everything Jace Record draws: navy rounded panels and a soft blue accent. */
final class Ui {
	private Ui() {}

	static final int PANEL = 0xE61C2347;
	static final int EDGE = 0xF02A3670;
	static final int ACCENT = 0xFF7C9CFF;
	static final int ACCENT_HOVER = 0xFF93AEFF;
	static final int CARD = 0xF0222B57;
	static final int CARD_HOVER = 0xF02A3670;
	static final int BUTTON = 0xFF2A3670;
	static final int BUTTON_HOVER = 0xFF3A4890;
	static final int GREY = 0xFFAFB8D6;
	static final int DIM = 0xFF7F89AE;
	static final int ON_ACCENT = 0xFF101633;

	/** A rounded navy panel with a thin edge. */
	static void panel(GuiGraphicsExtractor g, int x1, int y1, int x2, int y2, float alpha) {
		Indicator.roundRect(g, x1 - 1, y1 - 1, x2 + 1, y2 + 1, Indicator.alpha(EDGE, alpha));
		Indicator.roundRect(g, x1, y1, x2, y2, Indicator.alpha(PANEL, alpha));
	}

	/** A flat rounded button; accent ones are the main thing to do. Returns whether the mouse is over it. */
	static boolean button(GuiGraphicsExtractor g, Font font, String label, int x, int y, int w, int h,
			double mx, double my, boolean accent, float alpha) {
		boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
		int fill = accent ? (hover ? ACCENT_HOVER : ACCENT) : hover ? BUTTON_HOVER : BUTTON;
		Indicator.roundRect(g, x, y, x + w, y + h, Indicator.alpha(fill, alpha));
		int text = accent ? ON_ACCENT : 0xFFFFFFFF;
		g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2 + 1, Indicator.alpha(text, alpha), false);
		return hover;
	}
}
