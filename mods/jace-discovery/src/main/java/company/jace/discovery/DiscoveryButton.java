package company.jace.discovery;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * The Server Discovery button. Poly+ draws its lobby itself (not with Minecraft's buttons), so the
 * button is drawn over it and clicked through Fabric's screen events, and only while Poly+'s
 * server list is showing (see Spy). It sits in the bottom right corner, in the lobby's look: a
 * dark see-through pill with a thin light edge.
 */
final class DiscoveryButton {
	private static final String LABEL = "Server Discovery";

	private DiscoveryButton() {}

	static void attach(Minecraft client, Screen screen) {
		if (!screen.getClass().getName().startsWith("org.polyfrost.polyplus.")) return;
		int[] box = new int[4];
		boolean[] shown = new boolean[1];
		Pointer pointer = new Pointer();
		ScreenEvents.afterExtract(screen).register((current, graphics) -> {
			shown[0] = Spy.serversShowing(current);
			int missed = pointer.poll();
			if (!shown[0]) return;
			int w = client.font.width(LABEL) + 30;
			int h = 18;
			int x = current.width - w - 8;
			int y = current.height - h - 8;
			box[0] = x;
			box[1] = y;
			box[2] = w;
			box[3] = h;
			boolean hover = Look.over(graphics.mouseX(), graphics.mouseY(), x, y, w, h);
			Look.round(graphics, x, y, w, h, 9, hover ? 0xE0283044 : 0xC0141A26);
			graphics.fill(x + 6, y, x + w - 6, y + 1, hover ? 0x60FFFFFF : 0x30FFFFFF);
			compass(graphics, x + 11, y + h / 2, hover ? Look.ACCENT_HOVER : Look.ACCENT);
			graphics.text(client.font, LABEL, x + 20, y + (h - 8) / 2 + 1, hover ? 0xFFFFFFFF : 0xFFD8DCE6, false);
			if (missed == Pointer.MISSED_PRESS && Look.over(Pointer.x(), Pointer.y(), x, y, w, h)) Mc.later(() -> open(current));
		});
		ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> {
			if (click.button() != 0) return true;
			pointer.heardPress();
			if (shown[0] && Look.over(click.x(), click.y(), box[0], box[1], box[2], box[3])) {
				open(current);
				return false;
			}
			return true;
		});
	}

	/** A tiny compass: a ring and a needle. */
	private static void compass(net.minecraft.client.gui.GuiGraphicsExtractor g, int cx, int cy, int color) {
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

	private static void open(Screen lobby) {
		Mc.click();
		Mc.setScreen(new DiscoveryScreen(lobby));
	}
}
