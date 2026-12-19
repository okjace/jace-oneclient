package company.jace.screenshots;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Comparator;
import java.util.stream.Stream;

import com.mojang.blaze3d.platform.InputConstants;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.keymapping.v1.KeyMappingHelper;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.options.controls.KeyBindsScreen;
import net.minecraft.resources.Identifier;

/**
 * Jace Screenshots: after each screenshot (F2), a pop-up with Copy, Share (to a Jace Social
 * chat) and Jace Design. The options key (B, changeable in Controls) opens the same choices
 * for the latest screenshot as a screen, since in the world the mouse turns the camera.
 */
public final class JaceScreenshots implements ClientModInitializer {
	public static final String ID = "jace_screenshots";

	private static KeyMapping optionsKey;

	@Override
	public void onInitializeClient() {
		Settings.load();
		KeyMapping.Category category = KeyMapping.Category.register(Identifier.fromNamespaceAndPath(ID, ID));
		optionsKey = KeyMappingHelper.registerKeyMapping(new KeyMapping("key.jace_screenshots.options",
				InputConstants.Type.KEYBOARD, InputConstants.KEY_B, category));
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			while (optionsKey.consumeClick()) openOptions();
		});
		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "toast"), ShotToast::draw);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "toast"), (graphics, delta) -> ShotToast.draw(graphics));
		//#endif
		// With a menu open: the pop-up is drawn over it, its buttons can be clicked, and the key works
		ScreenEvents.AFTER_INIT.register((mc, screen, width, height) -> {
			//#if MC >= 26.4
			ScreenEvents.afterExtract(screen).register((s, graphics) -> ShotToast.draw(graphics));
			//#else
			ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, delta) -> ShotToast.draw(graphics));
			//#endif
			ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> !ShotToast.click(s.width, s.height, event));
			ScreenKeyboardEvents.afterKeyPress(screen).register((s, key) -> {
				if (s instanceof KeyBindsScreen || s instanceof ShotScreen || s instanceof ShareScreen || s.getFocused() instanceof EditBox) return;
				if (optionsKey.matches(key) && ShotToast.current() != null) openOptions();
			});
		});
		OneConfigPage.register();
	}

	static void openOptions() {
		Path file = ShotToast.current();
		if (file == null) file = Shots.latest != null ? Shots.latest : newest();
		ShotToast.hide();
		Mc.setScreen(new ShotScreen(Mc.screen(), file));
	}

	/** The newest picture in the screenshots folder (one from before this game started). */
	private static Path newest() {
		try (Stream<Path> files = Files.list(Shots.folder())) {
			return files.filter(p -> p.getFileName().toString().endsWith(".png"))
				.max(Comparator.comparingLong(p -> p.toFile().lastModified())).orElse(null);
		} catch (IOException e) {
			return null;
		}
	}

	/** "B: options", with the key as it's set. */
	static String optionsKeyName() {
		return optionsKey == null || optionsKey.isUnbound() ? null : optionsKey.getTranslatedKeyMessage().getString() + ": options";
	}
}
