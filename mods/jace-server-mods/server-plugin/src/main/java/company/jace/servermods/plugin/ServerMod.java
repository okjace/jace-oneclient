package company.jace.servermods.plugin;

import java.nio.file.Path;

import com.google.gson.JsonObject;

/**
 * One mod from config.yml, ready to offer: either a jar in plugins/JaceServerMods/mods (file is
 * set, the server sends it) or an https link (url is set, the player's game downloads it).
 */
record ServerMod(String id, String name, String description, String version, Path file, String url,
		String sha256, long size, String modId) {

	ServerMod(String id, String name, String description, String version, Path file, String url, String sha256, long size) {
		this(id, name, description, version, file, url, sha256, size, "");
	}

	boolean fromServer() {
		return file != null;
	}

	/** What the player's game is told about it. */
	JsonObject toJson() {
		JsonObject json = new JsonObject();
		json.addProperty("id", id);
		json.addProperty("name", name);
		json.addProperty("description", description);
		if (!version.isEmpty()) json.addProperty("version", version);
		json.addProperty("file", file != null ? file.getFileName().toString() : fileFromUrl(url, id));
		json.addProperty("size", size);
		json.addProperty("sha256", sha256);
		if (url != null) json.addProperty("url", url);
		// the Fabric mod id inside, when known, so a game that already has it isn't asked again
		if (modId != null && !modId.isEmpty()) json.addProperty("modId", modId);
		return json;
	}

	private static String fileFromUrl(String url, String id) {
		String path = url.replaceFirst("[?#].*$", "");
		String last = path.substring(path.lastIndexOf('/') + 1);
		last = java.net.URLDecoder.decode(last, java.nio.charset.StandardCharsets.UTF_8);
		return last.toLowerCase(java.util.Locale.ROOT).endsWith(".jar") ? last : id + ".jar";
	}
}
