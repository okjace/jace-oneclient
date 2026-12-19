package company.jace.screenshots;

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
}
