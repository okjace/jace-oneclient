package company.jace.discovery;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.User;

/**
 * Server Discovery on Jace Social (/api/v1/discovery). Signing in works the way joining a server
 * does: Jace Social hands out a one-time id, the game tells Mojang it joined it, and Jace Social
 * asks Mojang. The token that comes back is kept in config/jace-discovery.json (30 days).
 * Every call runs off the game's thread; answers come back on it.
 */
final class Api {
	/** A server in Server Discovery. reports is only known to Jace. */
	record Entry(String id, String name, String address, String description, boolean popular, String by, int reports) {}

	/** Who's signed in. reported: the servers they reported already. */
	record You(String uuid, String name, boolean moderator, String listed, Set<String> reported) {}

	/**
	 * Server Discovery as Jace Social sent it (or the built-in popular servers when it couldn't be
	 * reached). removed: for Jace, the servers taken out, so he can put them back.
	 */
	record Listing(List<Entry> servers, Map<String, String> reasons, You you, int openReports, String offline, List<Entry> removed) {}

	/** A reported server and what players said, for Jace. */
	record Reported(Entry server, boolean listed, List<Report> reports) {}

	record Report(String name, String reason, String details, String at) {}

	/** Something went wrong, in words for the player. */
	static final class Problem extends Exception {
		final int status;

		Problem(int status, String message) {
			super(message);
			this.status = status;
		}
	}

	private static final String DEFAULT_BASE = "https://jace-social.vercel.app";
	private static final HttpClient HTTP = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(8)).build();
	private static final ExecutorService WORK = Executors.newFixedThreadPool(2, task -> {
		Thread thread = new Thread(task, "Jace Server Discovery");
		thread.setDaemon(true);
		return thread;
	});

	/** The servers Jace picked, for when Jace Social can't be reached (the same as on Jace Social). */
	static final List<Entry> POPULAR = List.of(
		popular("jace", "Jace's Server", "mcplay.jace.company", "Jace's own server."),
		popular("hypixel", "Hypixel", "mc.hypixel.net", "The biggest minigame server: SkyBlock, Bed Wars, SkyWars, Duels and more."),
		popular("mccisland", "MCC Island", "play.mccisland.net", "Minigames from the makers of MC Championship."),
		popular("wynncraft", "Wynncraft", "play.wynncraft.com", "A big MMORPG with quests, dungeons and classes."),
		popular("cubecraft", "CubeCraft", "play.cubecraft.net", "Minigames like Eggwars, SkyWars and Lucky Islands."),
		popular("donutsmp", "DonutSMP", "donutsmp.net", "A big survival server with an economy and PvP."),
		popular("complex", "Complex Gaming", "org.mc-complex.com", "Pixelmon, Skyblock, Factions, Prison and more."),
		popular("manacube", "ManaCube", "play.manacube.com", "Skyblock, Parkour, Prison and more."),
		popular("opblocks", "OPBlocks", "fun.opblocks.com", "Skyblock, Prison and Survival with lots of extras."),
		popular("pika", "Pika Network", "play.pika-network.net", "Bed Wars, SkyWars, Factions, Skyblock and more."),
		popular("blocksmc", "BlocksMC", "blocksmc.com", "Bed Wars, SkyWars and other minigames."),
		popular("minemen", "Minemen Club", "minemen.club", "Competitive PvP: practice, ranked duels and events."),
		popular("hoplite", "Hoplite", "hoplite.gg", "Battle royale in Minecraft.")
	);

	/** Why a server can be reported, in the order they're shown (Jace Social sends the same). */
	static final Map<String, String> REASONS = new LinkedHashMap<>();

	static {
		REASONS.put("broken", "Doesn't work");
		REASONS.put("misleading", "Wrong or misleading");
		REASONS.put("inappropriate", "Not appropriate");
		REASONS.put("scam", "Scam, griefing or cheating");
		REASONS.put("other", "Something else");
	}

	private Api() {}

	private static Entry popular(String id, String name, String address, String description) {
		return new Entry(id, name, address, description, true, "Jace", 0);
	}

	private static String base() {
		String url = System.getenv("JACE_SOCIAL_URL");
		if (url == null || url.isBlank()) url = System.getProperty("jace.social.url", DEFAULT_BASE);
		return url.strip().replaceAll("/+$", "");
	}

	// ---- running a call off the game's thread ----

	interface Call<T> {
		T run() throws Problem;
	}

	/** Runs call in the background; done or failed is then run on the game's thread. */
	static <T> void later(Call<T> call, Consumer<T> done, Consumer<String> failed) {
		WORK.execute(() -> {
			try {
				T result = call.run();
				Mc.later(() -> done.accept(result));
			} catch (Problem p) {
				Mc.later(() -> failed.accept(p.getMessage()));
			} catch (RuntimeException e) {
				JaceDiscovery.LOG.warn("Server Discovery call failed", e);
				Mc.later(() -> failed.accept("Something went wrong. Try again."));
			}
		});
	}

	// ---- the calls ----

	/** The list, as whoever is signed in (signing in first when there's no token yet). */
	static Listing list() {
		String token = null;
		try {
			token = token();
		} catch (Problem p) {
			// offline accounts and the like can still look
		}
		try {
			JsonObject body;
			try {
				body = call("GET", "/api/v1/discovery", null, token);
			} catch (Problem p) {
				if (p.status != 401 || token == null) throw p;
				forget();
				body = call("GET", "/api/v1/discovery", null, null);
			}
			return listing(body);
		} catch (Problem p) {
			return new Listing(POPULAR, REASONS, null, 0, p.getMessage(), List.of());
		}
	}

	/**
	 * Adds the player's own server; Jace Social pings it first. Answers the server. popular: only
	 * Jace's choice counts (null: the default, Featured for Jace).
	 */
	static Entry add(String name, String address, String description, Boolean popular) throws Problem {
		JsonObject body = new JsonObject();
		body.addProperty("name", name);
		body.addProperty("address", address);
		body.addProperty("description", description);
		if (popular != null) body.addProperty("popular", popular);
		JsonObject answer = signedIn("POST", "/api/v1/discovery", body);
		return entry(answer.getAsJsonObject("server"));
	}

	/** Jace changes a server; any part left null stays as it is. A new address has to answer. */
	static Entry edit(String id, String name, String address, String description, Boolean popular) throws Problem {
		JsonObject body = new JsonObject();
		if (name != null) body.addProperty("name", name);
		if (address != null) body.addProperty("address", address);
		if (description != null) body.addProperty("description", description);
		if (popular != null) body.addProperty("popular", popular);
		JsonObject answer = signedIn("PATCH", "/api/v1/discovery/" + id, body);
		return entry(answer.getAsJsonObject("server"));
	}

	static void remove(String id) throws Problem {
		signedIn("DELETE", "/api/v1/discovery/" + id, null);
	}

	static void report(String id, String reason, String details) throws Problem {
		JsonObject body = new JsonObject();
		body.addProperty("reason", reason);
		body.addProperty("details", details);
		signedIn("POST", "/api/v1/discovery/" + id + "/report", body);
	}

	/** Jace's reports page. */
	static List<Reported> reports() throws Problem {
		JsonObject answer = signedIn("GET", "/api/v1/discovery/reports", null);
		List<Reported> out = new ArrayList<>();
		for (JsonElement element : array(answer, "servers")) {
			JsonObject row = element.getAsJsonObject();
			List<Report> said = new ArrayList<>();
			for (JsonElement r : array(row, "reports")) {
				JsonObject o = r.getAsJsonObject();
				said.add(new Report(text(o, "name"), text(o, "reason_text"), text(o, "details"), text(o, "at")));
			}
			out.add(new Reported(entry(row.getAsJsonObject("server")), bool(row, "listed"), said));
		}
		return out;
	}

	/** Jace keeps a reported server ("keep") or takes it out ("remove"). */
	static void decide(String id, String choice) throws Problem {
		JsonObject body = new JsonObject();
		body.addProperty("choice", choice);
		signedIn("POST", "/api/v1/discovery/" + id + "/decision", body);
	}

	/** A call that needs the player signed in; a refused token is dropped and signing in is tried once more. */
	private static JsonObject signedIn(String method, String path, JsonObject body) throws Problem {
		try {
			return call(method, path, body, token());
		} catch (Problem p) {
			if (p.status != 401) throw p;
			forget();
			return call(method, path, body, token());
		}
	}

	// ---- signing in ----

	private static String savedToken;
	private static String savedFor;

	private static Path file() {
		return FabricLoader.getInstance().getConfigDir().resolve("jace-discovery.json");
	}

	/** The token for the player in the game now, signing in when there's none. */
	private static synchronized String token() throws Problem {
		// the in-game test signs in with a made-up token instead
		String given = System.getProperty("jace.discovery.token");
		if (given != null && !given.isBlank()) return given;
		User user = Minecraft.getInstance().getUser();
		String uuid = user.getProfileId().toString().replace("-", "");
		if (savedToken == null || !uuid.equals(savedFor)) readSaved(uuid);
		if (savedToken != null) return savedToken;

		String access = user.getAccessToken();
		if (access == null || access.isBlank() || access.equals("0") || access.equals("FabricMC")) {
			throw new Problem(0, "Sign in with your Microsoft account in Jace OneClient to add or report servers.");
		}
		String serverId = text(call("POST", "/api/v1/auth/start", new JsonObject(), null), "server_id");
		JsonObject join = new JsonObject();
		join.addProperty("accessToken", access);
		join.addProperty("selectedProfile", uuid);
		join.addProperty("serverId", serverId);
		try {
			HttpResponse<String> answer = HTTP.send(HttpRequest.newBuilder(URI.create("https://sessionserver.mojang.com/session/minecraft/join"))
				.timeout(Duration.ofSeconds(10))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString(join.toString()))
				.build(), HttpResponse.BodyHandlers.ofString());
			if (answer.statusCode() / 100 != 2) {
				throw new Problem(0, "Minecraft didn't let Server Discovery check your account. Start the game from Jace OneClient again.");
			}
		} catch (IOException e) {
			throw new Problem(0, "Couldn't reach Minecraft's sign-in. Check your internet and try again.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Problem(0, "Signing in was stopped.");
		}
		JsonObject body = new JsonObject();
		body.addProperty("name", user.getName());
		body.addProperty("server_id", serverId);
		JsonObject answer = call("POST", "/api/v1/discovery/sign-in", body, null);
		savedToken = text(answer, "token");
		savedFor = uuid;
		JsonObject saved = new JsonObject();
		saved.addProperty("uuid", uuid);
		saved.addProperty("token", savedToken);
		saved.addProperty("expires_at", text(answer, "expires_at"));
		try {
			Files.writeString(file(), saved.toString(), StandardCharsets.UTF_8);
		} catch (IOException e) {
			JaceDiscovery.LOG.warn("couldn't save the Server Discovery sign-in: {}", e.toString());
		}
		return savedToken;
	}

	/** The saved token, when it's this player's and has more than a day left. */
	private static void readSaved(String uuid) {
		savedToken = null;
		savedFor = uuid;
		try {
			JsonObject saved = JsonParser.parseString(Files.readString(file(), StandardCharsets.UTF_8)).getAsJsonObject();
			if (!uuid.equals(text(saved, "uuid"))) return;
			Instant expires = Instant.parse(text(saved, "expires_at"));
			if (expires.isAfter(Instant.now().plus(Duration.ofDays(1)))) savedToken = text(saved, "token");
		} catch (IOException | RuntimeException e) {
			// nothing saved yet
		}
	}

	private static synchronized void forget() {
		savedToken = null;
		try {
			Files.deleteIfExists(file());
		} catch (IOException e) {
			// it's only a cache
		}
	}

	// ---- HTTP ----

	private static JsonObject call(String method, String path, JsonObject body, String token) throws Problem {
		HttpRequest.Builder request = HttpRequest.newBuilder(URI.create(base() + path))
			.timeout(Duration.ofSeconds(20))
			.header("Accept", "application/json")
			.header("User-Agent", "JaceServerDiscovery/1.0");
		if (token != null) request.header("Authorization", "Bearer " + token);
		if (body != null) {
			request.header("Content-Type", "application/json");
			request.method(method, HttpRequest.BodyPublishers.ofString(body.toString()));
		} else {
			request.method(method, HttpRequest.BodyPublishers.noBody());
		}
		HttpResponse<String> answer;
		try {
			answer = HTTP.send(request.build(), HttpResponse.BodyHandlers.ofString());
		} catch (IOException e) {
			throw new Problem(0, "Couldn't reach Jace Social. Check your internet and try again.");
		} catch (InterruptedException e) {
			Thread.currentThread().interrupt();
			throw new Problem(0, "Stopped.");
		}
		JsonObject json = null;
		try {
			JsonElement parsed = JsonParser.parseString(answer.body());
			if (parsed.isJsonObject()) json = parsed.getAsJsonObject();
		} catch (RuntimeException e) {
			// not JSON (a page that isn't there yet, say)
		}
		int status = answer.statusCode();
		if (status / 100 == 2 && json != null) return json;
		if (json != null && json.has("error")) throw new Problem(status, text(json, "error"));
		if (status == 404) throw new Problem(status, "Server Discovery isn't switched on at Jace Social yet.");
		throw new Problem(status, "Jace Social didn't answer properly (" + status + "). Try again later.");
	}

	// ---- reading answers ----

	private static Listing listing(JsonObject body) {
		List<Entry> servers = new ArrayList<>();
		for (JsonElement element : array(body, "servers")) servers.add(entry(element.getAsJsonObject()));
		Map<String, String> reasons = new LinkedHashMap<>();
		if (body.has("reasons") && body.get("reasons").isJsonObject()) {
			for (Map.Entry<String, JsonElement> reason : body.getAsJsonObject("reasons").entrySet()) {
				reasons.put(reason.getKey(), reason.getValue().getAsString());
			}
		}
		if (reasons.isEmpty()) reasons.putAll(REASONS);
		You you = null;
		if (body.has("you") && body.get("you").isJsonObject()) {
			JsonObject o = body.getAsJsonObject("you");
			Set<String> reported = new HashSet<>();
			for (JsonElement id : array(o, "reported")) reported.add(id.getAsString());
			String listed = o.has("listed") && !o.get("listed").isJsonNull() ? o.get("listed").getAsString() : null;
			you = new You(text(o, "uuid"), text(o, "name"), bool(o, "moderator"), listed, reported);
		}
		int open = body.has("open_reports") ? body.get("open_reports").getAsInt() : 0;
		List<Entry> removed = new ArrayList<>();
		for (JsonElement element : array(body, "removed")) removed.add(entry(element.getAsJsonObject()));
		return new Listing(servers, reasons, you, open, null, removed);
	}

	private static Entry entry(JsonObject o) {
		String by = o.has("by") && !o.get("by").isJsonNull() ? o.get("by").getAsString() : null;
		int reports = o.has("reports") ? o.get("reports").getAsInt() : 0;
		return new Entry(text(o, "id"), text(o, "name"), text(o, "address"), text(o, "description"),
			bool(o, "popular"), by, reports);
	}

	private static String text(JsonObject o, String key) {
		JsonElement value = o == null ? null : o.get(key);
		return value == null || value.isJsonNull() ? "" : value.getAsString();
	}

	private static boolean bool(JsonObject o, String key) {
		JsonElement value = o.get(key);
		return value != null && !value.isJsonNull() && value.getAsBoolean();
	}

	private static JsonArray array(JsonObject o, String key) {
		JsonElement value = o == null ? null : o.get(key);
		return value != null && value.isJsonArray() ? value.getAsJsonArray() : new JsonArray();
	}
}
