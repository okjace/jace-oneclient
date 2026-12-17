package company.jace.menus.legacy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import company.jace.menus.MenuConfig;
import company.jace.menus.legacy.mixin.ButtonWidgetAccessor;
import company.jace.menus.legacy.mixin.ScreenAccessor;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screen.menu.GameMenuScreen;
import net.minecraft.client.gui.screen.Screen;
import net.minecraft.client.gui.screen.menu.TitleScreen;
import net.minecraft.client.gui.widget.ButtonWidget;

/** Puts the saved changes back on a menu's buttons when it opens (1.8.9). */
public final class LegacyTweaks {
	/** The Edit menu button's id: far from the game's own. */
	static final int EDIT_ID = 0x7ACE;

	/** Where a button sat and what it said before any change. */
	static final class Original {
		final String key;
		final int x;
		final int y;
		final String message;
		final boolean active;

		Original(String key, int x, int y, String message, boolean active) {
			this.key = key;
			this.x = x;
			this.y = y;
			this.message = message;
			this.active = active;
		}
	}

	private static final Map<ButtonWidget, Original> ORIGINALS = new WeakHashMap<>();

	private LegacyTweaks() {}

	static String screenKey(Screen screen) {
		return screen.getClass().getName();
	}

	static Original original(ButtonWidget button) {
		return ORIGINALS.get(button);
	}

	static List<ButtonWidget> buttons(Screen screen) {
		return ((ScreenAccessor) screen).jaceMenus$buttons();
	}

	static int width(ButtonWidget button) {
		return ((ButtonWidgetAccessor) button).jaceMenus$width();
	}

	static int height(ButtonWidget button) {
		return ((ButtonWidgetAccessor) button).jaceMenus$height();
	}

	public static void opened(Screen screen) {
		if (screen instanceof LegacyEditorScreen || screen instanceof LegacyRenameScreen) {
			return;
		}
		String screenKey = screenKey(screen);
		MenuConfig config = MenuConfig.get();
		Map<String, Integer> seen = new HashMap<>();
		for (ButtonWidget button : buttons(screen)) {
			// 1.8.9 buttons have no text key, but they do have a number the menu gives them
			String base = "id:" + button.id;
			Integer count = seen.get(base);
			count = count == null ? 1 : count + 1;
			seen.put(base, count);
			String key = count == 1 ? base : base + "#" + count;
			ORIGINALS.put(button, new Original(key, button.x, button.y, button.message, button.active));
			MenuConfig.Tweak tweak = config.find(screenKey, key);
			if (tweak != null) {
				show(button, tweak);
			}
		}
		if (MenuConfig.get().showEditButton && (screen instanceof TitleScreen || screen instanceof GameMenuScreen)) {
			String words = MenuConfig.editLabel();
			int width = Math.max(64, Minecraft.getInstance().textRenderer.getWidth(words) + 12);
			buttons(screen).add(new ButtonWidget(EDIT_ID, 4, 4, width, 20, words));
		}
	}

	public static boolean clicked(Screen screen, ButtonWidget button) {
		if (button.id == EDIT_ID && !(screen instanceof LegacyEditorScreen)) {
			Minecraft.getInstance().openScreen(new LegacyEditorScreen(screen));
			return true;
		}
		return false;
	}

	/** Makes the button look the way its changes say. */
	static void show(ButtonWidget button, MenuConfig.Tweak tweak) {
		Original original = ORIGINALS.get(button);
		if (original == null) {
			return;
		}
		button.x = original.x + tweak.dx;
		button.y = original.y + tweak.dy;
		button.message = tweak.label == null || tweak.label.isEmpty() ? original.message : tweak.label;
		button.visible = !tweak.hidden;
		button.active = !tweak.hidden && original.active;
	}
}
