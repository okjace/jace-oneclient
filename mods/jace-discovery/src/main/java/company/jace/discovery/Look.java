package company.jace.discovery;

import java.util.List;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FontDescription;
import net.minecraft.resources.Identifier;
import net.minecraft.util.FormattedCharSequence;

/**
 * Poly+'s lobby look, taken from its Servers page: see-through grey glass cards with a thin light
 * edge (a blue edge when the pointer is on one), round "pill" buttons (blue for the main thing,
 * slate grey for the rest), blue underlined tabs, Poly+'s own Outfit Bold for bold words (Poppins for the rest). Server messages
 * keep Minecraft's own letters and colours, as they do in Poly+.
 */
final class Look {
	private Look() {}

	static final int TEXT = 0xFFFFFFFF;
	static final int MUTED = 0xFFC8CFDB;
	static final int DIM = 0xFF8D97A8;
	static final int BLUE = 0xFF2563EB;
	static final int BLUE_HOVER = 0xFF3B76F2;
	static final int BLUE_EDGE = 0xFF3B82F6;
	static final int GLASS = 0x8A3A4456;
	static final int GLASS_HOVER = 0xA0475266;
	static final int EDGE = 0x3CFFFFFF;
	static final int EDGE_LIT = 0x66FFFFFF;
	static final int SLATE = 0xB0475266;
	static final int SLATE_HOVER = 0xD0566177;
	/** The panel Server Discovery sits on in the lobby, and the dialogs. */
	static final int PANEL = 0xF7161B26;
	static final int MENU = 0xF8222936;
	static final int RED = 0xFFF87171;
	static final int GREEN = 0xFF4ADE80;
	static final int YELLOW = 0xFFFFD27A;

	static final int PLAIN_KIND = 0;
	static final int ACCENT_KIND = 1;
	static final int CHOSEN_KIND = 2;
	static final int OFF_KIND = 3;
	static final int DANGER_KIND = 4;

	static final FontDescription BODY = font("body");
	static final FontDescription BOLD = font("bold");
	static final FontDescription TITLE = font("title");

	private static FontDescription font(String name) {
		return new FontDescription.Resource(Identifier.fromNamespaceAndPath(JaceDiscovery.ID, name));
	}

	// ---- words ----

	static Component words(String text, FontDescription font) {
		return Component.literal(text).withStyle(style -> style.withFont(font));
	}

	static void text(GuiGraphicsExtractor g, Font font, String text, int x, int y, int color, FontDescription face) {
		g.text(font, words(text, face), x, y, color, false);
	}

	static int width(Font font, String text, FontDescription face) {
		return font.width(words(text, face));
	}

	/** Text cut to a width, with "…" when it didn't fit. */
	static String clip(Font font, String text, int width, FontDescription face) {
		if (text == null || width <= 0) return "";
		if (width(font, text, face) <= width) return text;
		int lo = 0;
		int hi = text.length();
		while (lo < hi) {
			int mid = (lo + hi + 1) / 2;
			if (width(font, text.substring(0, mid) + "…", face) <= width) lo = mid;
			else hi = mid - 1;
		}
		return text.substring(0, lo).stripTrailing() + "…";
	}

	/** Text wrapped to a width; returns the height it took. */
	static int wrapped(GuiGraphicsExtractor g, Font font, String text, int x, int y, int width, int color) {
		List<FormattedCharSequence> lines = font.split(words(text, BODY), width);
		for (int i = 0; i < lines.size(); i++) {
			g.text(font, lines.get(i), x, y + i * 10, color, false);
		}
		return lines.size() * 10;
	}

	static int wrappedHeight(Font font, String text, int width) {
		return font.split(words(text, BODY), width).size() * 10;
	}

	// ---- shapes ----

	static int fade(int argb, float alpha) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0f, Math.min(1f, alpha)));
		return (a << 24) | (argb & 0xFFFFFF);
	}

	static boolean over(double mx, double my, int x, int y, int w, int h) {
		return mx >= x && mx < x + w && my >= y && my < y + h;
	}

	/** How far in row i of a rounded box (radius r) starts. */
	private static int inset(int i, int h, int r) {
		int row = Math.min(i, h - 1 - i);
		if (row >= r) return 0;
		double dy = r - row - 0.5;
		return (int) Math.round(r - Math.sqrt(Math.max(0, r * r - dy * dy)));
	}

	/** A filled box with rounded corners, each row drawn once (no darker overlaps). */
	static void round(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		if (w <= 0 || h <= 0) return;
		r = Math.min(r, Math.min(w, h) / 2);
		if (r == 0) {
			g.fill(x, y, x + w, y + h, color);
			return;
		}
		for (int i = 0; i < r; i++) {
			int in = inset(i, h, r);
			g.fill(x + in, y + i, x + w - in, y + i + 1, color);
			g.fill(x + in, y + h - i - 1, x + w - in, y + h - i, color);
		}
		g.fill(x, y + r, x + w, y + h - r, color);
	}

	/** Just the 1-pixel edge of a rounded box, so a see-through fill doesn't show it twice. */
	static void ring(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int color) {
		if (w <= 2 || h <= 2) return;
		r = Math.min(r, Math.min(w, h) / 2);
		int ir = Math.max(0, r - 1);
		for (int i = 0; i < h; i++) {
			int out = inset(i, h, r);
			if (i == 0 || i == h - 1) {
				g.fill(x + out, y + i, x + w - out, y + i + 1, color);
				continue;
			}
			int in = 1 + (ir == 0 ? 0 : inset(i - 1, h - 2, ir));
			int to = Math.max(in, out + 1);
			g.fill(x + out, y + i, x + to, y + i + 1, color);
			g.fill(x + w - to, y + i, x + w - out, y + i + 1, color);
		}
	}

	/** Glass: a see-through fill with a thin light edge. */
	static void glass(GuiGraphicsExtractor g, int x, int y, int w, int h, int r, int fill, int edge) {
		if (w <= 2 || h <= 2) return;
		round(g, x + 1, y + 1, w - 2, h - 2, Math.max(0, r - 1), fill);
		ring(g, x, y, w, h, r, edge);
	}

	/** A dialog or the lobby panel. */
	static void panel(GuiGraphicsExtractor g, int x, int y, int w, int h, float alpha) {
		glass(g, x, y, w, h, 10, fade(PANEL, alpha), fade(EDGE, alpha));
	}

	/** A pill button: blue for the main thing to do, slate for the rest; off ones are faint. */
	static void button(GuiGraphicsExtractor g, Font font, String label, int x, int y, int w, int h,
			double mx, double my, int kind, float alpha) {
		boolean hover = over(mx, my, x, y, w, h);
		int fill;
		int edge;
		int text;
		switch (kind) {
			case ACCENT_KIND -> {
				fill = hover ? BLUE_HOVER : BLUE;
				edge = hover ? 0x80FFFFFF : 0x40FFFFFF;
				text = TEXT;
			}
			case CHOSEN_KIND -> {
				fill = hover ? SLATE_HOVER : SLATE;
				edge = BLUE_EDGE;
				text = TEXT;
			}
			case OFF_KIND -> {
				fill = 0x60475266;
				edge = 0x20FFFFFF;
				text = DIM;
			}
			case DANGER_KIND -> {
				fill = hover ? 0xE0B91C1C : 0xD0991B1B;
				edge = 0x50FFFFFF;
				text = TEXT;
			}
			default -> {
				fill = hover ? SLATE_HOVER : SLATE;
				edge = hover ? EDGE_LIT : EDGE;
				text = TEXT;
			}
		}
		glass(g, x, y, w, h, h / 2, fade(fill, alpha), fade(edge, alpha));
		String shown = clip(font, label, w - 10, BOLD);
		text(g, font, shown, x + (w - width(font, shown, BOLD)) / 2, y + (h - 8) / 2, fade(text, alpha), BOLD);
	}

	// ---- little icons, drawn with boxes ----

	/** A compass: a ring and a needle (Server Discovery's mark). */
	static void compass(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 2, cy - 4, cx + 2, cy - 3, color);
		g.fill(cx - 2, cy + 3, cx + 2, cy + 4, color);
		g.fill(cx - 4, cy - 2, cx - 3, cy + 2, color);
		g.fill(cx + 3, cy - 2, cx + 4, cy + 2, color);
		g.fill(cx - 3, cy - 3, cx - 2, cy - 2, color);
		g.fill(cx + 2, cy - 3, cx + 3, cy - 2, color);
		g.fill(cx - 3, cy + 2, cx - 2, cy + 3, color);
		g.fill(cx + 2, cy + 2, cx + 3, cy + 3, color);
		g.fill(cx, cy - 2, cx + 2, cy, 0xFFFFFFFF);
		g.fill(cx - 2, cy, cx, cy + 2, color);
	}

	/** ⋮ : three dots one above the other. */
	static void dots(GuiGraphicsExtractor g, int cx, int cy, int color) {
		for (int i = -1; i <= 1; i++) g.fill(cx, cy + i * 3 - 1, cx + 1, cy + i * 3 + 1, color);
	}

	/** ✕ */
	static void cross(GuiGraphicsExtractor g, int cx, int cy, int color) {
		for (int i = -3; i <= 3; i++) {
			g.fill(cx + i, cy + i, cx + i + 1, cy + i + 1, color);
			g.fill(cx + i, cy - i, cx + i + 1, cy - i + 1, color);
		}
	}

	/** A chevron, pointing down when open and right when shut. */
	static void chevron(GuiGraphicsExtractor g, int cx, int cy, boolean open, int color) {
		for (int i = 0; i < 3; i++) {
			if (open) {
				g.fill(cx - 3 + i, cy - 1 + i, cx - 2 + i, cy + i, color);
				g.fill(cx + 2 - i, cy - 1 + i, cx + 3 - i, cy + i, color);
			} else {
				g.fill(cx - 1 + i, cy - 3 + i, cx + i, cy - 2 + i, color);
				g.fill(cx - 1 + i, cy + 2 - i, cx + i, cy + 3 - i, color);
			}
		}
	}

	/** A globe: a ring with a line across and one down. */
	static void globe(GuiGraphicsExtractor g, int cx, int cy, int color) {
		ring(g, cx - 4, cy - 4, 9, 9, 4, color);
		g.fill(cx - 3, cy, cx + 4, cy + 1, color);
		g.fill(cx, cy - 3, cx + 1, cy + 4, color);
	}

	/** Two heads: players. */
	static void people(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 4, cy - 3, cx - 1, cy, color);
		g.fill(cx - 5, cy + 1, cx, cy + 4, color);
		g.fill(cx + 1, cy - 3, cx + 4, cy, color);
		g.fill(cx + 1, cy + 1, cx + 5, cy + 4, color);
	}

	/** A flag: reports. */
	static void flag(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 3, cy - 4, cx - 2, cy + 5, color);
		g.fill(cx - 2, cy - 4, cx + 4, cy, color);
	}

	/** + */
	static void plus(GuiGraphicsExtractor g, int cx, int cy, int color) {
		g.fill(cx - 3, cy, cx + 4, cy + 1, color);
		g.fill(cx, cy - 3, cx + 1, cy + 4, color);
	}
}
