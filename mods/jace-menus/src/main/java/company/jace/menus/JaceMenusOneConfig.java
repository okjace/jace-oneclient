package company.jace.menus;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;

/**
 * Jace Menus' page in OneConfig's menu (Right Shift). The settings still live in
 * config/jace-menus.json (MenuConfig); this page shows them and writes changes back.
 */
public final class JaceMenusOneConfig extends Config {
	@Switch(title = "Edit menu button",
		description = "Show the Edit menu button on the title screen, the pause menu and the lobby's top row.")
	public static boolean showEditButton = true;

	@Text(title = "Edit button words",
		description = "What the Edit menu button says. Leave it empty for \"Edit menu\".",
		placeholder = "Edit menu")
	public static String editButtonText = "";

	@Switch(title = "Hide the Discord button",
		description = "Leave the Discord button out of the OneClient lobby's top row.")
	public static boolean hideDiscord = false;

	@Switch(title = "Lobby behind menus",
		description = "Keep the lobby's scene and music behind the other menus.")
	public static boolean lobbyEverywhere = true;

	@Switch(title = "Lobby-style buttons",
		description = "Draw Minecraft's buttons like the lobby's (navy, rounded) outside a world.")
	public static boolean lobbyButtons = true;

	private static JaceMenusOneConfig instance;
	/** OneConfig has loaded the page (changes before that are its own loading). */
	private static boolean ready;
	/** Something changed on the page; written to jace-menus.json on the next tick. */
	private static boolean changed;

	private JaceMenusOneConfig() {
		super("jace-menus-oneconfig.json", null, "Jace Menus", Category.QOL);
		for (String name : new String[] {"showEditButton", "editButtonText", "hideDiscord", "lobbyEverywhere", "lobbyButtons"}) {
			addCallback(name, () -> changed = ready);
		}
	}

	static void create() {
		if (instance == null) {
			instance = new JaceMenusOneConfig();
			MenuConfig.onSave = JaceMenusOneConfig::show;
			ClientTickEvents.END_CLIENT_TICK.register(client -> {
				if (changed) {
					changed = false;
					store();
				}
			});
		}
	}

	@Override
	protected void onInitialized(Tree tree) {
		super.onInitialized(tree);
		show(); // jace-menus.json is the one that counts
		ready = true;
	}

	@Button(title = "Lobby editor", text = "Open",
		description = "Show or hide each part of the OneClient lobby (Poly+).")
	public void openLobbyEditor() {
		Mc.setScreen(new LobbyEditorScreen(Mc.screen()));
	}

	/** jace-menus.json -> this page. */
	private static void show() {
		MenuConfig config = MenuConfig.get();
		showEditButton = config.showEditButton;
		editButtonText = config.editButtonText == null ? "" : config.editButtonText;
		hideDiscord = config.hideDiscord;
		lobbyEverywhere = config.lobbyEverywhere;
		lobbyButtons = config.lobbyButtons;
	}

	/** This page -> jace-menus.json. */
	private static void store() {
		MenuConfig config = MenuConfig.get();
		config.showEditButton = showEditButton;
		config.editButtonText = editButtonText;
		config.hideDiscord = hideDiscord;
		config.lobbyEverywhere = lobbyEverywhere;
		config.lobbyButtons = lobbyButtons;
		MenuConfig.save();
	}
}
