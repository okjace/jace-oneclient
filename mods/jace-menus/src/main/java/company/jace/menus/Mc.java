package company.jace.menus;

import java.util.List;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;

/** The few Minecraft calls that moved between versions, in one place. */
public final class Mc {
	private Mc() {}

	public static void setScreen(Screen screen) {
		//#if MC >= 26.2
		Minecraft.getInstance().gui.setScreen(screen);
		//#else
		Minecraft.getInstance().setScreen(screen);
		//#endif
	}

	public static Screen screen() {
		//#if MC >= 26.2
		return Minecraft.getInstance().gui.screen();
		//#else
		return Minecraft.getInstance().screen;
		//#endif
	}

	public static void setVisible(AbstractWidget widget, boolean visible) {
		//#if MC >= 26.4
		widget.setVisible(visible);
		//#else
		widget.visible = visible;
		//#endif
	}

	/** A menu's buttons and other widgets (changes to the list change the menu). */
	public static List<AbstractWidget> widgets(Screen screen) {
		//#if MC >= 26.1
		return Screens.getWidgets(screen);
		//#else
		return Screens.getButtons(screen);
		//#endif
	}

	public static boolean inWorld() {
		return Minecraft.getInstance().level != null;
	}
}
