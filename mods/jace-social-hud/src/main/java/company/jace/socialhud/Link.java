package company.jace.socialhud;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Asks the Jace OneClient that started this game for Jace Social's friends and chats (GET
 * /social) and the call (GET /call). The launcher passes -Djacelauncher.link=PORT:TOKEN, answers
 * on 127.0.0.1 only and only to requests with that token (packages/oneclient_polyplus/src/link.rs;
 * the Jace Social mod uses the same link). Jace Social's sign-in never comes into the game.
 */
final class Link {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
	private static final String LINK = System.getProperty("jacelauncher.link", "");

	private Link() {}

	static boolean available() {
		return LINK.contains(":");
	}

	static JsonObject get(String path) throws Exception {
		String[] parts = LINK.split(":", 2);
		HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + parts[0] + path))
			.timeout(Duration.ofSeconds(10))
			.header("X-Jace-Token", parts[1])
			.GET()
			.build();
		HttpResponse<String> response = HTTP.send(request, HttpResponse.BodyHandlers.ofString());
		JsonObject json = new JsonObject();
		if (!response.body().isBlank()) {
			JsonElement parsed = JsonParser.parseString(response.body());
			if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
		}
		if (response.statusCode() >= 400) {
			throw new Exception(json.has("error") ? str(json, "error") : "Jace Social didn't answer");
		}
		return json;
	}

	static String str(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value == null || value.isJsonNull() || !value.isJsonPrimitive() ? "" : value.getAsString();
	}

	static boolean bool(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonPrimitive() && value.getAsBoolean();
	}

	static JsonObject obj(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value != null && value.isJsonObject() ? value.getAsJsonObject() : null;
	}
}
