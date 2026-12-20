package company.jace.socialhud;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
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
		// Show or hide every panel at once: no key to start with, set one in Controls
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		KeyMapping toggle = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_social_hud.toggle",
				InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), category));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (toggle.consumeClick()) toggle();
			if (++ticks % 20 == 0) Party.refresh();
		});
		ClientLifecycleEvents.CLIENT_STARTED.register(mc -> HudEditor.register());
		Social.start();
		Commands.register();
		OneConfigPage.register();
	}

	/** Flips the master switch and says which way it went. */
	static void toggle() {
		Settings.enabled = !Settings.enabled;
		Settings.save();
		Popups.notice("Jace Social HUD", Settings.enabled ? "Shown" : "Hidden. Press the key again to show it.");
	}

	private static void draw(GuiGraphicsExtractor graphics) {
		for (Element element : Elements.ALL) element.draw(graphics);
	}
}
