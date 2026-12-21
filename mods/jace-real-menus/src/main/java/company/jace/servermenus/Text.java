package company.jace.servermenus;

import java.util.ArrayList;
import java.util.List;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.network.chat.Style;

/**
 * Server menus often draw their look with a resource pack: picture glyphs in private-use
 * characters, spacing characters and shifted fonts in the window title and item names. A real
 * menu draws its own look, so those are dropped and the readable words are kept, in Minecraft's
 * normal font with their colours.
 */
final class Text {
	private Text() {}

	/** The words in a line, without picture glyphs or custom fonts. Empty when there are none. */
	static Component clean(Component in) {
		MutableComponent out = Component.empty();
		StringBuilder run = new StringBuilder();
		Style[] runStyle = {null};
		boolean[] started = {false};
		boolean[] space = {false};
		Runnable flush = () -> {
			if (!run.isEmpty() && runStyle[0] != null) {
				Style style = runStyle[0];
				out.append(Component.literal(run.toString()).withStyle(Style.EMPTY
						.withColor(style.getColor())
						.withBold(style.isBold())
						.withItalic(style.isItalic())
						.withUnderlined(style.isUnderlined())
						.withStrikethrough(style.isStrikethrough())));
			}
			run.setLength(0);
		};
		// character by character, as the game draws it (the sink's API has stayed the same)
		in.getVisualOrderText().accept((index, style, c) -> {
			if (picture(c) || Character.isISOControl(c)) return true;
			boolean white = Character.isWhitespace(c) || Character.isSpaceChar(c);
			if (white && (!started[0] || space[0])) return true;
			if (runStyle[0] != null && !sameLook(runStyle[0], style)) flush.run();
			runStyle[0] = style;
			if (white) {
				run.append(' ');
				space[0] = true;
			} else {
				run.appendCodePoint(c);
				started[0] = true;
				space[0] = false;
			}
			return true;
		});
		flush.run();
		return out;
	}

	private static boolean sameLook(Style a, Style b) {
		return java.util.Objects.equals(a.getColor(), b.getColor()) && a.isBold() == b.isBold()
				&& a.isItalic() == b.isItalic() && a.isUnderlined() == b.isUnderlined()
				&& a.isStrikethrough() == b.isStrikethrough();
	}

	static boolean blank(Component c) {
		return c.getString().isBlank();
	}

	/** Lines with words in them, empty ones at the ends dropped. */
	static List<Component> lines(List<Component> in) {
		List<Component> out = new ArrayList<>();
		for (Component line : in) out.add(clean(line));
		while (!out.isEmpty() && blank(out.get(0))) out.remove(0);
		while (!out.isEmpty() && blank(out.get(out.size() - 1))) out.remove(out.size() - 1);
		return out;
	}

	/** Private-use characters: what resource packs use for pictures and spacing. */
	static boolean picture(int c) {
		return (c >= 0xE000 && c <= 0xF8FF) || c >= 0xF0000 || c == 0xFFFC || c == 0xFFFD;
	}
}
