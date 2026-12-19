package company.jace.menus;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.LinkedHashMap;
import java.util.Map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import net.fabricmc.loader.api.FabricLoader;

/** What's been changed, per menu and per button. Saved as config/jace-menus.json. */
public final class MenuConfig {
	/** One button's changes. */
	public static final class Tweak {
		public boolean hidden;
		public String label;
		public int dx;
		public int dy;

		boolean isEmpty() {
			return !hidden && (label == null || label.isEmpty()) && dx == 0 && dy == 0;
		}
	}

	/** Show the Edit menu button on the title screen and the pause menu (never in the lobby). */
	public boolean showEditButton = true;
	/** What the Edit menu button says (empty: "Edit menu"). */
	public String editButtonText = "";
	/** Leave out the Discord button in the OneClient lobby (Poly+). */
	public boolean hideDiscord = false;
	/** Keep the lobby's scene and music behind every menu opened from the lobby. */
	public boolean lobbyEverywhere = true;
	/** Draw Minecraft's buttons and sliders like OneClient's, in every menu. */
	public boolean lobbyButtons = true;
	/** All of Jace Menus' custom looks at once (buttons, sliders, hotbar, inventory). */
	public boolean customLooks = true;
	/** Draw sliders in OneClient's look. */
	public boolean sliderLook = true;
	/** Play the lobby's music in every menu outside a world (Poly+). */
	public boolean lobbyMusic = true;
	/** Ctrl+E on any menu opens the menu editor for it. */
	public boolean editKey = true;
	/** Show the Record button in the lobby's top row (needs Jace Record). */
	public boolean recordButton = true;
	/** Draw the hotbar in OneClient's look. */
	public boolean hotbarLook = true;
	/** Draw chests, the inventory and other containers dark, in OneClient's navy. */
	public boolean darkInventory = true;
	/** Move the hotbar (with the hearts, food and experience bar), in GUI pixels. */
	public int hotbarX = 0;
	public int hotbarY = 0;
	/** Menu (its class name) -> button (its text key) -> changes. */
	public Map<String, Map<String, Tweak>> screens = new LinkedHashMap<>();

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static MenuConfig current = new MenuConfig();
	/** Told after each save (OneConfig's page, when it's there). */
	public static Runnable onSave;

	public static MenuConfig get() {
		return current;
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve("jace-menus.json");
	}

	public static void load() {
		Path file = path();
		if (!Files.exists(file)) {
			return;
		}
		try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
			MenuConfig loaded = GSON.fromJson(reader, MenuConfig.class);
			if (loaded != null) {
				if (loaded.screens == null) {
					loaded.screens = new LinkedHashMap<>();
				}
				current = loaded;
			}
		} catch (Exception e) {
			System.err.println("[Jace Menus] couldn't read " + file + ": " + e.getMessage());
		}
	}

	public static void save() {
		// drop buttons and menus with nothing changed
		current.screens.values().forEach(buttons -> buttons.values().removeIf(Tweak::isEmpty));
		current.screens.values().removeIf(Map::isEmpty);
		Path file = path();
		try {
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling("jace-menus.json.tmp");
			try (Writer writer = Files.newBufferedWriter(temp, StandardCharsets.UTF_8)) {
				GSON.toJson(current, writer);
			}
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
			if (onSave != null) {
				onSave.run();
			}
		} catch (IOException e) {
			System.err.println("[Jace Menus] couldn't save " + file + ": " + e.getMessage());
		}
	}

	/** The Edit menu button's words. */
	public static String editLabel() {
		String text = current.editButtonText;
		return text == null || text.trim().isEmpty() ? "Edit menu" : text.trim();
	}

	public Tweak find(String screen, String button) {
		Map<String, Tweak> buttons = screens.get(screen);
		return buttons == null ? null : buttons.get(button);
	}

	public Tweak edit(String screen, String button) {
		return screens.computeIfAbsent(screen, key -> new LinkedHashMap<>()).computeIfAbsent(button, key -> new Tweak());
	}
}
