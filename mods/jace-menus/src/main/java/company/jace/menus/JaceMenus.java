package company.jace.menus;

import java.util.Collections;
import java.util.List;
import java.util.Set;
import java.util.WeakHashMap;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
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
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			Screen menu = editNext;
			if (menu != null && Mc.screen() == menu) {
				editNext = null;
				openEditor(menu);
			}
		});
		OneConfigPage.register();
	}

	/** A menu just opened to be edited (from the Right Shift menu): the editor opens over it next tick. */
	private static volatile Screen editNext;

	/** Opens a menu, then the editor over it (so the menu is laid out first). */
	public static void editMenu(Screen menu) {
		editNext = menu;
		Mc.setScreen(menu);
	}

	/** The editor for this menu: the lobby's own for Poly+'s menus, the button editor for the rest. */
	static void openEditor(Screen menu) {
		Mc.setScreen(PolyPlusMenus.isPolyPlusMenu(menu) ? new LobbyEditorScreen(menu) : new MenuEditorScreen(menu));
	}

	/** Ctrl+E on any menu edits it. */
	private static void editKey(Screen screen) {
		//#if MC >= 1.21.9
		ScreenKeyboardEvents.allowKeyPress(screen).register((current, key) -> {
			if (key.key() == com.mojang.blaze3d.platform.InputConstants.KEY_E && key.hasControlDown() && MenuConfig.get().editKey) {
				openEditor(current);
				return false;
			}
			return true;
		});
		//#else
		ScreenKeyboardEvents.allowKeyPress(screen).register((current, key, scancode, modifiers) -> {
			if (key == com.mojang.blaze3d.platform.InputConstants.KEY_E && (modifiers & 2 /* Ctrl */) != 0
					&& MenuConfig.get().editKey) {
				openEditor(current);
				return false;
			}
			return true;
		});
		//#endif
	}

	private static void afterInit(Minecraft client, Screen screen, int width, int height) {
		if (screen instanceof MenuEditorScreen || screen instanceof RenameScreen || screen instanceof LobbyEditorScreen) {
			return;
		}
		editKey(screen);
		if (PolyPlusMenus.isPolyPlusMenu(screen)) {
			//#if MC >= 26.4
			if (MenuConfig.get().recordButton && RecordBridge.available()) {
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
	/** Where the lobby's Record button is, in GUI units (worked out each frame). */
	private static int lobbyX, lobbyY, lobbyW, lobbyH;

	/**
	 * The lobby is drawn by Poly+, not with Minecraft's buttons, so the Record button is
	 * drawn and clicked through Fabric's screen events instead of being added as a button.
	 * Only used when it can't be one of the lobby's own mod buttons (see LobbyHooks).
	 * It sits under the ONECLIENT logo, styled like the lobby's dark see-through panels.
	 */
	private static void addLobbyButton(Minecraft client, Screen screen) {
		ScreenEvents.afterExtract(screen).register((current, graphics) -> {
			Component label = Component.literal(RecordBridge.recording() ? "\u25A0 Stop recording" : "\u25CF Record");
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
				RecordBridge.toggle();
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
