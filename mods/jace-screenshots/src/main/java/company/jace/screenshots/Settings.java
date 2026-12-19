package company.jace.screenshots;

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
 * Jace Screenshots' settings, kept in config/jace-screenshots.json. The OneConfig page (Right
 * Shift) shows the same values.
 */
public final class Settings {
	private Settings() {}

	/** The pop-up after each screenshot. */
	public static boolean popup = true;
	/** How long it stays, in seconds. */
	public static float seconds = 8f;
	/** Copy each new screenshot's picture right away. */
	public static boolean autoCopy = false;

	/** Called after each save (the OneConfig page shows the new values). */
	static Runnable onSave = () -> {};

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final Path FILE = FabricLoader.getInstance().getConfigDir().resolve("jace-screenshots.json");

	static void load() {
		if (!Files.exists(FILE)) return;
		try (Reader in = Files.newBufferedReader(FILE)) {
			JsonObject json = GSON.fromJson(in, JsonObject.class);
			if (json == null) return;
			for (Field f : fields()) {
				if (json.has(f.getName())) f.set(null, GSON.fromJson(json.get(f.getName()), f.getType()));
			}
		} catch (Exception e) {
			System.err.println("[Jace Screenshots] couldn't read " + FILE + ": " + e);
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
			System.err.println("[Jace Screenshots] couldn't save " + FILE + ": " + e);
		}
		onSave.run();
	}

	static Field[] fields() {
		return java.util.Arrays.stream(Settings.class.getDeclaredFields())
			.filter(f -> Modifier.isPublic(f.getModifiers()) && Modifier.isStatic(f.getModifiers()) && !Modifier.isFinal(f.getModifiers()))
			.toArray(Field[]::new);
	}
}
