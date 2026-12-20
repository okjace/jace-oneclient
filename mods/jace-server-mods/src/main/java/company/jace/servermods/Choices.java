package company.jace.servermods;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;

/**
 * What the player chose, per server, in config/jace-server-mods.json: for each mod (a choice is
 * for one exact jar, its sha256: if the server changes the jar, the player is asked again) and for
 * each resource pack (by its hash).
 */
final class Choices {
	private Choices() {}

	static final String INSTALL = "install";
	static final String SKIP = "skip";

	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static JsonObject root;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("jace-server-mods.json");
	}

	private static JsonObject root() {
		if (root == null) {
			try {
				root = JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject();
			} catch (IOException | RuntimeException e) {
				root = new JsonObject();
			}
			if (!root.has("servers")) root.add("servers", new JsonObject());
		}
		return root;
	}

	private static JsonObject server(String server, boolean make) {
		JsonObject servers = root().getAsJsonObject("servers");
		if (!servers.has(server)) {
			if (!make) return null;
			servers.add(server, new JsonObject());
		}
		return servers.getAsJsonObject(server);
	}

	/** install, skip, or null when not asked yet (or asked about another jar). */
	static String get(String server, Offer.ModOffer mod) {
		JsonObject s = server(server, false);
		if (s == null || !(s.get("mods") instanceof JsonObject all) || !(all.get(mod.id()) instanceof JsonObject c)) return null;
		if (!mod.sha256().equals(c.has("sha256") ? c.get("sha256").getAsString() : "")) return null;
		return c.has("choice") ? c.get("choice").getAsString() : null;
	}

	static void set(String server, Offer.ModOffer mod, String choice, Path installed) {
		JsonObject c = new JsonObject();
		c.addProperty("choice", choice);
		c.addProperty("sha256", mod.sha256());
		c.addProperty("name", mod.name());
		if (installed != null) c.addProperty("file", installed.toString());
		JsonObject s = server(server, true);
		if (!(s.get("mods") instanceof JsonObject)) s.add("mods", new JsonObject());
		s.getAsJsonObject("mods").add(mod.id(), c);
		save();
	}

	/** install or skip for a resource pack (by its hash), or null when not asked yet. */
	static String getPack(String server, String pack) {
		JsonObject s = server(server, false);
		if (s == null || !(s.get("packs") instanceof JsonObject packs) || !packs.has(pack)) return null;
		return packs.get(pack).getAsString();
	}

	static void setPack(String server, String pack, String choice) {
		JsonObject s = server(server, true);
		if (!(s.get("packs") instanceof JsonObject)) s.add("packs", new JsonObject());
		s.getAsJsonObject("packs").addProperty(pack, choice);
		save();
	}

	/** Forgets every choice for a server, so its mods are asked about again. */
	static boolean forget(String server) {
		boolean had = root().getAsJsonObject("servers").remove(server) != null;
		save();
		return had;
	}

	private static void save() {
		try {
			Path file = file();
			Files.createDirectories(file.getParent());
			Path temp = file.resolveSibling(file.getFileName() + ".tmp");
			Files.writeString(temp, GSON.toJson(root()), StandardCharsets.UTF_8);
			Files.move(temp, file, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} catch (IOException e) {
			JaceServerMods.LOG.warn("Couldn't save the server mod choices: {}", e.toString());
		}
	}
}
