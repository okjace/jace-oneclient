package company.jace.zoom;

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
 * Jace Zoom's settings, kept in config/jace-zoom.json. The OneConfig page (Right Shift)
 * shows the same values under the same names.
 */
public final class Settings {
	private Settings() {}

	/** How far the zoom key zooms in (4 = four times closer). */
	public static float zoom = 4f;
	/** The furthest scrolling can zoom in. */
	public static float maxZoom = 50f;
	/** Scroll while holding the key to zoom further in or out. */
	public static boolean scroll = true;
	/** Each scroll step multiplies the zoom by this. */
	public static float scrollStep = 1.25f;
	/** Each new zoom starts from "zoom" again (scrolling is forgotten when the key is let go). */
	public static boolean resetScroll = true;
	/** Glide in and out instead of jumping. */
	public static boolean smooth = true;
	/** How fast it glides, in steps per second. */
	public static float smoothSpeed = 10f;
	/** Turn slower while zoomed in, by as much as it zooms. */
	public static boolean slowerMouse = true;
	/** Minecraft's cinematic camera while zoomed in. */
	public static boolean cinematic = false;
	/** Press once to zoom, again to stop, instead of holding. */
	public static boolean toggle = false;

	/** Called after each save (the OneConfig page shows the new values). */
	static Runnable onSave = () -> {};

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("jace-zoom.json");

	static void load() {
		if (!Files.exists(FILE)) return;
		try (Reader in = Files.newBufferedReader(FILE)) {
			JsonObject json = GSON.fromJson(in, JsonObject.class);
			if (json == null) return;
			for (Field f : fields()) {
				if (json.has(f.getName())) f.set(null, GSON.fromJson(json.get(f.getName()), f.getType()));
			}
		} catch (Exception e) {
			System.err.println("[Jace Zoom] couldn't read " + FILE + ": " + e);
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
			System.err.println("[Jace Zoom] couldn't save " + FILE + ": " + e);
		}
		onSave.run();
	}

	static Field[] fields() {
		return java.util.Arrays.stream(Settings.class.getDeclaredFields())
			.filter(f -> Modifier.isPublic(f.getModifiers()) && Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()))
			.toArray(Field[]::new);
	}
}
