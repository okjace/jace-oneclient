package company.jace.socialhud;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

/**
 * Jace Social HUD: three small panels in OneClient's look. Friends online (Jace Social), your
 * party (Poly+) and your call (Jace OneClient's calls), each showing only when there's something
 * to show, plus a pop-up when someone messages you. Jace Social is read through the Jace
 * OneClient that started the game. With OneConfig the panels are in its HUD editor.
 */
public final class JaceSocialHud implements ClientModInitializer {
	public static final String ID = "jace_social_hud";
	private static int ticks;

	@Override
	public void onInitializeClient() {
		Settings.load();
		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "panels"), JaceSocialHud::draw);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "panels"), (graphics, delta) -> draw(graphics));
		//#endif
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (++ticks % 20 == 0) Party.refresh();
		});
		ClientLifecycleEvents.CLIENT_STARTED.register(mc -> HudEditor.register());
		Social.start();
		OneConfigPage.register();
	}

	private static void draw(GuiGraphicsExtractor graphics) {
		for (Element element : Elements.ALL) element.draw(graphics);
	}
}
