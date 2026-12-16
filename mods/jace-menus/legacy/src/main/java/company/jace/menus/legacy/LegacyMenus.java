package company.jace.menus.legacy;

import company.jace.menus.MenuConfig;
import net.fabricmc.api.ClientModInitializer;

/** Jace Menus for Minecraft 1.8.9: move, hide and rename the buttons on its menus. */
public final class LegacyMenus implements ClientModInitializer {
	@Override
	public void onInitializeClient() {
		MenuConfig.load();
	}
}
