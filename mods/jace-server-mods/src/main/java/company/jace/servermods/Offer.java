package company.jace.servermods;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

/** What a server offers: its mods for this Minecraft version, and maybe a resource pack. */
record Offer(String serverName, List<ModOffer> mods, PackNote pack) {
	/** Jars bigger than this are refused, whatever the server says. */
	static final long MAX_SIZE = 64L * 1024 * 1024;

	/**
	 * One mod. id is the server's name for it; modId the Fabric mod id inside the jar, if known.
	 * url is null when the server sends the jar itself.
	 */
	record ModOffer(String id, String name, String description, String version, String modId, String file,
			long size, String sha256, String url) {
		boolean fromServer() {
			return url == null;
		}
	}

	/** The server will send a resource pack too; its words about it. */
	record PackNote(String description, boolean required) {}

	static Offer parse(JsonObject json) {
		String server = string(json, "server", "This server");
		List<ModOffer> mods = new ArrayList<>();
		if (json.get("mods") instanceof JsonArray array) {
			for (JsonElement element : array) {
				if (!(element instanceof JsonObject m)) continue;
				String id = string(m, "id", "");
				String sha = string(m, "sha256", "").toLowerCase(Locale.ROOT);
				// A mod without a proper hash can't be checked, so it's never offered
				if (id.isEmpty() || !sha.matches("[0-9a-f]{64}")) {
					JaceServerMods.LOG.warn("Skipping server mod '{}': it has no sha256", id);
					continue;
				}
				String url = string(m, "url", "");
				if (!url.isEmpty() && !url.startsWith("https://")) {
					JaceServerMods.LOG.warn("Skipping server mod '{}': its download isn't https", id);
					continue;
				}
				long size = m.has("size") ? m.get("size").getAsLong() : -1;
				mods.add(new ModOffer(id, clip(string(m, "name", id), 60), clip(string(m, "description", ""), 600),
						clip(string(m, "version", ""), 40), string(m, "modId", ""), safeFile(string(m, "file", id + ".jar")),
						size, sha, url.isEmpty() ? null : url));
			}
		}
		PackNote pack = null;
		if (json.get("pack") instanceof JsonObject p) {
			pack = new PackNote(clip(string(p, "description", ""), 300), p.has("required") && p.get("required").getAsBoolean());
		}
		return new Offer(clip(server, 60), List.copyOf(mods), pack);
	}

	private static String string(JsonObject json, String key, String otherwise) {
		JsonElement value = json.get(key);
		return value == null || value.isJsonNull() ? otherwise : value.getAsString().strip();
	}

	private static String clip(String text, int max) {
		// no formatting codes from the server: what you read is what it says
		text = text.replaceAll("§.", "");
		return text.length() > max ? text.substring(0, max - 1) + "…" : text;
	}

	/** A plain file name ending in .jar: no folders, nothing odd. */
	static String safeFile(String name) {
		String base = name.replace('\\', '/');
		base = base.substring(base.lastIndexOf('/') + 1).replaceAll("[^A-Za-z0-9._+-]", "_");
		if (base.startsWith(".")) base = "_" + base;
		if (!base.toLowerCase(Locale.ROOT).endsWith(".jar")) base += ".jar";
		return base.length() > 100 ? base.substring(base.length() - 100) : base;
	}
}
