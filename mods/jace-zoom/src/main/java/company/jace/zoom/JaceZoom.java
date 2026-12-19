package company.jace.zoom;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Jace Zoom: hold the zoom key (C to start with, changeable in Controls) to zoom in
 * smoothly, and scroll while holding it to zoom further in or back out. It changes the
 * camera's field of view itself, so it needs no OptiFine.
 */
public final class JaceZoom implements ClientModInitializer {
	public static final String ID = "jace_zoom";

	@Override
	public void onInitializeClient() {
		Settings.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		KeyMapping key = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_zoom.zoom",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_C, category));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (Settings.toggle) {
				while (key.consumeClick()) {
					if (Zoom.active) Zoom.stop();
					else Zoom.start();
				}
			} else {
				while (key.consumeClick()) {
					// presses are read through isDown
				}
				if (key.isDown() && Mc.screen() == null) Zoom.start();
				else if (!key.isDown()) Zoom.stop();
			}
			if (mc.player == null) Zoom.stop();
		});
		OneConfigPage.register();
	}
}
