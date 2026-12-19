package company.jace.screenshots;

import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Jace Screenshots' page in OneConfig's menu (Right Shift). The settings live in
 * config/jace-screenshots.json (Settings); this page shows them and writes changes back.
 */
public final class ScreenshotsOneConfig extends Config {
	@Switch(title = "Pop-up after a screenshot", description = "Copy, Share and Jace Design buttons after each screenshot. Press B (Controls) for them in the world.")
	public static boolean popup = true;

	@Slider(title = "Pop-up time (seconds)", min = 3f, max = 30f, step = 1f)
	public static float seconds = 8f;

	@Switch(title = "Copy every screenshot", description = "Put each new screenshot's picture on the clipboard right away.")
	public static boolean autoCopy = false;

	private static ScreenshotsOneConfig instance;
	private static boolean ready;
	private static int ticks;

	private ScreenshotsOneConfig() {
		super("jace-screenshots-oneconfig.json", null, "Jace Screenshots", Category.QOL);
	}

	static void create() {
		if (instance != null) return;
		instance = new ScreenshotsOneConfig();
		Settings.onSave = () -> {
			if (ready) PageSync.show(ScreenshotsOneConfig.class);
		};
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (ready && ++ticks % 5 == 0 && PageSync.store(ScreenshotsOneConfig.class)) Settings.save();
		});
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		PageSync.show(ScreenshotsOneConfig.class); // jace-screenshots.json is the one that counts
		ready = true;
	}

	@Button(title = "Latest screenshot", text = "Open", description = "Copy, share or open your latest screenshot.")
	public void latest() {
		JaceScreenshots.openOptions();
	}

	@Button(title = "Screenshots folder", text = "Open")
	public void folder() {
		Actions.openFolder();
	}
}
