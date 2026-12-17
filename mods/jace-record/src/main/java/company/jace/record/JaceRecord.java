package company.jace.record;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Jace Record: a key (F8 to start with, changeable in Controls) starts and stops recording the
 * game to a video in the game folder's "recordings" folder, a red dot shows while it records,
 * and another key (F7) opens the Recordings screen, where a recording can go to Jace Design.
 */
public final class JaceRecord implements ClientModInitializer {
	public static final String ID = "jace_record";

	static KeyMapping recordKey;
	static KeyMapping recordingsKey;

	@Override
	public void onInitializeClient() {
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		recordKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_record.record",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, category));
		recordingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_record.recordings",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_F7, category));

		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (recordKey.consumeClick()) {
				Recorder.toggle();
			}
			while (recordingsKey.consumeClick()) {
				Mc.setScreen(new RecordingsScreen(Mc.screen()));
			}
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> Recorder.stopAndWait());

		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "dot"), JaceRecord::drawDot);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "dot"), (graphics, delta) -> drawDot(graphics));
		//#endif
	}

	/** A small red dot in the top right corner while recording. */
	static void drawDot(GuiGraphicsExtractor graphics) {
		if (!Recorder.recording()) return;
		int x = graphics.guiWidth() - 12;
		int y = 4;
		int red = 0xFFE5322D;
		graphics.fill(x + 2, y, x + 6, y + 8, red);
		graphics.fill(x, y + 2, x + 8, y + 6, red);
		graphics.fill(x + 1, y + 1, x + 7, y + 7, red);
	}

	/** The key's name as the player set it, such as "F7". */
	static Component keyName(KeyMapping key) {
		return key.getTranslatedKeyMessage();
	}

	static Minecraft mc() {
		return Minecraft.getInstance();
	}
}
