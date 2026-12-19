package company.jace.record;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientLifecycleEvents;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

/**
 * Jace Record: a key (F8 to start with, changeable in Controls) starts and stops recording the
 * game, in a world or in the menus, to a video in the game folder's "recordings" folder. A small
 * pill with a red dot and the time shows while it records; F9 mutes the microphone. Another key (F7), a Recordings button on the title screen and
 * the OneConfig page (Right Shift) open the Recordings screen, where a recording can go to
 * Jace Design. Other mods can use company.jace.record.api.RecordApi.
 */
public final class JaceRecord implements ClientModInitializer {
	public static final String ID = "jace_record";

	static KeyMapping recordKey;
	static KeyMapping recordingsKey;
	static KeyMapping muteKey;

	@Override
	public void onInitializeClient() {
		RecordSettings.load();
		Ffmpeg.checkInBackground();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		recordKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_record.record",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_F8, category));
		recordingsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_record.recordings",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_F7, category));
		muteKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_record.mute",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_F9, category));

		// In a world with no menu open, keys reach the key mappings
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (recordKey.consumeClick()) {
				Recorder.toggle();
			}
			while (recordingsKey.consumeClick()) {
				Mc.setScreen(new RecordingsScreen(Mc.screen()));
			}
			while (muteKey.consumeClick()) {
				Recorder.toggleMute();
			}
		});
		// With a menu open (the title screen, the pause menu, any other) they don't, so they're caught here
		ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
			// before the menu itself, so a menu that uses every key (like the lobby) can't swallow them
			ScreenKeyboardEvents.beforeKeyPress(screen).register(JaceRecord::menuKey);
			//#if MC >= 26.4
			ScreenEvents.afterExtract(screen).register((s, graphics) -> Indicator.draw(graphics));
			//#else
			ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, delta) -> Indicator.draw(graphics));
			//#endif
			if (screen instanceof TitleScreen && RecordSettings.titleButton) {
				Screens.getWidgets(screen).add(Button.builder(Component.literal("Recordings"),
						b -> Mc.setScreen(new RecordingsScreen(screen))).bounds(4, 28, 80, 20).build());
			}
		});
		ClientLifecycleEvents.CLIENT_STOPPING.register(mc -> Recorder.stopAndWait());

		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "dot"), JaceRecord::hud);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "dot"), (graphics, delta) -> hud(graphics));
		//#endif

		OneConfigPage.register();
	}

	private static void menuKey(Screen screen, KeyEvent key) {
		// leave keys alone while choosing a key in Controls or typing in a text box
		if (screen instanceof KeyBindsScreen || screen.getFocused() instanceof EditBox) return;
		if (recordKey.matches(key)) {
			Recorder.toggle();
		} else if (recordingsKey.matches(key) && !(screen instanceof RecordingsScreen)) {
			Mc.setScreen(new RecordingsScreen(screen));
		} else if (muteKey.matches(key)) {
			Recorder.toggleMute();
		}
	}

	/** In a world; with a menu open the menu draws the indicator over itself instead. */
	private static void hud(GuiGraphicsExtractor graphics) {
		if (Mc.screen() == null) Indicator.draw(graphics);
	}

	/** The key's name as the player set it, such as "F7". */
	static Component keyName(KeyMapping key) {
		return key.getTranslatedKeyMessage();
	}

	static Minecraft mc() {
		return Minecraft.getInstance();
	}
}
