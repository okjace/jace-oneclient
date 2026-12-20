package company.jace.servermods;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The few Minecraft calls that moved between versions, in one place. */
final class Mc {
	private Mc() {}

	static final SystemToast.SystemToastId TOAST = new SystemToast.SystemToastId(8000L);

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

	/** A short message as Minecraft's toast. */
	static void toast(String title, String text) {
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
