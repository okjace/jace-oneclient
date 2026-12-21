package org.polyfrost.polyplus.e2e;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.network.chat.Component;

/**
 * Stands in for Poly+'s lobby on its Servers page (never shipped): a screen of Poly+'s, named
 * like the lobby (nothing about servers in its name), that loads Minecraft's server list and ticks
 * its pinger from Poly+'s package, the way Poly+'s own page uses them. It draws a rough copy of
 * that page's layout (top bar, All and Recent, a Servers section, Friends, Play), placed as in a
 * picture of the real one, so the pictures show how Server Discovery sits in it. It is marked as
 * a stand-in.
 */
public final class FakeServerListScreen extends Screen {
	private final ServerStatusPinger pinger = new ServerStatusPinger();

	public FakeServerListScreen() {
		super(Component.literal("Poly+ lobby (test)"));
	}

	@Override
	protected void init() {
		new ServerList(Minecraft.getInstance()).load();
	}

	@Override
	public void tick() {
		pinger.tick();
	}

	private int x(double part) {
		return (int) Math.round(this.width * part);
	}

	private int y(double part) {
		return (int) Math.round(this.height * part);
	}

	private void box(GuiGraphicsExtractor g, double x0, double y0, double x1, double y1, int fill) {
		g.fill(x(x0), y(y0), x(x1), y(y1), fill);
	}

	private void words(GuiGraphicsExtractor g, String text, double x, double y, int color) {
		g.pose().pushMatrix();
		g.pose().translate(x(x), y(y));
		g.pose().scale(0.5f, 0.5f);
		g.text(this.font, text, 0, 0, color, false);
		g.pose().popMatrix();
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor g) {
		super.extractRenderState(g);
		// a blue-grey haze like the lobby's blurred scene
		g.fill(0, 0, this.width, this.height, 0x66203050);
		words(g, "ONECLIENT", 0.012, 0.03, 0xFFFFFFFF);
		words(g, "Play     Wardrobe     Marketplace     Social     Stats     News", 0.36, 0.06, 0xFFDDE3EE);
		// the top bar: Servers, search, Add server, Direct connect
		box(g, 0.006, 0.085, 0.743, 0.14, 0x80303A4A);
		words(g, "<  Servers", 0.016, 0.105, 0xFFFFFFFF);
		box(g, 0.1, 0.095, 0.46, 0.13, 0x90505A6A);
		words(g, "Search servers", 0.115, 0.107, 0xFFB0B8C6);
		box(g, 0.47, 0.095, 0.55, 0.13, 0xFF2563EB);
		words(g, "+ Add server", 0.48, 0.107, 0xFFFFFFFF);
		box(g, 0.56, 0.095, 0.64, 0.13, 0xB0566177);
		words(g, "Direct connect", 0.567, 0.107, 0xFFFFFFFF);
		// All and Recent
		words(g, "All", 0.017, 0.168, 0xFFFFFFFF);
		box(g, 0.015, 0.19, 0.03, 0.193, 0xFF3B82F6);
		words(g, "Recent", 0.045, 0.168, 0xFFC8CFDB);
		// a Servers section with two cards
		words(g, "v  Servers  2", 0.02, 0.24, 0xFFFFFFFF);
		box(g, 0.012, 0.27, 0.25, 0.37, 0x8A3A4456);
		words(g, "A saved server", 0.06, 0.29, 0xFFFFFFFF);
		box(g, 0.26, 0.27, 0.5, 0.37, 0x8A3A4456);
		words(g, "Another server", 0.31, 0.29, 0xFFFFFFFF);
		// Friends and Play on the right
		box(g, 0.755, 0.15, 0.955, 0.6, 0x8A3A4456);
		words(g, "Friends", 0.765, 0.17, 0xFFFFFFFF);
		box(g, 0.755, 0.63, 0.955, 0.93, 0x8A3A4456);
		box(g, 0.765, 0.82, 0.945, 0.88, 0xFF2563EB);
		words(g, "Play", 0.84, 0.845, 0xFFFFFFFF);
		// the social bar
		box(g, 0.02, 0.9, 0.36, 0.95, 0x8A3A4456);
		words(g, "Press Enter to open Social", 0.03, 0.918, 0xFFDDE3EE);
		words(g, "Test stand-in for Poly+'s Servers page (not the real Poly+)", 0.38, 0.965, 0xFFFFD27A);
	}

	@Override
	public void removed() {
		pinger.removeAll();
	}
}
