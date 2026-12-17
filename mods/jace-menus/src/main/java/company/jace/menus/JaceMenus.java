package company.jace.menus;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
//#if MC >= 26.4
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
//#endif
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
		OneConfigPage.register();
	}

	private static void afterInit(Minecraft client, Screen screen, int width, int height) {
		if (screen instanceof MenuEditorScreen || screen instanceof RenameScreen || screen instanceof LobbyEditorScreen) {
			return;
		}
		if (PolyPlusMenus.isPolyPlusMenu(screen)) {
			//#if MC >= 26.4
			if (MenuConfig.get().showEditButton && PolyPlusMenus.available()) {
				addLobbyButton(client, screen);
			}
			//#endif
			return;
		}
		MenuTweaks.apply(screen);

		if (MenuConfig.get().showEditButton && (screen instanceof TitleScreen || screen instanceof PauseScreen)) {
			List<AbstractWidget> widgets = Mc.widgets(screen);
			String words = MenuConfig.editLabel();
			Button edit = Button.builder(Component.literal(words),
					button -> Mc.setScreen(new MenuEditorScreen(screen)))
				.bounds(4, 4, Math.max(64, client.font.width(words) + 12), 20)
				.build();
			OWN.add(edit);
			widgets.add(edit);
		}
	}

	//#if MC >= 26.4
	/** Where the lobby's Edit menu button is, in GUI units (worked out each frame). */
	private static int lobbyX, lobbyY, lobbyW, lobbyH;

	/**
	 * The lobby is drawn by Poly+, not with Minecraft's buttons, so the Edit menu button is
	 * drawn and clicked through Fabric's screen events instead of being added as a button.
	 * Only used when it can't be one of the lobby's own mod buttons (see LobbyHooks).
	 * It sits under the ONECLIENT logo, styled like the lobby's dark see-through panels.
	 */
	private static void addLobbyButton(Minecraft client, Screen screen) {
		Component label = Component.literal(MenuConfig.editLabel());
		ScreenEvents.afterExtract(screen).register((current, graphics) -> {
			if (LobbyHooks.active) {
				return; // it's one of the lobby's own mod buttons
			}
			// The logo is laid out in window pixels, so place the button in pixels too
			double scale = Math.max(1, client.getWindow().getGuiScale());
			lobbyX = (int) Math.round(34 / scale);
			lobbyY = (int) Math.round(80 / scale);
			lobbyW = client.font.width(label) + 16;
			lobbyH = 16;
			int x = lobbyX, y = lobbyY, w = lobbyW, h = lobbyH;
			boolean hover = over(graphics.mouseX(), graphics.mouseY());
			int fill = hover ? 0xD0283044 : 0xA0141A26;
			int edge = hover ? 0x50FFFFFF : 0x26FFFFFF;
			// a rounded pill: the corners are left out
			graphics.fill(x + 2, y, x + w - 2, y + h, fill);
			graphics.fill(x, y + 2, x + 2, y + h - 2, fill);
			graphics.fill(x + w - 2, y + 2, x + w, y + h - 2, fill);
			graphics.fill(x + 1, y + 1, x + 2, y + 2, fill);
			graphics.fill(x + w - 2, y + 1, x + w - 1, y + 2, fill);
			graphics.fill(x + 1, y + h - 2, x + 2, y + h - 1, fill);
			graphics.fill(x + w - 2, y + h - 2, x + w - 1, y + h - 1, fill);
			// a thin light edge on top, like the lobby's panels
			graphics.fill(x + 2, y, x + w - 2, y + 1, edge);
			graphics.centeredText(client.font, label, x + w / 2, y + (h - 8) / 2, hover ? 0xFFFFFFFF : 0xFFD8DCE6);
		});
		ScreenMouseEvents.allowMouseClick(screen).register((current, click) -> {
			if (!LobbyHooks.active && over(click.x(), click.y())) {
				Mc.setScreen(new LobbyEditorScreen(current));
				return false;
			}
			return true;
		});
	}

	private static boolean over(double x, double y) {
		return x >= lobbyX && y >= lobbyY && x < lobbyX + lobbyW && y < lobbyY + lobbyH;
	}
	//#endif
}
