package company.jace.menus;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Puts Jace Menus' settings in OneConfig's menu (Right Shift) when OneConfig is installed.
 * Nothing here touches OneConfig's classes until it is known to be there.
 */
public final class OneConfigPage {
	private OneConfigPage() {}

	/** Jace Menus' page is in OneConfig, with OneClient's main menu options on it. */
	static volatile boolean active;

	/**
	 * OneConfig's page list and search ask this (JaceMenusMixinPlugin): OneClient's own
	 * "Main Menu (OneClient)" page is left out, because Jace Menus' page has its options.
	 */
	public static boolean hidesPage(Object page) {
		if (!active || page == null) {
			return false;
		}
		try {
			Object id = page.getClass().getMethod("getId").invoke(page);
			return id instanceof String text && hidesPageId(text);
		} catch (ReflectiveOperationException | RuntimeException e) {
			return false;
		}
	}

	public static boolean hidesPageId(String id) {
		if (!active || id == null) {
			return false;
		}
		String name = id.toLowerCase(java.util.Locale.ROOT);
		if (name.endsWith(".json")) {
			name = name.substring(0, name.length() - 5);
		}
		return name.equals("polyplus-mainmenu");
	}

	static void register() {
		if (!FabricLoader.getInstance().isModLoaded("oneconfig")) {
			return;
		}
		try {
			Class.forName("org.polyfrost.oneconfig.api.config.v1.Config", false, OneConfigPage.class.getClassLoader());
			JaceMenusOneConfig.create();
			active = PolyPlusMenus.available();
		} catch (ClassNotFoundException | LinkageError e) {
			// a OneConfig without this API (another version): the page is left out
			System.err.println("[Jace Menus] couldn't add a page to OneConfig: " + e);
		}
	}
}
