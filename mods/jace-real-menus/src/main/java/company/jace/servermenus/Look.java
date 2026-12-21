package company.jace.servermenus;

import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/** OneClient's look: navy panels with rounded corners, a soft blue accent. */
final class Look {
	private Look() {}

	static final int NAVY = 0xE61C2347;
	static final int HOVERED = 0xF02A3670;
	static final int ACCENT = 0xFF7C9CFF;
	static final int ACCENT_HOVER = 0xFF93AEFF;
	static final int CARD = 0xF0222B57;
	static final int BUTTON = 0xFF2A3670;
	static final int BUTTON_HOVER = 0xFF3A4890;
	static final int TEXT = 0xFFFFFFFF;
	static final int MUTED = 0xFFA9B4D6;
	static final int DIM = 0xFF7F89AE;
	static final int ON_ACCENT = 0xFF101633;
	static final int RED = 0xFFF87171;
	static final int RED_DARK = 0xF04A1D2A;
	static final int GREEN = 0xFF4ADE80;

	static int fade(int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha)));
		return (a << 24) | (argb & 0xFFFFFF);
	}

	/** A filled rectangle with rounded corners, each row drawn once (no darker overlaps). */
	static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.min(r, Math.min(w, h) / 2);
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

	/** The window: a navy panel with a thin lighter edge. */
	static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, float alpha) {
		round(g, x - 1, y - 1, w + 2, h + 2, 7, fade(HOVERED, alpha));
		round(g, x, y, w, h, 6, fade(NAVY, alpha));
	}

	static boolean over(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** A flat rounded button; accent is the main thing to do. Off buttons are dim and do nothing. */
	static void button(GuiGraphicsExtractor g, Font font, String label, int x, int y, int w, int h,
			double mx, double my, int kind, float alpha) {
		boolean hover = over(mx, my, x, y, w, h);
		int fill;
		int text;
		switch (kind) {
			case ACCENT_KIND -> {
				fill = hover ? ACCENT_HOVER : ACCENT;
				text = ON_ACCENT;
			}
			case CHOSEN_KIND -> {
				fill = 0xFF3B4A8F;
				text = TEXT;
			}
			case OFF_KIND -> {
				fill = 0x802A3670;
				text = DIM;
			}
			default -> {
				fill = hover ? BUTTON_HOVER : BUTTON;
				text = TEXT;
			}
		}
		round(g, x, y, w, h, 4, fade(fill, alpha));
		g.text(font, label, x + (w - font.width(label)) / 2, y + (h - 8) / 2 + 1, fade(text, alpha), false);
	}

	static final int PLAIN_KIND = 0;
	static final int ACCENT_KIND = 1;
	static final int CHOSEN_KIND = 2;
	static final int OFF_KIND = 3;

	/** Text wrapped to a width; returns the height it took. */
	static int wrapped(GuiGraphicsExtractor g, Font font, String text, int x, int y, int width, int color) {
		List<FormattedCharSequence> lines = font.split(Component.literal(text), width);
		for (int i = 0; i < lines.size(); i++) {
			g.text(font, lines.get(i), x, y + i * 10, color, false);
		}
		return lines.size() * 10;
	}

	static int wrappedHeight(Font font, String text, int width) {
		return font.split(Component.literal(text), width).size() * 10;
	}

	/** 1.2 MB, 340 KB. */
	static String size(long bytes) {
		if (bytes < 0) return "size unknown";
		if (bytes < 1024) return bytes + " bytes";
		if (bytes < 1024 * 1024) return Math.max(1, Math.round(bytes / 1024.0)) + " KB";
		return String.format(java.util.Locale.ROOT, "%.1f MB", bytes / (1024.0 * 1024.0));
	}
}
