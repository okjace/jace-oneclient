package company.jace.socialhud;

import java.lang.reflect.Method;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

/**
 * A message pop-up: OneConfig's own notification (OneClient's look) when OneConfig is there,
 * else Minecraft's toast. A soft ping with it.
 */
final class Popups {
	private Popups() {}

	private static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(6000L);
	private static Method oneConfig;
	private static boolean looked;

	static void show(String title, String text) {
		Minecraft mc = Minecraft.getInstance();
		String body = text.isBlank() ? "Sent something" : text.replace('\n', ' ').trim();
		if (body.length() > 90) body = body.substring(0, 89) + "…";
		if (!sendOneConfig(title, body)) {
			SystemToast.add(mc.gui.toastManager(), TOAST, Component.literal(title), Component.literal(body));
		}
		if (Settings.sound) {
			//#if MC >= 26.4
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING, 1.6f, 0.35f));
			//#else
			mc.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.NOTE_BLOCK_PLING.value(), 1.6f, 0.35f));
			//#endif
		}
	}

	/** A short note (no sound): OneConfig's notification, else Minecraft's toast. */
	static void notice(String title, String text) {
		if (!sendOneConfig(title, text)) {
			SystemToast.addOrUpdate(Minecraft.getInstance().gui.toastManager(), TOAST, Component.literal(title), Component.literal(text));
		}
	}

	/** Notifications.info(title, text, milliseconds), found by name. */
	private static boolean sendOneConfig(String title, String body) {
		if (!looked) {
			looked = true;
			try {
				Class<?> type = Class.forName("org.polyfrost.oneconfig.api.notifications.v1.Notifications", true, Popups.class.getClassLoader());
				oneConfig = type.getMethod("info", String.class, String.class, long.class);
			} catch (ReflectiveOperationException | LinkageError e) {
				oneConfig = null;
			}
		}
		if (oneConfig == null) return false;
		try {
			oneConfig.invoke(null, title, body, 6000L);
			return true;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			oneConfig = null;
			return false;
		}
	}
}
