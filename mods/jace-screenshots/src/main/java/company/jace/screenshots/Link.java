package company.jace.screenshots;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

/**
 * Talks to the Jace OneClient that started this game, for Jace Social's chats. The launcher
 * passes -Djacelauncher.link=PORT:TOKEN, answers on 127.0.0.1 only and only to requests with
 * that token (packages/oneclient_polyplus/src/link.rs; the Jace Social mod uses it too).
 */
final class Link {
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(2)).build();
	private static final String LINK = System.getProperty("jacelauncher.link", "");

	private Link() {}

	static boolean available() {
		return LINK.contains(":");
	}

	/** The launcher answered with an error; status 404 means it doesn't know the route. */
	static final class Failure extends Exception {
		final int status;

		Failure(int status, String message) {
			super(message);
			this.status = status;
		}
	}

	static JsonObject get(String path) throws Failure {
		return send("GET", path, null);
	}

	static JsonObject post(String path, JsonObject body) throws Failure {
		return send("POST", path, body == null ? new JsonObject() : body);
	}

	private static JsonObject send(String method, String path, JsonObject body) throws Failure {
		if (!available()) throw new Failure(0, "Start the game from Jace OneClient to share to Jace Social");
		String[] parts = LINK.split(":", 2);
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + parts[0] + path))
			.timeout(Duration.ofSeconds(60))
			.header("X-Jace-Token", parts[1]);
		if (body != null) {
			request.header("Content-Type", "application/json").method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
		} else {
			request.method(method, HttpRequest.BodyPublishers.noBody());
		}
		HttpResponse<String> response;
		try {
			response = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		} catch (Exception e) {
			throw new Failure(0, "Jace OneClient isn't running");
		}
		JsonObject json = new JsonObject();
		if (!response.body().isBlank()) {
			try {
				JsonElement parsed = JsonParser.parseString(response.body());
				if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
			} catch (RuntimeException e) {
				// not JSON: the status says enough
			}
		}
		if (response.statusCode() >= 400) {
			throw new Failure(response.statusCode(), json.has("error") ? str(json, "error") : "Jace Social didn't answer");
		}
		return json;
	}

	static String str(JsonObject json, String key) {
		JsonElement value = json == null ? null : json.get(key);
		return value == null || value.isJsonNull() ? "" : value.getAsString();
	}
}
