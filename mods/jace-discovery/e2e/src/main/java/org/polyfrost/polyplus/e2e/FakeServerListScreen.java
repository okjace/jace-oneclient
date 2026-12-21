package org.polyfrost.polyplus.e2e;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.ServerStatusPinger;
import net.minecraft.network.chat.Component;

/**
 * Stands in for Poly+'s lobby on its Multiplayer page (never shipped): a screen of Poly+'s,
 * named like the lobby (nothing about servers in its name), that loads Minecraft's server list
 * and ticks its pinger from Poly+'s package, the way Poly+'s own page uses them.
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

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		graphics.centeredText(this.font, Component.literal("Poly+ server list (test stand-in)"), this.width / 2, 20, 0xFFFFFFFF);
	}

	@Override
	public void removed() {
		pinger.removeAll();
	}
}
