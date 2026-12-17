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

	static void toast(String title, String text) {
		Minecraft mc = Minecraft.getInstance();
		SystemToast.addOrUpdate(mc.gui.toastManager(), TOAST, Component.literal(title), Component.literal(text));
	}

	static void chat(Component message) {
		Minecraft mc = Minecraft.getInstance();
		mc.gui.hud.getChat().addClientSystemMessage(message);
	}
}
