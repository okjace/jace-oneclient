package company.jace.record;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The few Minecraft calls that moved between versions, in one place. */
final class Mc {
	private Mc() {}

	static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(6000L);

	static void setScreen(Screen screen) {
		//#if MC >= 26.2
		Minecraft.getInstance().gui.setScreen(screen);
		//#else
		Minecraft.getInstance().setScreen(screen);
		//#endif
	}

	static Screen screen() {
		//#if MC >= 26.2
		return Minecraft.getInstance().gui.screen();
		//#else
		return Minecraft.getInstance().screen;
		//#endif
	}

	/** A short message: OneConfig's own notification when it's there (OneClient's look), else a toast. */
	static void toast(String title, String text) {
		boolean problem = title.startsWith("Can't") || title.startsWith("Couldn't") || title.contains("not saved")
				|| title.contains("stopped");
		if (OneConfigPage.notify(title, text, problem, null, null)) return;
		Minecraft mc = Minecraft.getInstance();
		SystemToast.addOrUpdate(mc.gui.toastManager(), TOAST, Component.literal(title), Component.literal(text));
	}

	/** The menu click sound. */
	static void click() {
		Minecraft.getInstance().getSoundManager().play(
				//#if MC >= 26.4
				net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK));
				//#else
				net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
				//#endif
	}

	static void chat(Component message) {
		Minecraft mc = Minecraft.getInstance();
		mc.gui.hud.getChat().addClientSystemMessage(message);
	}
}
