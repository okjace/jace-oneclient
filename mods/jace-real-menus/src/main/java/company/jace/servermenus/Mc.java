package company.jace.servermenus;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** The few Minecraft calls that moved between versions, in one place. */
final class Mc {
	private Mc() {}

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

	/** The menu click sound. */
	static void click() {
		Minecraft.getInstance().getSoundManager().play(
				//#if MC >= 26.4
				net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK));
				//#else
				net.minecraft.client.resources.sounds.SimpleSoundInstance.forUI(net.minecraft.sounds.SoundEvents.UI_BUTTON_CLICK, 1.0f));
				//#endif
	}
}
