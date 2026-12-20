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
 * Jace Social HUD's settings, kept in config/jace-social-hud.json. The OneConfig page (Right
 * Shift) shows the same values under the same names; the HUD editor changes the places.
 */
public final class Settings {
	private Settings() {}

	/** All the panels at once (the Show or hide key flips it). */
	public static boolean enabled = true;
	/** Friends online: the Jace Social friends who are playing or online now. */
	public static boolean friendsOn = true;
	/** Party: the people in your Poly+ party. */
	public static boolean partyOn = true;
	/** Call: who you're calling or talking to, and for how long. */
	public static boolean callOn = true;

	// Where each one is, in GUI pixels from the top left (-1: its usual place), and its size.
	// OneConfig's HUD editor changes these when it's installed.
	public static float friendsX = -1f, friendsY = -1f, friendsScale = 1f;
	public static float partyX = -1f, partyY = -1f, partyScale = 1f;
	public static float callX = -1f, callY = -1f, callScale = 1f;

	/** The most names a list shows before "and N more". */
	public static float maxShown = 6f;
	/** Rounded panels (off: square corners). */
	public static boolean rounded = true;
	/** How see-through the panels are: 0 solid, 100 invisible. */
	public static float seeThrough = 10f;

	/** A pop-up when a message comes in. */
	public static boolean popups = true;
	/** Pop-ups for group chats too, not only direct messages. */
	public static boolean groupPopups = true;
	/** A soft ping with each pop-up. */
	public static boolean sound = true;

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
