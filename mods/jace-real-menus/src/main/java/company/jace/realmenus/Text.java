package company.jace.realmenus;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.FormattedText;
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
		boolean[] started = {false};
		boolean[] space = {false};
		in.visit((FormattedText.StyledContentConsumer<Object>) (style, text) -> {
			StringBuilder kept = new StringBuilder();
			text.codePoints().forEach(c -> {
				if (picture(c) || Character.isISOControl(c)) return;
				if (Character.isWhitespace(c) || Character.isSpaceChar(c)) {
					if (started[0] && !space[0]) kept.append(' ');
					space[0] = true;
					return;
				}
				started[0] = true;
				space[0] = false;
				kept.appendCodePoint(c);
			});
			if (!kept.isEmpty()) {
				out.append(Component.literal(kept.toString()).withStyle(Style.EMPTY
						.withColor(style.getColor())
						.withBold(style.isBold())
						.withItalic(style.isItalic())
						.withUnderlined(style.isUnderlined())
						.withStrikethrough(style.isStrikethrough())));
			}
			return Optional.empty();
		}, Style.EMPTY);
		return out;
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
