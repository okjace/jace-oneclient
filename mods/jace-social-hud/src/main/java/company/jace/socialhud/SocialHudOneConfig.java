package company.jace.socialhud;

import org.polyfrost.compose.render.PolyColor;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Color;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Jace Social HUD's page in OneConfig's menu (Right Shift). The settings live in
 * config/jace-social-hud.json (Settings); this page shows them and writes changes back.
 */
public final class SocialHudOneConfig extends Config {
	@Switch(title = "Friends online", description = "Show the Jace Social friends who are online.")
	public static boolean showList = true;

	@Switch(title = "Show when nobody's on", description = "Keep the list on screen when no friend is online.")
	public static boolean showWhenNobody = false;

	@Slider(title = "Most names", description = "How many names the list shows before \"and N more\".", min = 1f, max = 20f, step = 1f)
	public static float maxShown = 8f;

	@Slider(title = "Size", min = 0.5f, max = 2f, step = 0.1f)
	public static float scale = 1f;

	@Slider(title = "Across", description = "How far from the left edge, in % of the screen.", min = 0f, max = 100f, step = 0.5f)
	public static float x = 1f;

	@Slider(title = "Down", description = "How far from the top, in % of the screen.", min = 0f, max = 100f, step = 0.5f)
	public static float y = 35f;

	@Color(title = "Background", category = "Colors")
	public static PolyColor background = new PolyColor(0x80000000);

	@Color(title = "Title color", category = "Colors")
	public static PolyColor headerColor = new PolyColor(0xFF8AB4FF);

	@Color(title = "Name color", category = "Colors")
	public static PolyColor nameColor = new PolyColor(0xFFFFFFFF);

	@Switch(title = "Message pop-ups", description = "A pop-up when someone messages you while you play.", category = "Messages")
	public static boolean popups = true;

	@Switch(title = "Group chats too", description = "Pop-ups for group chats, not only direct messages.", category = "Messages")
	public static boolean groupPopups = true;

	@Switch(title = "Sound", description = "A soft ping with each pop-up.", category = "Messages")
	public static boolean sound = true;

	@Slider(title = "Check every (seconds)", description = "How often to ask Jace OneClient for news.", category = "Messages", min = 5f, max = 60f, step = 1f)
	public static float every = 10f;

	private static SocialHudOneConfig instance;
	private static boolean ready;
	private static int ticks;

	private SocialHudOneConfig() {
		super("jace-social-hud-oneconfig.json", null, "Jace Social HUD", Category.HUD);
	}

	static void create() {
		if (instance != null) return;
		instance = new SocialHudOneConfig();
		Settings.onSave = () -> {
			if (ready) PageSync.show(SocialHudOneConfig.class);
		};
		ClientTickEvents.END_CLIENT_TICK.register(client -> {
			if (ready && ++ticks % 5 == 0 && PageSync.store(SocialHudOneConfig.class)) Settings.save();
		});
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		PageSync.show(SocialHudOneConfig.class); // jace-social-hud.json is the one that counts
		ready = true;
	}
}
