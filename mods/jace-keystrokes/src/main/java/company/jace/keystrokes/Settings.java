package company.jace.keystrokes;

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
 * Jace Keystrokes' settings, kept in config/jace-keystrokes.json. The OneConfig page (Right
 * Shift) shows the same values under the same names. Colors are ARGB (0xAARRGGBB).
 */
public final class Settings {
	private Settings() {}

	public static boolean enabled = true;
	/** Where the top left corner is, in % of the screen. */
	public static float x = 1f;
	public static float y = 1f;
	public static float scale = 1f;
	public static boolean showMouse = true;
	public static boolean showSpace = true;
	public static boolean showCps = true;
	/** The key's own name (as set in Controls) instead of W, A, S and D. */
	public static boolean boundNames = true;
	public static int keyColor = 0x80000000;
	public static int pressedColor = 0xC0FFFFFF;
	public static int textColor = 0xFFFFFFFF;
	public static int pressedTextColor = 0xFF000000;
	public static boolean textShadow = false;
	/** How fast a key lights up and fades, in fades per second. */
	public static float fadeSpeed = 12f;

	/** Called after each save (the OneConfig page shows the new values). */
	static Runnable onSave = () -> {};

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("jace-keystrokes.json");

	static void load() {
		if (!Files.exists(FILE)) return;
		try (Reader in = Files.newBufferedReader(FILE)) {
			JsonObject json = GSON.fromJson(in, JsonObject.class);
			if (json == null) return;
			for (Field f : fields()) {
				if (json.has(f.getName())) f.set(null, GSON.fromJson(json.get(f.getName()), f.getType()));
			}
		} catch (Exception e) {
			System.err.println("[Jace Keystrokes] couldn't read " + FILE + ": " + e);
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
			System.err.println("[Jace Keystrokes] couldn't save " + FILE + ": " + e);
		}
		onSave.run();
	}

	static Field[] fields() {
		return java.util.Arrays.stream(Settings.class.getDeclaredFields())
			.filter(f -> Modifier.isPublic(f.getModifiers()) && Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()))
			.toArray(Field[]::new);
	}
}
