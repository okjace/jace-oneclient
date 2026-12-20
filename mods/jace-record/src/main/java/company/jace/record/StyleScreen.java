package company.jace.record;

import java.util.List;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.util.FormattedCharSequence;

/**
 * "How do you want to record?" Asked the first time the record key is pressed (and from the
 * Right Shift page): a video of the screen, like OBS, or a replay of the world, like Flashback.
 */
final class StyleScreen extends JaceScreen {
	private final boolean startAfter;

	StyleScreen(Screen parent, boolean startAfter) {
		super("How do you want to record?", parent);
		this.startAfter = startAfter;
	}

	@Override
	protected int panelWidth() {
		return Math.min(440, this.width - 24);
	}

	@Override
	protected int panelHeight() {
		return Math.min(this.height - 24, 196);
	}

	@Override
	protected void content(GuiGraphicsExtractor g, double mx, double my, float a) {
		int l = left();
		int t = top();
		int w = panelWidth();
		int cw = (w - 24 - 8) / 2;
		int ch = panelHeight() - 36 - 30;
		card(g, l + 12, t + 38, cw, ch, mx, my, a, 0, "Video", "like OBS",
				"Records what you see and hear to a video. Watch it and edit it right here in the game, or in Jace Design. Works anywhere, menus too.",
				null);
		String flashback = Flashback.installed() ? "Flashback is in this game." : "Needs the Flashback mod: add it in the launcher first.";
		card(g, l + 12 + cw + 8, t + 38, cw, ch, mx, my, a, 1, "Replay", "like Flashback",
				"Records the world itself. Afterwards, fly the camera anywhere, change the time and make a video from any angle. In worlds only.",
				flashback);
		g.text(this.font, "You can change this on Jace Record's page (Right Shift).", l + 12, t + panelHeight() - 22,
				Indicator.alpha(Ui.DIM, a), false);
	}

	private void card(GuiGraphicsExtractor g, int x, int y, int w, int h, double mx, double my, float a, int style,
			String name, String like, String text, String note) {
		boolean hover = mx >= x && mx < x + w && my >= y && my < y + h;
		boolean chosen = RecordSettings.style == style;
		Indicator.roundRect(g, x - 1, y - 1, x + w + 1, y + h + 1, Indicator.alpha(chosen ? Ui.ACCENT : Ui.EDGE, a));
		Indicator.roundRect(g, x, y, x + w, y + h, Indicator.alpha(hover ? Ui.CARD_HOVER : Ui.CARD, a));
		g.text(this.font, name, x + 10, y + 10, Indicator.alpha(0xFFFFFFFF, a), false);
		g.text(this.font, like, x + 10 + this.font.width(name) + 6, y + 10, Indicator.alpha(Ui.ACCENT, a), false);
		List<FormattedCharSequence> lines = this.font.split(Component.literal(text), w - 20);
		int ly = y + 26;
		for (FormattedCharSequence line : lines) {
			g.text(this.font, line, x + 10, ly, Indicator.alpha(Ui.GREY, a), false);
			ly += 10;
		}
		if (note != null) {
			for (FormattedCharSequence line : this.font.split(Component.literal(note), w - 20)) {
				g.text(this.font, line, x + 10, ly + 4, Indicator.alpha(Flashback.installed() ? 0xFF7FD6A4 : 0xFFFFD27A, a), false);
				ly += 10;
			}
		}
		button(g, chosen ? "Chosen" : "Choose", x + 10, y + h - 28, w - 20, mx, my, chosen || hover, a, () -> choose(style));
	}

	private void choose(int style) {
		RecordSettings.style = style;
		RecordSettings.save();
		OneConfigPage.refreshPage();
		Mc.setScreen(parent);
		if (startAfter) Recorder.toggle();
	}
}
