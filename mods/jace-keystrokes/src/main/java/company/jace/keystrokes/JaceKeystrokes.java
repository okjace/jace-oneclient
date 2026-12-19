package company.jace.keystrokes;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/**
 * Jace Keystrokes: W, A, S, D, the mouse buttons (with clicks per second) and space on
 * screen. Moved with the Move keystrokes key (none to start with, set it in Controls) or the
 * OneConfig page's Move button; colors and size are on that page too.
 */
public final class JaceKeystrokes implements ClientModInitializer {
	public static final String ID = "jace_keystrokes";

	@Override
	public void onInitializeClient() {
		Settings.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		KeyMapping move = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_keystrokes.move",
				InputConstants.Type.KEYBOARD, InputConstants.UNKNOWN.getValue(), category));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (move.consumeClick()) {
				Mc.setScreen(new MoveScreen(Mc.screen()));
			}
		});
		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "keys"), Keystrokes::draw);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "keys"), (graphics, delta) -> Keystrokes.draw(graphics));
		//#endif
		OneConfigPage.register();
	}

	static void openMove() {
		Mc.setScreen(new MoveScreen(Mc.screen()));
	}
}
