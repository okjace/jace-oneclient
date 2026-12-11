package company.jace.menus;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.PauseScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.TitleScreen;
import net.minecraft.network.chat.Component;

/**
 * Jace Menus: move, hide and rename the buttons on Minecraft's menus.
 * Changes are kept in config/jace-menus.json and put back every time a menu opens.
 */
public final class JaceMenus implements ClientModInitializer {
	/** Buttons this mod adds itself (never edited). */
	static final Set<AbstractWidget> OWN = Collections.newSetFromMap(new WeakHashMap<>());

	@Override
	public void onInitializeClient() {
		MenuConfig.load();
		ScreenEvents.AFTER_INIT.register(JaceMenus::afterInit);
	}

	private static void afterInit(Minecraft client, Screen screen, int width, int height) {
		if (screen instanceof MenuEditorScreen || screen instanceof RenameScreen || screen instanceof LobbyEditorScreen) {
			return;
		}
		if (PolyPlusMenus.isPolyPlusMenu(screen)) {
			if (MenuConfig.get().showEditButton && PolyPlusMenus.available()) {
				addLobbyButton(client, screen);
			}
			return;
		}
		MenuTweaks.apply(screen);

		if (MenuConfig.get().showEditButton && (screen instanceof TitleScreen || screen instanceof PauseScreen)) {
			List<AbstractWidget> widgets = Screens.getWidgets(screen);
			Button edit = Button.builder(Component.literal("Edit menu"),
					button -> client.gui.setScreen(new MenuEditorScreen(screen)))
				.bounds(4, 4, 64, 20)
				.build();
			OWN.add(edit);
			widgets.add(edit);
		}
	}

	private static final int X = 4;
	private static final int Y = 4;
	private static final int W = 64;
	private static final int H = 20;

	/**
	 * The lobby is drawn by Poly+, not with Minecraft's buttons, so the Edit menu button is
	 * drawn and clicked through Fabric's screen events instead of being added as a button.
	 */
	private static void addLobbyButton(Minecraft client, Screen screen) {
		ScreenEvents.afterExtract(screen).register((current, graphics) -> {
			boolean hover = over(graphics.mouseX(), graphics.mouseY());
			graphics.fill(X, Y, X + W, Y + H, hover ? 0xE0303A46 : 0xC0181C22);
			graphics.fill(X, Y, X + W, Y + 1, 0x40FFFFFF);
			graphics.centeredText(client.font, Component.literal("Edit menu"), X + W / 2, Y + 6, 0xFFFFFFFF);
		});
		ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> {
			if (over(click.x(), click.y())) {
				client.gui.setScreen(new LobbyEditorScreen(current));
				return false;
			}
			return true;
		});
	}

	private static boolean over(double x, double y) {
		return x >= X && y >= Y && x < X + W && y < Y + H;
	}
}
