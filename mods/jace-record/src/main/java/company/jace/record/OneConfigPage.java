package company.jace.record;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;

/**
 * Jace Record's ties to OneConfig, when OneConfig is installed: its page in the menu (Right Shift),
 * the indicator as a HUD element in the HUD editor, and OneConfig's own notifications. Nothing here
 * touches OneConfig's classes until they are known to be there; each part that fails is left out.
 */
final class OneConfigPage {
	private OneConfigPage() {}

	private static boolean page;
	private static boolean notifications;
	private static boolean hud;
	private static boolean hudTried;

	static void register() {
		if (!FabricLoader.getInstance().isModLoaded("oneconfig")) return;
		if (has("org.polyfrost.oneconfig.api.config.v1.Config")) {
			try {
				JaceRecordOneConfig.create();
				page = true;
			} catch (LinkageError | RuntimeException e) {
				Recorder.LOG.warn("Couldn't add a page to OneConfig: {}", e.toString());
			}
		}
		notifications = has("org.polyfrost.oneconfig.api.notifications.v1.Notifications$Builder");
		// the HUD editor is ready once the game is: add the indicator on the first tick
		ClientTickEvents.END_CLIENT_TICK.register(mc -> {
			if (hudTried) return;
			hudTried = true;
			if (!has("org.polyfrost.oneconfig.api.hud.v1.OneConfigHudWrapper")) return;
			try {
				RecordHud.add();
				hud = true;
			} catch (LinkageError | RuntimeException e) {
				Recorder.LOG.warn("Couldn't add the indicator to OneConfig's HUD editor: {}", e.toString());
			}
		});
	}

	private static boolean has(String name) {
		try {
			Class.forName(name, false, OneConfigPage.class.getClassLoader());
			return true;
		} catch (ClassNotFoundException | LinkageError e) {
			return false;
		}
	}

	/** Shows settings changed elsewhere (such as the recording style) on the Right Shift page. */
	static void refreshPage() {
		if (!page) return;
		try {
			JaceRecordOneConfig.refresh();
		} catch (LinkageError | RuntimeException e) {
			page = false;
		}
	}

	/** The indicator is in OneConfig's HUD editor. */
	static boolean hud() {
		return hud;
	}

	/** OneConfig's HUD editor is open (so the indicator shows, to be moved). */
	static boolean editing() {
		if (!hud) return false;
		try {
			return RecordHud.editorOpen();
		} catch (LinkageError | RuntimeException e) {
			return false;
		}
	}

	/** A notification in OneClient's own look; false if there's no OneConfig to show it. */
	static boolean notify(String title, String text, boolean problem, String[] labels, Runnable[] actions) {
		if (!notifications) return false;
		try {
			OneConfigNotify.send(title, text, problem, labels, actions);
			return true;
		} catch (LinkageError | RuntimeException e) {
			notifications = false;
			Recorder.LOG.warn("OneConfig's notifications didn't work: {}", e.toString());
			return false;
		}
	}

	/** Runs an action on the game's thread (OneConfig may call it from its own). */
	static Runnable onGame(Runnable action) {
		return () -> Minecraft.getInstance().execute(action);
	}
}
