package company.jace.record;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Puts Jace Record's settings in OneConfig's menu (Right Shift) when OneConfig is installed.
 * Nothing here touches OneConfig's classes until it is known to be there.
 */
final class OneConfigPage {
	private OneConfigPage() {}

	static void register() {
		if (!FabricLoader.getInstance().isModLoaded("oneconfig")) {
			return;
		}
		try {
			Class.forName("org.polyfrost.oneconfig.api.config.v1.Config", false, OneConfigPage.class.getClassLoader());
			JaceRecordOneConfig.create();
		} catch (ClassNotFoundException | LinkageError e) {
			// a OneConfig without this API (another version): the page is left out
			Recorder.LOG.warn("Couldn't add a page to OneConfig: {}", e.toString());
		}
	}
}
