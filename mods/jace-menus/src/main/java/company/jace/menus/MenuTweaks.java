package company.jace.menus;

import java.util.HashMap;
import java.util.Map;
import java.util.WeakHashMap;

import net.fabricmc.fabric.api.client.screen.v1.Screens;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;

/** Puts the saved changes back on a menu's buttons when it opens. */
final class MenuTweaks {
	/** Where a button sat and what it said before any change. */
	record Original(String key, int x, int y, Component message, boolean active) {}

	private static final Map<AbstractWidget, Original> ORIGINALS = new WeakHashMap<>();

	private MenuTweaks() {}

	static String screenKey(Screen screen) {
		return screen.getClass().getName();
	}

	static Original original(AbstractWidget widget) {
		return ORIGINALS.get(widget);
	}

	/** The button's text key ("menu.singleplayer"), or its text, numbered if two match. */
	private static String baseKey(AbstractWidget widget) {
		Component message = widget.getMessage();
		if (message.getContents() instanceof TranslatableContents translatable) {
			return translatable.getKey();
		}
		String text = message.getString();
		return text.isEmpty() ? widget.getClass().getSimpleName() : "text:" + text;
	}

	static void apply(Screen screen) {
		String screenKey = screenKey(screen);
		MenuConfig config = MenuConfig.get();
		Map<String, Integer> seen = new HashMap<>();
		for (AbstractWidget widget : Screens.getWidgets(screen)) {
			if (JaceMenus.OWN.contains(widget)) {
				continue;
			}
			String base = baseKey(widget);
			int count = seen.merge(base, 1, Integer::sum);
			String key = count == 1 ? base : base + "#" + count;
			ORIGINALS.put(widget, new Original(key, widget.getX(), widget.getY(), widget.getMessage(), widget.active));

			MenuConfig.Tweak tweak = config.find(screenKey, key);
			if (tweak != null) {
				show(widget, tweak);
			}
		}
	}

	/** Makes the button look the way its changes say. */
	static void show(AbstractWidget widget, MenuConfig.Tweak tweak) {
		Original original = ORIGINALS.get(widget);
		if (original == null) {
			return;
		}
		widget.setX(original.x() + tweak.dx);
		widget.setY(original.y() + tweak.dy);
		widget.setMessage(tweak.label == null || tweak.label.isEmpty() ? original.message() : Component.literal(tweak.label));
		widget.setVisible(!tweak.hidden);
		widget.active = !tweak.hidden && original.active();
	}
}
