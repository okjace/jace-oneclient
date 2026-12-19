package company.jace.social;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Talks to the Jace OneClient that started this game. It passes -Djacelauncher.link=PORT:TOKEN
 * (the same as Jace Launcher, so the Jace Social mod works with it too), and answers on
 * 127.0.0.1 only, to requests with that token. Jace Social itself is only ever reached
 * through the launcher: its sign-in never comes into the game.
 */
final class Link {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
	private static final String LINK = System.getProperty("jacelauncher.link", "");

	private Link() {}

	static boolean available() {
		return LINK.contains(":");
	}

	static final class LinkException extends Exception {
		LinkException(String message) {
			super(message);
		}
	}

	static JsonObject get(String path) throws LinkException {
		return send("GET", path, null);
	}

	static JsonObject post(String path, JsonObject body) throws LinkException {
		return send("POST", path, body == null ? new JsonObject() : body);
	}

	static String query(String value) {
		return URLEncoder.encode(value, StandardCharsets.UTF_8);
	}

	private static JsonObject send(String method, String path, JsonObject body) throws LinkException {
		if (!available()) {
			throw new LinkException("Start the game from Jace OneClient for Jace Social");
		}
		String[] parts = LINK.split(":", 2);
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + parts[0] + path))
			.timeout(Duration.ofSeconds(15))
			.header("X-Jace-Token", parts[1]);
		if (body != null) {
			request.header("Content-Type", "application/json")
				.method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
		} else {
			request.method(method, HttpRequest.BodyPublishers.noBody());
		}
		HttpResponse<String> response;
		try {
			response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		} catch (Exception e) {
			throw new LinkException("Jace OneClient isn't running: open it again for Jace Social");
		}
		JsonObject json = new JsonObject();
		if (!response.body().isBlank()) {
			JsonElement parsed = JsonParser.parseString(response.body());
			if (parsed.isJsonObject()) {
				json = parsed.getAsJsonObject();
			}
		}
		if (response.statusCode() >= 400) {
			String error = json.has("error") ? json.get("error").getAsString() : "Jace Social didn't answer (" + response.statusCode() + ")";
			throw new LinkException(error);
		}
		return json;
	}

	static String str(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value == null || value.isJsonNull() ? "" : value.getAsString();
	}

	static boolean bool(JsonObject json, String key) {
		JsonElement value = json.get(key);
		return value != null && !value.isJsonNull() && value.getAsBoolean();
	}
}
