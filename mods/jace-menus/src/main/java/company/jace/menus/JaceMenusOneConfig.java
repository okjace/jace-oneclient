package company.jace.menus;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import org.polyfrost.oneconfig.api.config.v1.Config;
import org.polyfrost.oneconfig.api.config.v1.Tree;
import org.polyfrost.oneconfig.api.config.v1.annotations.Button;
import org.polyfrost.oneconfig.api.config.v1.annotations.Dropdown;
import org.polyfrost.oneconfig.api.config.v1.annotations.Slider;
import org.polyfrost.oneconfig.api.config.v1.annotations.Switch;
import org.polyfrost.oneconfig.api.config.v1.annotations.Text;

/**
 * Jace Menus' page in OneConfig's menu (Right Shift). The settings still live in
 * config/jace-menus.json (MenuConfig); this page shows them and writes changes back.
 */
public final class JaceMenusOneConfig extends Config {
	@Switch(title = "Edit menu button",
		description = "Show an Edit menu button on the title screen and the pause menu. Ctrl+E edits any menu either way.")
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


	@Switch(title = "Lobby music in every menu",
		description = "Keep the OneClient lobby's music playing in every menu while you're not in a world.")
	public static boolean lobbyMusic = true;

	@Switch(title = "Ctrl+E edits menus",
		description = "Press Ctrl+E on any menu to move, hide or rename its buttons.")
	public static boolean editKey = true;

	@Switch(title = "Record button in the lobby",
		description = "Show Jace Record's Record button in the lobby's top row (needs Jace Record).")
	public static boolean recordButton = true;

	@Switch(title = "Jace Menus looks", category = "Looks",
		description = "All of Jace Menus' custom looks at once. Off: buttons, sliders, the hotbar and chests look like Minecraft's again.")
	public static boolean customLooks = true;

	@Switch(title = "OneClient-style buttons", category = "Looks",
		description = "Draw every menu's buttons like OneClient's (navy, rounded), in a world too.")
	public static boolean lobbyButtons = true;

	@Switch(title = "OneClient-style sliders", category = "Looks",
		description = "Draw every menu's sliders like OneClient's.")
	public static boolean sliderLook = true;

	@Switch(title = "OneClient-style hotbar", category = "Looks",
		description = "Draw the hotbar in OneClient's look.")
	public static boolean hotbarLook = true;

	@Switch(title = "Dark inventory", category = "Looks",
		description = "Draw the inventory, chests, furnaces and other containers dark, in OneClient's navy.")
	public static boolean darkInventory = true;

	@Slider(title = "Hotbar left / right", category = "Hotbar", min = -200, max = 200, step = 1,
		description = "Move the hotbar sideways (with the hearts, food and experience bar).")
	public static float hotbarX = 0;

	@Slider(title = "Hotbar up / down", category = "Hotbar", min = -200, max = 0, step = 1,
		description = "Move the hotbar up from the bottom of the screen.")
	public static float hotbarY = 0;

	// OneClient's own main menu settings (Poly+), here instead of on its own page, which is
	// hidden. They're Poly+'s values: read from it and written back to it.
	@Dropdown(title = "Main menu", category = "Main Menu", options = {"OneClient lobby", "Poly+ menu", "Minecraft's menu"},
		description = "Which main menu the game starts on.")
	public static int mainMenu = 0;

	@Switch(title = "Hide Quickplay", category = "Main Menu", description = "Hide the Quickplay recent servers panel in the lobby.")
	public static boolean hideQuickplay = false;

	@Switch(title = "Swap Quickplay and player preview", category = "Main Menu",
		description = "Quickplay on the right and your player preview on the left.")
	public static boolean swapColumns = false;

	@Switch(title = "Hide the account switcher", category = "Main Menu", description = "Hide the account (alt) manager in the lobby.")
	public static boolean hideAltManager = false;

	@Switch(title = "Hide Social", category = "Main Menu", description = "Hide the Social tab in the lobby.")
	public static boolean hideSocial = false;

	@Switch(title = "Hide Wardrobe", category = "Main Menu", description = "Hide the Wardrobe (cosmetics) tab in the lobby.")
	public static boolean hideCosmetics = false;

	@Switch(title = "Hide Realms", category = "Main Menu", description = "Hide the Realms button in the lobby.")
	public static boolean hideRealms = false;

	@Switch(title = "Hide Host a world", category = "Main Menu", description = "Hide the Host a world button in the lobby.")
	public static boolean hideHostWorld = false;

	@Switch(title = "Hide the mods buttons", category = "Main Menu", description = "Hide the mods buttons in the lobby.")
	public static boolean hideModButtons = false;

	@Switch(title = "Hide the footer", category = "Main Menu", description = "Hide the lobby's footer.")
	public static boolean hideFooter = false;

	@Dropdown(title = "Menu frame rate", category = "Main Menu", options = {"Minecraft's", "Smart", "Custom"},
		description = "How fast the menus are drawn. Smart keeps them smooth without wasting power.")
	public static int fpsLimitMode = 1;

	@Slider(title = "Custom menu frame rate", category = "Main Menu", min = 10, max = 240, step = 5,
		description = "Frames per second in the menus, when the frame rate is Custom.")
	public static float fpsLimit = 60;

	@Dropdown(title = "Menu background", category = "Main Menu", options = {"Default", "Panorama", "Minecraft's panorama"},
		description = "What's behind the main menu.")
	public static int background = 0;

	@Switch(title = "Custom panorama", category = "Main Menu", description = "Use your own panorama behind the menus.")
	public static boolean customPanorama = false;

	@Switch(title = "Hide the panorama's shade", category = "Main Menu", description = "Leave out the dark layer over the panorama.")
	public static boolean hidePanoramaOverlay = false;

	@Switch(title = "Panorama in every menu", category = "Main Menu", description = "Show the panorama behind every menu, not just the main one.")
	public static boolean panoramaInAllMenus = false;

	/** This page's main menu options -> Poly+'s settings (getX / setX). */
	private static final String[][] MAIN_MENU = {
		{"mainMenu", "MainMenu"}, {"hideQuickplay", "HideMainMenuQuickplay"}, {"swapColumns", "SwapMainMenuSideColumns"},
		{"hideAltManager", "HideMainMenuAltManager"}, {"hideSocial", "HideMainMenuSocial"},
		{"hideCosmetics", "HideMainMenuCosmetics"}, {"hideRealms", "HideMainMenuRealms"},
		{"hideHostWorld", "HideMainMenuHostWorld"}, {"hideModButtons", "HideMainMenuModButtons"},
		{"hideFooter", "HideMainMenuFooter"}, {"fpsLimitMode", "MainMenuFpsLimitMode"}, {"fpsLimit", "MainMenuFpsLimit"},
		{"background", "MainMenuBackground"}, {"customPanorama", "CustomPanorama"},
		{"hidePanoramaOverlay", "HidePanoramaOverlay"}, {"panoramaInAllMenus", "PanoramaInAllMenus"},
	};

	private static JaceMenusOneConfig instance;
	/** OneConfig has loaded the page (changes before that are its own loading). */
	private static boolean ready;
	/** Something changed on the page; written to jace-menus.json on the next tick. */
	private static boolean changed;

	private JaceMenusOneConfig() {
		super("jace-menus-oneconfig.json", null, "Jace Menus", Category.QOL);
		for (String[] option : MAIN_MENU) {
			addCallback(option[0], () -> changed = ready);
		}
		for (String name : new String[] {"showEditButton", "editButtonText", "hideDiscord", "lobbyEverywhere", "lobbyButtons", "customLooks", "sliderLook",
				"lobbyMusic", "editKey", "recordButton", "hotbarLook", "darkInventory", "hotbarX", "hotbarY"}) {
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

	@Button(title = "Edit the title screen", text = "Edit",
		description = "Open the title screen with the menu editor over it. Or press Ctrl+E on any menu.")
	public void editTitleScreen() {
		JaceMenus.editMenu(new net.minecraft.client.gui.screens.TitleScreen());
	}

	@Button(title = "Edit the pause menu", text = "Edit",
		description = "In a world: open the pause menu with the menu editor over it.")
	public void editPauseMenu() {
		if (Mc.inWorld()) {
			JaceMenus.editMenu(new net.minecraft.client.gui.screens.PauseScreen(true));
		}
	}

	@Button(title = "Recordings", text = "Open",
		description = "Jace Record's recordings (needs Jace Record).")
	public void openRecordings() {
		if (RecordBridge.available()) {
			RecordBridge.openRecordings(Mc.screen());
		}
	}

	/** jace-menus.json -> this page. */
	private static void show() {
		MenuConfig config = MenuConfig.get();
		showEditButton = config.showEditButton;
		editButtonText = config.editButtonText == null ? "" : config.editButtonText;
		hideDiscord = config.hideDiscord;
		lobbyEverywhere = config.lobbyEverywhere;
		lobbyButtons = config.lobbyButtons;
		customLooks = config.customLooks;
		sliderLook = config.sliderLook;
		lobbyMusic = config.lobbyMusic;
		editKey = config.editKey;
		recordButton = config.recordButton;
		hotbarLook = config.hotbarLook;
		darkInventory = config.darkInventory;
		hotbarX = config.hotbarX;
		hotbarY = config.hotbarY;
		readMainMenu();
	}

	/** Poly+'s main menu settings -> this page. */
	private static void readMainMenu() {
		for (String[] option : MAIN_MENU) {
			Object value = PolyPlusMenus.value(option[1]);
			if (value == null) {
				continue;
			}
			try {
				java.lang.reflect.Field field = JaceMenusOneConfig.class.getField(option[0]);
				if (field.getType() == float.class) {
					field.setFloat(null, ((Number) value).floatValue());
				} else if (field.getType() == int.class) {
					field.setInt(null, ((Number) value).intValue());
				} else {
					field.set(null, value);
				}
			} catch (ReflectiveOperationException | RuntimeException e) {
				System.err.println("[Jace Menus] couldn't show Poly+'s " + option[1] + ": " + e);
			}
		}
	}

	/** This page -> Poly+'s main menu settings. */
	private static void writeMainMenu() {
		if (!PolyPlusMenus.available()) {
			return;
		}
		for (String[] option : MAIN_MENU) {
			try {
				Object value = JaceMenusOneConfig.class.getField(option[0]).get(null);
				PolyPlusMenus.change(option[1], value instanceof Float number ? (Object) Math.round(number) : value);
			} catch (ReflectiveOperationException | RuntimeException e) {
				System.err.println("[Jace Menus] couldn't change Poly+'s " + option[1] + ": " + e);
			}
		}
		PolyPlusMenus.save();
	}

	/** This page -> jace-menus.json. */
	private static void store() {
		MenuConfig config = MenuConfig.get();
		config.showEditButton = showEditButton;
		config.editButtonText = editButtonText;
		config.hideDiscord = hideDiscord;
		config.lobbyEverywhere = lobbyEverywhere;
		config.lobbyButtons = lobbyButtons;
		config.customLooks = customLooks;
		config.sliderLook = sliderLook;
		config.lobbyMusic = lobbyMusic;
		config.editKey = editKey;
		config.recordButton = recordButton;
		config.hotbarLook = hotbarLook;
		config.darkInventory = darkInventory;
		config.hotbarX = Math.round(hotbarX);
		config.hotbarY = Math.round(hotbarY);
		writeMainMenu();
		MenuConfig.save();
	}
}
