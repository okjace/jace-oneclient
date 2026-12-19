package company.jace.socialhud;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/** A message pop-up: Minecraft's own toast in the top right, with a soft ping. */
final class Popups {
	private Popups() {}

	private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(6000L);

	static void show(String title, String text) {
		Minecraft mc = Minecraft.getInstance();
		String body = text.isBlank() ? "Sent something" : text.replace('\n', ' ');
		if (body.length() > 80) body = body.substring(0, 79) + "…";
		SystemToast.add(mc.gui.toastManager(), TOAST, Component.literal(title), Component.literal(body));
		if (Settings.sound) {
			//#if MC >= 26.4
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.6f, 0.4f));
			//#else
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.6f, 0.4f));
			//#endif
		}
	}
}
