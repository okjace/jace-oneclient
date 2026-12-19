package company.jace.keystrokes;

import org.polyfrost.compose.render.PolyColor;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Color;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Jace Keystrokes' page in OneConfig's menu (Right Shift). The settings live in
 * config/jace-keystrokes.json (Settings); this page shows them and writes changes back.
 */
public final class KeystrokesOneConfig extends Config {
	@Switch(title = "Show keystrokes", description = "Show the keys on screen.")
	public static boolean enabled = true;

	@Slider(title = "Size", description = "How big the keys are.", min = 0.5f, max = 3f, step = 0.1f)
	public static float scale = 1f;

	@Slider(title = "Across", description = "How far from the left edge, in % of the screen. Or drag them with Move.", min = 0f, max = 100f, step = 0.5f)
	public static float x = 1f;

	@Slider(title = "Down", description = "How far from the top, in % of the screen.", min = 0f, max = 100f, step = 0.5f)
	public static float y = 1f;

	@Switch(title = "Mouse buttons", description = "Show the left and right mouse buttons.")
	public static boolean showMouse = true;

	@Switch(title = "Clicks per second", description = "Show clicks per second on the mouse buttons.")
	public static boolean showCps = true;

	@Switch(title = "Space bar", description = "Show the space bar.")
	public static boolean showSpace = true;

	@Switch(title = "Your own keys", description = "Name the keys as they're set in Controls (such as Z Q S D) instead of W A S D.")
	public static boolean boundNames = true;

	@Color(title = "Key color", category = "Colors")
	public static PolyColor keyColor = new PolyColor(0x80000000);

	@Color(title = "Pressed key color", category = "Colors")
	public static PolyColor pressedColor = new PolyColor(0xC0FFFFFF);

	@Color(title = "Letter color", category = "Colors")
	public static PolyColor textColor = new PolyColor(0xFFFFFFFF);

	@Color(title = "Pressed letter color", category = "Colors")
	public static PolyColor pressedTextColor = new PolyColor(0xFF000000);

	@Switch(title = "Letter shadow", category = "Colors")
	public static boolean textShadow = false;

	@Slider(title = "Fade speed", description = "How fast a key lights up and fades back.", category = "Colors", min = 2f, max = 40f, step = 1f)
	public static float fadeSpeed = 12f;

	private static KeystrokesOneConfig instance;
	/** OneConfig has loaded the page (changes before that are its own loading). */
	private static boolean ready;
	private static int ticks;

	private KeystrokesOneConfig() {
		super("jace-keystrokes-oneconfig.json", null, "Jace Keystrokes", Category.HUD);
	}

	static void create() {
		if (instance != null) return;
		instance = new KeystrokesOneConfig();
		Settings.onSave = () -> {
			if (ready) PageSync.show(KeystrokesOneConfig.class);
		};
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (ready && ++ticks % 5 == 0 && PageSync.store(KeystrokesOneConfig.class)) Settings.save();
		});
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		PageSync.show(KeystrokesOneConfig.class); // jace-keystrokes.json is the one that counts
		ready = true;
	}

	@Button(title = "Move the keys", text = "Move", description = "Drag the keys where you want them; scroll over them to change their size.")
	public void move() {
		JaceKeystrokes.openMove();
	}
}
