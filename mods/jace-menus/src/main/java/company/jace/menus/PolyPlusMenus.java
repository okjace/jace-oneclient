package company.jace.menus;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.util.List;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.Screen;

/**
 * The OneClient lobby and the Poly+ menu are drawn by Poly+ itself, not with Minecraft's
 * buttons, so their buttons can't be moved or renamed. Poly+ does have settings to hide each
 * part of them; the editor changes those (Poly+'s own, while the game runs). Reached by name,
 * so this mod works the same without Poly+.
 */
public final class PolyPlusMenus {
	private static final String CONFIG = "org.polyfrost.polyplus.client.PolyPlusMainMenuConfig";
	private static final String GUI = "org.polyfrost.polyplus.client.gui.";

	/** A part of the lobby that can be hidden: its name, and Poly+'s setting (getX/setX). */
	record Part(String name, String setting, boolean hides) {}

	static final List<Part> PARTS = List.of(
		new Part("Mods buttons", "HideMainMenuModButtons", true),
		new Part("Friends and chat", "HideMainMenuSocial", true),
		new Part("Cosmetics", "HideMainMenuCosmetics", true),
		new Part("Realms", "HideMainMenuRealms", true),
		new Part("Host a world", "HideMainMenuHostWorld", true),
		new Part("Account switcher", "HideMainMenuAltManager", true),
		new Part("Quickplay", "HideMainMenuQuickplay", true),
		new Part("Footer", "HideMainMenuFooter", true),
		new Part("Swap the side columns", "SwapMainMenuSideColumns", false)
	);

	private PolyPlusMenus() {}

	/** The OneClient lobby or the Poly+ menu. */
	static boolean isPolyPlusMenu(Screen screen) {
		String name = screen.getClass().getName();
		return name.equals(GUI + "PolyPlusLobbyScreen") || name.equals(GUI + "PolyPlusMainMenuScreen");
	}

	private static Class<?> config() throws ClassNotFoundException {
		return Class.forName(CONFIG);
	}

	static boolean available() {
		try {
			config();
			return true;
		} catch (ClassNotFoundException | LinkageError e) {
			return false;
		}
	}

	/** Poly+'s value for this part, or null if this version of Poly+ doesn't have it. */
	static Boolean get(Part part) {
		try {
			Object value = config().getMethod("get" + part.setting()).invoke(null);
			return value instanceof Boolean b ? b : null;
		} catch (ReflectiveOperationException | LinkageError e) {
			return null;
		}
	}

	static boolean set(Part part, boolean value) {
		try {
			Class<?> config = config();
			config.getMethod("set" + part.setting(), boolean.class).invoke(null, value);
			save(config);
			return true;
		} catch (ReflectiveOperationException | LinkageError e) {
			System.err.println("[Jace Menus] couldn't change Poly+'s " + part.setting() + ": " + e);
			return false;
		}
	}

	/** Poly+ saves its settings itself; ask it now too, if it can. */
	private static void save(Class<?> config) {
		try {
			Object instance = config.getField("INSTANCE").get(null);
			for (Class<?> type = instance.getClass(); type != null; type = type.getSuperclass()) {
				for (Method method : type.getDeclaredMethods()) {
					if (method.getName().equals("save") && method.getParameterCount() == 0) {
						method.setAccessible(true);
						method.invoke(instance);
						return;
					}
				}
			}
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			// it saves on its own later
		}
	}

	private static Object barButton;
	private static boolean barTried;
	/** Poly+ asked for its mod buttons and got ours: the lobby shows it in its own style. */
	static volatile boolean barShown;

	/**
	 * Edit menu as one of Poly+'s own mod buttons (like Mod Menu's), with Poly+'s pencil icon.
	 * Made by name, so nothing breaks if a Poly+ update changes it: then there's none.
	 */
	public static synchronized Object barButton() {
		if (!barTried) {
			barTried = true;
			try {
				Class<?> type = Class.forName("org.polyfrost.polyplus.client.gui.ModIntegrationButton");
				Class<?> function0 = Class.forName("kotlin.jvm.functions.Function0");
				Class<?> function1 = Class.forName("kotlin.jvm.functions.Function1");
				Class<?> marker = Class.forName("kotlin.jvm.internal.DefaultConstructorMarker");
				Object unit = Class.forName("kotlin.Unit").getField("INSTANCE").get(null);
				Object present = function(function0, args -> Boolean.TRUE);
				Object open = function(function1, args -> {
					Screen from = args != null && args.length > 0 && args[0] instanceof Screen screen ? screen : null;
					Minecraft client = Minecraft.getInstance();
					client.gui.setScreen(new LobbyEditorScreen(from != null ? from : client.gui.screen()));
					return unit;
				});
				// the 5th value (its logo) is left to Poly+'s default
				barButton = type.getConstructor(String.class, String.class, function0, function1, function0, int.class, marker)
					.newInstance("assets/polyplus/mainmenu/edit-02.svg", "Edit menu", present, open, null, 16, null);
			} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
				System.err.println("[Jace Menus] couldn't add Edit menu to Poly+'s mod buttons: " + e);
			}
		}
		if (barButton != null) {
			barShown = true;
		}
		return barButton;
	}

	private interface Body {
		Object call(Object[] args);
	}

	/** A Kotlin function (Function0 or Function1) made from a Java lambda. */
	private static Object function(Class<?> type, Body body) {
		return Proxy.newProxyInstance(type.getClassLoader(), new Class<?>[] {type}, (proxy, method, args) -> switch (method.getName()) {
			case "invoke" -> body.call(args);
			case "equals" -> proxy == args[0];
			case "hashCode" -> System.identityHashCode(proxy);
			case "toString" -> "Jace Menus " + type.getSimpleName();
			default -> null;
		});
	}
}
