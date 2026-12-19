package company.jace.screenshots;

import java.nio.file.Path;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.input.MouseButtonEvent;

/**
 * The pop-up after a screenshot, in the bottom right corner: the file's name and three
 * buttons, Copy, Share and Jace Design. With a menu open the buttons can be clicked; in the
 * world (where the mouse turns the camera) the options key (B) opens them as a screen.
 */
final class ShotToast {
	private ShotToast() {}

	static final int W = 172;
	static final int H = 50;
	private static final String[] LABELS = {"Copy", "Share", "Jace Design"};

	private static Path shot;
	private static long shownAt;
	/** A short note after a button ("Copied"), shown in place of the hint. */
	private static String note;

	static void show(Path file) {
		shot = file;
		shownAt = System.currentTimeMillis();
		note = null;
	}

	static void status(String text) {
		note = text;
		shownAt = System.currentTimeMillis(); // stays a little longer
	}

	static void hide() {
		shot = null;
	}

	private static boolean visible() {
		return shot != null && System.currentTimeMillis() - shownAt < Math.max(2f, Settings.seconds) * 1000;
	}

	private static int left(int guiWidth) {
		return guiWidth - W - 4;
	}

	private static int top(int guiHeight) {
		return guiHeight - H - 4;
	}

	static void draw(GuiGraphicsExtractor g) {
		if (!visible()) return;
		Minecraft mc = Minecraft.getInstance();
		Font font = mc.font;
		long age = System.currentTimeMillis() - shownAt;
		long left = (long) (Math.max(2f, Settings.seconds) * 1000) - age;
		// slide in from the right, fade out over the last half second
		int slide = age < 200 ? (int) ((200 - age) * (W + 4) / 200) : 0;
		float fade = left < 500 ? left / 500f : 1f;
		int x = left(g.guiWidth()) + slide, y = top(g.guiHeight());

		g.fill(x, y, x + W, y + H, alpha(0xE0101820, fade));
		g.fill(x, y, x + 2, y + H, alpha(0xFF5AA0FF, fade));
		g.text(font, "Screenshot saved", x + 7, y + 5, alpha(0xFFFFFFFF, fade), false);
		String name = font.plainSubstrByWidth(shot.getFileName().toString(), W - 12);
		g.text(font, name, x + 7, y + 16, alpha(0xFFAAAAAA, fade), false);

		boolean menu = Mc.screen() != null;
		int bx = x + 7, by = y + 30;
		for (int i = 0; i < LABELS.length; i++) {
			int bw = buttonWidth(font, i);
			g.fill(bx, by, bx + bw, by + 14, alpha(menu ? 0xFF2D4A78 : 0xFF2A2F3A, fade));
			g.text(font, LABELS[i], bx + 5, by + 3, alpha(0xFFFFFFFF, fade), false);
			bx += bw + 4;
		}
		String hint = note != null ? note : menu ? null : JaceScreenshots.optionsKeyName();
		if (hint != null) {
			g.text(font, hint, x + W - 6 - font.width(hint), y + 5, alpha(0xFF8AB4FF, fade), false);
		}
	}

	private static int buttonWidth(Font font, int i) {
		return font.width(LABELS[i]) + 10;
	}

	/** A click with a menu open: true if it was on one of the buttons. */
	static boolean click(int guiWidth, int guiHeight, MouseButtonEvent event) {
		if (!visible() || event.button() != 0) return false;
		Font font = Minecraft.getInstance().font;
		int bx = left(guiWidth) + 7, by = top(guiHeight) + 30;
		double mx = event.x(), my = event.y();
		for (int i = 0; i < LABELS.length; i++) {
			int bw = buttonWidth(font, i);
			if (mx >= bx && mx < bx + bw && my >= by && my < by + 14) {
				press(i);
				return true;
			}
			bx += bw + 4;
		}
		int x = left(guiWidth), y = top(guiHeight);
		return mx >= x && mx < x + W && my >= y && my < y + H; // a click on the pop-up itself does nothing
	}

	private static void press(int button) {
		Path file = shot;
		switch (button) {
			case 0 -> Actions.copy(file, ShotToast::status);
			case 1 -> Mc.setScreen(new ShareScreen(Mc.screen(), file));
			default -> Actions.jaceDesign(file, ShotToast::status);
		}
	}

	/** The shown screenshot, if the pop-up is up. */
	static Path current() {
		return visible() ? shot : null;
	}

	private static int alpha(int argb, float fade) {
		int a = Math.round(((argb >>> 24) & 0xFF) * Math.max(0, Math.min(1, fade)));
		return (Math.max(a, 4) << 24) | (argb & 0xFFFFFF);
	}
}
