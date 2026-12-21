package company.jace.discovery;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/** The few Minecraft calls that moved between versions, in one place. */
final class Mc {
	private Mc() {}

	static void setScreen(Screen screen) {
		Minecraft.getInstance().gui.setScreen(screen);
	}

	static Screen screen() {
		return Minecraft.getInstance().gui.screen();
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

	/** Runs on the game's own thread (for answers that come back from the internet). */
	static void later(Runnable task) {
		Minecraft.getInstance().execute(task);
	}
}
