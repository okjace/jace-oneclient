package company.jace.zoom;

import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Jace Zoom's page in OneConfig's menu (Right Shift). The settings live in config/jace-zoom.json
 * (Settings); this page shows them and writes changes back. The key is in Controls.
 */
public final class ZoomOneConfig extends Config {
	@Slider(title = "Zoom", description = "How far the zoom key zooms in (4 is four times closer). Change the key (C) in Controls.", min = 1.5f, max = 20f, step = 0.5f)
	public static float zoom = 4f;

	@Switch(title = "Smooth zoom", description = "Glide in and out instead of jumping.")
	public static boolean smooth = true;

	@Slider(title = "Smoothness", description = "How fast it glides (lower is slower).", min = 2f, max = 30f, step = 1f)
	public static float smoothSpeed = 10f;

	@Switch(title = "Scroll to zoom further", description = "Scroll while holding the key to zoom in or out more.")
	public static boolean scroll = true;

	@Slider(title = "Scroll step", description = "How much each scroll step zooms.", min = 1.05f, max = 2f, step = 0.05f)
	public static float scrollStep = 1.25f;

	@Slider(title = "Furthest zoom", description = "The most scrolling can zoom in.", min = 5f, max = 100f, step = 1f)
	public static float maxZoom = 50f;

	@Switch(title = "Start over each time", description = "Each zoom starts from the Zoom setting, forgetting the last scroll.")
	public static boolean resetScroll = true;

	@Switch(title = "Slower mouse", description = "Turn slower while zoomed in, so aiming stays steady.")
	public static boolean slowerMouse = true;

	@Switch(title = "Cinematic camera", description = "Use Minecraft's smooth cinematic camera while zoomed in.")
	public static boolean cinematic = false;

	@Switch(title = "Press to toggle", description = "Press the key once to zoom and again to stop, instead of holding it.")
	public static boolean toggle = false;

	private static ZoomOneConfig instance;
	private static boolean ready;
	private static int ticks;

	private ZoomOneConfig() {
		super("jace-zoom-oneconfig.json", null, "Jace Zoom", Category.QOL);
	}

	static void create() {
		if (instance != null) return;
		instance = new ZoomOneConfig();
		Settings.onSave = () -> {
			if (ready) PageSync.show(ZoomOneConfig.class);
		};
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (ready && ++ticks % 5 == 0 && PageSync.store(ZoomOneConfig.class)) Settings.save();
		});
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		PageSync.show(ZoomOneConfig.class); // jace-zoom.json is the one that counts
		ready = true;
	}
}
