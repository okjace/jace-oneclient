package company.jace.socialhud;

import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;

/**
 * Jace Social HUD's page in OneConfig's menu (Right Shift). The settings live in
 * config/jace-social-hud.json (Settings); this page shows them and writes changes back.
 * Places and sizes are in OneConfig's HUD editor.
 */
public final class SocialHudOneConfig extends Config {
	@Switch(title = "Show Jace Social HUD",
		description = "Turn all the panels on or off. In game, the \"Show or hide Jace Social HUD\" key in Controls does the same. Each panel can also be hidden on its own below or in the HUD editor.")
	public static boolean enabled = true;

	@Switch(title = "Jace Social and friends online", description = "A small Jace Social panel, with your friends who are online right now. Move and resize it in the HUD editor.", category = "On screen")
	public static boolean friendsOn = true;

	@Switch(title = "Party", description = "The people in your Poly+ party, and who's online. Shows only while you're in a party with someone.", category = "On screen")
	public static boolean partyOn = true;

	@Switch(title = "Call", description = "Who you're calling or talking to, who's muted, and for how long. Shows only during a call.", category = "On screen")
	public static boolean callOn = true;

	@Slider(title = "Names shown", description = "How many names a panel lists before \"and more\".", category = "On screen", min = 1f, max = 15f, step = 1f)
	public static float maxShown = 6f;

	@Switch(title = "Rounded corners", category = "Look")
	public static boolean rounded = true;

	@Slider(title = "See-through", description = "How much of the game shows through the panels.", category = "Look", min = 0f, max = 80f, step = 5f)
	public static float seeThrough = 10f;

	@Switch(title = "Message pop-ups", description = "A pop-up when someone messages you on Jace Social while you play.", category = "Messages")
	public static boolean popups = true;

	@Switch(title = "Group chats too", description = "Pop-ups for group chats, not only direct messages.", category = "Messages")
	public static boolean groupPopups = true;

	@Switch(title = "Sound", description = "A soft ping with each pop-up.", category = "Messages")
	public static boolean sound = true;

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
