package company.jace.discovery;

import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;

/**
 * The Discovery tab on the lobby's Servers page, just after Poly+'s own All and Recent tabs and
 * drawn like them (bold words, a compass in front). Poly+ draws its lobby itself, not with
 * Minecraft's buttons, so the tab is drawn over it and clicked through Fabric's screen events,
 * and only while Poly+'s server list is showing (see Spy). It opens Server Discovery in the
 * same place, with the rest of the lobby around it.
 */
final class DiscoveryButton {
	static final String LABEL = "Discovery";

	private DiscoveryButton() {}

	/** The tab's box, in Server Discovery's units (see Lobby.zoom), for a screen vw × vh units. */
	static int[] box(Minecraft client, int vw, int vh) {
		int x = Math.round(vw * 0.097f);
		int y = Lobby.tabsY(vh);
		int w = 12 + Look.width(client.font, LABEL, Look.BOLD);
		return new int[] {x - 3, y - 4, w + 6, 18};
	}

	static void attach(Minecraft client, Screen screen) {
		if (!screen.getClass().getName().startsWith("org.polyfrost.polyplus.")) return;
		int[] box = new int[4];
		boolean[] shown = new boolean[1];
		Pointer pointer = new Pointer();
		//#if MC >= 26.4
		ScreenEvents.afterExtract(screen).register((current, graphics) ->
			frame(client, current, graphics, graphics.mouseX(), graphics.mouseY(), box, shown, pointer));
		//#else
		ScreenEvents.afterExtract(screen).register((current, graphics, mouseX, mouseY, delta) ->
			frame(client, current, graphics, mouseX, mouseY, box, shown, pointer));
		//#endif
		ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> {
			if (click.button() != 0) return true;
			pointer.heardPress();
			float z = Lobby.zoom();
			if (shown[0] && Look.over(click.x() / z, click.y() / z, box[0], box[1], box[2], box[3])) {
				open(current);
				return false;
			}
			return true;
		});
	}

	private static void frame(Minecraft client, Screen current, GuiGraphicsExtractor graphics, double mouseX, double mouseY,
			int[] box, boolean[] shown, Pointer pointer) {
		shown[0] = Spy.serversShowing(current);
		int missed = pointer.poll();
		if (!shown[0]) return;
		float z = Lobby.zoom();
		int[] b = box(client, Math.round(current.width / z), Math.round(current.height / z));
		System.arraycopy(b, 0, box, 0, 4);
		draw(client, graphics, b, Look.over(mouseX / z, mouseY / z, b[0], b[1], b[2], b[3]), z);
		if (missed == Pointer.MISSED_PRESS && Look.over(Pointer.x() / z, Pointer.y() / z, b[0], b[1], b[2], b[3])) {
			Mc.later(() -> open(current));
		}
	}

	private static void draw(Minecraft client, GuiGraphicsExtractor g, int[] b, boolean hover, float z) {
		g.pose().pushMatrix();
		g.pose().scale(z, z);
		try {
			int x = b[0] + 3;
			int y = b[1] + 4;
			if (hover) Look.round(g, b[0], b[1], b[2], b[3], 6, 0x26FFFFFF);
			Look.compass(g, x + 4, y + 4, hover ? Look.BLUE_EDGE : Look.MUTED);
			Look.text(g, client.font, LABEL, x + 12, y, hover ? Look.TEXT : Look.MUTED, Look.BOLD);
		} finally {
			g.pose().popMatrix();
		}
	}

	private static void open(Screen lobby) {
		Mc.click();
		Mc.setScreen(new DiscoveryScreen(lobby));
	}
}
