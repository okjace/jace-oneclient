package company.jace.socialhud;

import java.io.IOException;
import java.io.Reader;
import java.io.Writer;
import java.lang.reflect.Field;
import java.lang.reflect.Modifier;
import java.nio.file.Files;
import java.nio.file.Path;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Jace Social HUD' settings, kept in config/jace-social-hud.json. The OneConfig page (Right
 * Shift) shows the same values under the same names. Colors are ARGB.
 */
public final class Settings {
	private Settings() {}

	/** The list of friends who are online. */
	public static boolean showList = true;
	/** Where the list's top left corner is, in % of the screen. */
	public static float x = 1f;
	public static float y = 35f;
	public static float scale = 1f;
	/** The most names the list shows (then "and N more"). */
	public static float maxShown = 8f;
	/** Show the list even when no friend is online. */
	public static boolean showWhenNobody = false;
	public static int background = 0x80000000;
	public static int nameColor = 0xFFFFFFFF;
	public static int headerColor = 0xFF8AB4FF;
	/** A pop-up when a message comes in. */
	public static boolean popups = true;
	/** Pop-ups for group chats too, not only direct messages. */
	public static boolean groupPopups = true;
	/** A soft ping with each pop-up. */
	public static boolean sound = true;
	/** How often to ask Jace OneClient, in seconds. */
	public static float every = 10f;

	/** Called after each save (the OneConfig page shows the new values). */
	static Runnable onSave = () -> {};

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("jace-social-hud.json");

	static void load() {
		if (!Files.exists(FILE)) return;
		try (Reader in = Files.newBufferedReader(FILE)) {
			JsonObject json = GSON.fromJson(in, JsonObject.class);
			if (json == null) return;
			for (Field f : fields()) {
				if (json.has(f.getName())) f.set(null, GSON.fromJson(json.get(f.getName()), f.getType()));
			}
		} catch (Exception e) {
			System.err.println("[Jace Social HUD] couldn't read " + FILE + ": " + e);
		}
	}

	public static void save() {
		JsonObject json = new JsonObject();
		try {
			for (Field f : fields()) json.add(f.getName(), GSON.toJsonTree(f.get(null)));
			Files.createDirectories(FILE.getParent());
			try (Writer out = Files.newBufferedWriter(FILE)) {
				GSON.toJson(json, out);
			}
		} catch (IOException | IllegalAccessException e) {
			System.err.println("[Jace Social HUD] couldn't save " + FILE + ": " + e);
		}
		onSave.run();
	}

	static Field[] fields() {
		return java.util.Arrays.stream(Settings.class.getDeclaredFields())
			.filter(f -> Modifier.isPublic(f.getModifiers()) && Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()))
			.toArray(Field[]::new);
	}
}
