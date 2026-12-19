package company.jace.socialhud;

import java.lang.reflect.Method;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Puts the three panels in OneConfig's HUD editor when OneConfig is installed, so they can be
 * moved, resized and switched off there like OneClient's own HUD. Without OneConfig they stay
 * in their usual places. Nothing here touches OneConfig's classes until it is known to be there.
 */
final class HudEditor {
	private HudEditor() {}

	private static Object manager;
	private static Method editorOpen;
	private static boolean registered;

	/** Once the game has started (OneConfig is ready by then). */
	static void register() {
		if (registered || !FabricLoader.getInstance().isModLoaded("oneconfig")) return;
		registered = true;
		try {
			Class.forName("org.polyfrost.oneconfig.api.hud.v1.OneConfigHudWrapper", false, HudEditor.class.getClassLoader());
			for (Element element : Elements.ALL) new EditorHud(element).register();
			Class<?> type = Class.forName("org.polyfrost.oneconfig.api.hud.v1.HudManager", true, HudEditor.class.getClassLoader());
			manager = type.getField("INSTANCE").get(null);
			editorOpen = type.getMethod("isEditorOpen");
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			// a OneConfig without this HUD API: the panels keep their usual places
			System.err.println("[Jace Social HUD] couldn't add the panels to OneConfig's HUD editor: " + e);
		}
	}

	/** OneConfig's HUD editor is open (the panels show a sample to move). */
	static boolean editing() {
		if (editorOpen == null) return false;
		try {
			return (Boolean) editorOpen.invoke(manager);
		} catch (ReflectiveOperationException | RuntimeException e) {
			editorOpen = null;
			return false;
		}
	}
}
