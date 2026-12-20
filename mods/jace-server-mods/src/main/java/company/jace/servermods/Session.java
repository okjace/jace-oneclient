package company.jace.servermods;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.URL;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import com.google.gson.JsonObject;

import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.network.chat.Component;

/**
 * What's going on with the server we're on: what it offers, what the player chose, what's
 * downloading. Everything here runs on the game thread (downloads hand back to it with execute).
 * Reset when the player leaves the server.
 */
final class Session {
	private Session() {}

	enum State {
		/** Not chosen yet. */
		ASK,
		DOWNLOADING,
		INSTALLING,
		/** Running in the game now. */
		INSTALLED,
		/** Already in the game before the server asked. */
		ALREADY,
		/** In, once the game restarts. */
		RESTART,
		/** In; leave and rejoin the server. */
		REJOIN,
		/** The player said no (now or before). */
		SKIPPED,
		/** Hotwire showed its own first-time question; accept it, then Install again. */
		HOTWIRE_PROMPT,
		FAILED
	}

	/** One mod's state, and a line about it (a failure's reason, a download's progress). */
	static final class ModState {
		final Offer.ModOffer mod;
		State state;
		String note = "";
		long received;
		long total;

		ModState(Offer.ModOffer mod, State state) {
			this.mod = mod;
			this.state = state;
			this.total = mod.size();
		}
	}

	/** A resource pack the server sent, waiting for the player's answer. */
	record PackAsk(UUID id, URL url, String hash, boolean required, Component prompt, PackAnswer answer) {}

	/** What answering a pack does (see mixin.PackPushMixin): Minecraft's own steps, minus remembering. */
	interface PackAnswer {
		void accept(List<PackAsk> packs);

		void decline(List<PackAsk> packs, boolean disconnect);
	}

	private static final HttpClient HTTP = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(15))
			.build();

	private static boolean helloSent;
	private static Offer offer;
	private static final Map<String, ModState> mods = new LinkedHashMap<>();
	private static final List<PackAsk> packs = new ArrayList<>();
	/** Mods that need the game restarted, for the restart question. */
	private static final List<String> restartFor = new ArrayList<>();
	private static boolean restartAsked;
	/** Jars on their way from the server, by mod id. */
	private static final Map<String, Incoming> incoming = new LinkedHashMap<>();
	/** Bumped on every reset, so a download from an earlier server can tell it's stale. */
	private static int generation;
	private static boolean screenDismissed;

	// ---- the connection ----

	/** The server listens on jace:mods: tell it our version, once per connection. */
	static void hello() {
		if (helloSent || !Net.canSend()) return;
		helloSent = true;
		JsonObject hello = new JsonObject();
		hello.addProperty("type", "hello");
		hello.addProperty("protocol", Net.PROTOCOL);
		hello.addProperty("minecraft", minecraftVersion());
		hello.addProperty("mod", FabricLoader.getInstance().getModContainer(JaceServerMods.ID)
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("?"));
		hello.addProperty("hotwire", Install.hasHotwire());
		Net.send(hello);
	}

	static void reset() {
		generation++;
		helloSent = false;
		offer = null;
		mods.clear();
		packs.clear();
		incoming.values().forEach(Incoming::discard);
		incoming.clear();
		screenDismissed = false;
		// a restart still needed after leaving stays asked about: restartFor is kept
	}

	static String minecraftVersion() {
		return FabricLoader.getInstance().getModContainer("minecraft")
				.map(c -> c.getMetadata().getVersion().getFriendlyString()).orElse("");
	}

	/** The server we're on, as the player's choices are kept: its address. */
	static String serverKey() {
		ServerData server = Minecraft.getInstance().getCurrentServer();
		if (server == null) return "this world";
		return server.ip == null || server.ip.isBlank() ? server.name : server.ip.strip().toLowerCase(java.util.Locale.ROOT);
	}

	static String serverName() {
		if (offer != null && !offer.serverName().isBlank()) return offer.serverName();
		ServerData server = Minecraft.getInstance().getCurrentServer();
		return server == null || server.name == null || server.name.isBlank() ? "This server" : server.name;
	}

	static Offer offer() {
		return offer;
	}

	static List<ModState> mods() {
		return List.copyOf(mods.values());
	}

	static List<PackAsk> packs() {
		return List.copyOf(packs);
	}

	// ---- messages from the server ----

	static void receive(byte[] data) {
		JsonObject json = Net.json(data);
		if (json != null) {
			String type = json.has("type") ? json.get("type").getAsString() : "";
			switch (type) {
				case "offer" -> offered(Offer.parse(json));
				case "error" -> {
					String id = json.has("id") ? json.get("id").getAsString() : "";
					ModState m = mods.get(id);
					if (m != null && m.state == State.DOWNLOADING) {
						fail(m, json.has("message") ? json.get("message").getAsString() : "The server couldn't send it.");
						Incoming in = incoming.remove(id);
						if (in != null) in.discard();
					}
				}
				default -> {}
			}
			return;
		}
		Net.Chunk chunk = Net.chunk(data);
		if (chunk != null) piece(chunk);
	}

	private static void offered(Offer next) {
		offer = next;
		mods.clear();
		String server = serverKey();
		int skipped = 0;
		for (Offer.ModOffer mod : next.mods()) {
			State state = State.ASK;
			if (alreadyInGame(mod)) {
				state = State.ALREADY;
			} else {
				String choice = Choices.get(server, mod);
				if (Choices.SKIP.equals(choice)) {
					state = State.SKIPPED;
					skipped++;
				}
				// "install" but not in the game any more (taken out, or a restart still to come): ask again
			}
			mods.put(mod.id(), new ModState(mod, state));
		}
		if (mods.values().stream().anyMatch(m -> m.state == State.ASK)) {
			open();
		} else if (skipped > 0) {
			Mc.chat(JaceServerMods.say(serverName() + " offers " + skipped + " mod" + (skipped == 1 ? "" : "s")
					+ " you said no to before. Type /servermods to see " + (skipped == 1 ? "it" : "them") + "."));
		}
	}

	/** The jar the server describes is already in the game, or in the mods folder for the next start. */
	private static boolean alreadyInGame(Offer.ModOffer mod) {
		if (!mod.modId().isEmpty() && FabricLoader.getInstance().isModLoaded(mod.modId())) return true;
		Path file = Install.modsFolder().resolve(mod.file());
		try {
			return Files.isRegularFile(file) && Install.sha256(file).equals(mod.sha256());
		} catch (IOException e) {
			return false;
		}
	}

	// ---- resource packs (from mixin.PackPushMixin) ----

	/**
	 * The server sent a resource pack that Minecraft would have asked about. True when it's ours
	 * to ask about now (Minecraft shouldn't), false to let Minecraft carry on as usual.
	 */
	static boolean packPushed(PackAsk ask) {
		String choice = Choices.getPack(serverKey(), packKey(ask));
		if (Choices.INSTALL.equals(choice)) {
			ask.answer().accept(List.of(ask));
			Mc.toast("Using " + serverName() + "'s resource pack", "You said yes to it before.");
			return true;
		}
		if (Choices.SKIP.equals(choice) && !ask.required()) {
			ask.answer().decline(List.of(ask), false);
			Mc.toast("Not using " + serverName() + "'s resource pack", "You said no to it before.");
			return true;
		}
		packs.add(ask);
		open();
		return true;
	}

	static String packKey(PackAsk ask) {
		return ask.hash() != null && !ask.hash().isBlank() ? ask.hash().toLowerCase(java.util.Locale.ROOT) : ask.url().toString();
	}

	/** The player's answer about every pack waiting. Saying no to a required pack leaves the server. */
	static void answerPacks(boolean yes) {
		if (packs.isEmpty()) return;
		List<PackAsk> answered = List.copyOf(packs);
		packs.clear();
		String server = serverKey();
		for (PackAsk ask : answered) Choices.setPack(server, packKey(ask), yes ? Choices.INSTALL : Choices.SKIP);
		boolean required = answered.stream().anyMatch(PackAsk::required);
		PackAnswer answer = answered.get(0).answer();
		if (yes) answer.accept(answered);
		else answer.decline(answered, required);
	}

	// ---- installing ----

	static void choose(ModState m, boolean install) {
		String server = serverKey();
		if (!install) {
			m.state = State.SKIPPED;
			m.note = "";
			Choices.set(server, m.mod, Choices.SKIP, null);
			status(m.mod.id(), "declined");
			return;
		}
		if (m.state == State.DOWNLOADING || m.state == State.INSTALLING) return;
		m.state = State.DOWNLOADING;
		m.note = "";
		m.received = 0;
		Path cached = cachedJar(m.mod);
		if (cached != null) {
			install(m, cached);
		} else if (m.mod.fromServer()) {
			try {
				incoming.put(m.mod.id(), new Incoming(m));
				JsonObject get = new JsonObject();
				get.addProperty("type", "get");
				get.addProperty("id", m.mod.id());
				Net.send(get);
			} catch (IOException e) {
				fail(m, "Couldn't make room for the download: " + e.getMessage());
			}
		} else {
			download(m);
		}
	}

	/** A jar downloaded before (by its checksum), so it isn't fetched again. */
	private static Path cachedJar(Offer.ModOffer mod) {
		try {
			Path jar = Install.downloads().resolve(mod.sha256().substring(0, 16)).resolve(mod.file());
			return Files.isRegularFile(jar) && Install.check(jar, mod) == null ? jar : null;
		} catch (IOException e) {
			return null;
		}
	}

	/** From a link, off the game thread. */
	private static void download(ModState m) {
		int gen = generation;
		Thread thread = new Thread(() -> {
			Path temp = null;
			try {
				temp = Files.createTempFile(Install.downloads(), "download-", ".part");
				HttpRequest request = HttpRequest.newBuilder(URI.create(m.mod.url())).timeout(Duration.ofMinutes(5))
						.header("User-Agent", "JaceServerMods (Minecraft " + minecraftVersion() + ")").build();
				HttpResponse<InputStream> response = HTTP.send(request, HttpResponse.BodyHandlers.ofInputStream());
				if (response.statusCode() != 200) throw new IOException("the link answered " + response.statusCode());
				if (!"https".equals(response.uri().getScheme())) throw new IOException("the link moved somewhere that isn't https");
				long length = response.headers().firstValueAsLong("Content-Length").orElse(-1);
				if (length > Offer.MAX_SIZE) throw new IOException("it's over 64 MB");
				try (InputStream in = response.body(); OutputStream out = Files.newOutputStream(temp)) {
					byte[] buffer = new byte[65536];
					long got = 0;
					for (int n; (n = in.read(buffer)) > 0;) {
						got += n;
						if (got > Offer.MAX_SIZE) throw new IOException("it's over 64 MB");
						out.write(buffer, 0, n);
						long now = got;
						Minecraft.getInstance().execute(() -> {
							m.received = now;
							if (length > 0) m.total = length;
						});
					}
				}
				Path done = temp;
				Minecraft.getInstance().execute(() -> {
					if (gen == generation) downloaded(m, done);
					else discard(done);
				});
			} catch (IOException | InterruptedException | IllegalArgumentException e) {
				discard(temp);
				String why = e.getMessage() == null ? e.toString() : e.getMessage();
				Minecraft.getInstance().execute(() -> {
					if (gen == generation) fail(m, "Couldn't download it: " + why);
				});
			}
		}, "Jace Server Mods: download " + m.mod.id());
		thread.setDaemon(true);
		thread.start();
	}

	/** A jar the server sends itself, a piece at a time, into a temporary file. */
	private static final class Incoming {
		final ModState m;
		final Path temp;
		final RandomAccessFile file;
		long next;
		long lastPiece = System.currentTimeMillis();

		Incoming(ModState m) throws IOException {
			this.m = m;
			this.temp = Files.createTempFile(Install.downloads(), "download-", ".part");
			this.file = new RandomAccessFile(temp.toFile(), "rw");
		}

		void close() {
			try {
				file.close();
			} catch (IOException ignored) {
			}
		}

		void discard() {
			close();
			Session.discard(temp);
		}
	}

	private static void piece(Net.Chunk chunk) {
		Incoming in = incoming.get(chunk.id());
		if (in == null) return;
		ModState m = in.m;
		String problem = null;
		if (chunk.offset() != in.next) problem = "The server sent it out of order.";
		else if (chunk.total() > Offer.MAX_SIZE) problem = "It's over 64 MB, so it wasn't downloaded.";
		else if (m.mod.size() >= 0 && chunk.total() != m.mod.size()) problem = "It isn't the size the server said.";
		if (problem == null) {
			try {
				in.file.write(chunk.bytes());
				in.next += chunk.bytes().length;
				in.lastPiece = System.currentTimeMillis();
				m.received = in.next;
				m.total = chunk.total();
			} catch (IOException e) {
				problem = "Couldn't save the download: " + e.getMessage();
			}
		}
		if (problem != null) {
			incoming.remove(chunk.id());
			in.discard();
			fail(m, problem);
			return;
		}
		if (in.next >= chunk.total()) {
			incoming.remove(chunk.id());
			in.close();
			downloaded(m, in.temp);
		}
	}

	/** Checked against the server's checksum, then kept by it and installed. */
	private static void downloaded(ModState m, Path temp) {
		String problem = Install.check(temp, m.mod);
		if (problem != null) {
			discard(temp);
			fail(m, problem);
			return;
		}
		try {
			Path dir = Install.downloads().resolve(m.mod.sha256().substring(0, 16));
			Files.createDirectories(dir);
			Path jar = dir.resolve(m.mod.file());
			Files.move(temp, jar, StandardCopyOption.REPLACE_EXISTING);
			install(m, jar);
		} catch (IOException e) {
			discard(temp);
			fail(m, "Couldn't keep the download: " + e.getMessage());
		}
	}

	private static void install(ModState m, Path jar) {
		m.state = State.INSTALLING;
		m.note = Install.hasHotwire() ? "Handing it to Hotwire…" : "Putting it in your mods folder…";
		int gen = generation;
		String server = serverKey();
		Install.install(jar, m.mod).whenComplete((outcome, error) -> Minecraft.getInstance().execute(() -> {
			Install.Outcome o = error != null
					? new Install.Outcome(Install.Kind.FAILED, "Couldn't install it: " + error)
					: outcome;
			finished(m, o, server, jar, gen);
		}));
	}

	private static void finished(ModState m, Install.Outcome o, String server, Path jar, int gen) {
		boolean stale = gen != generation;
		switch (o.kind()) {
			case NOW, RESTART, REJOIN -> {
				Choices.set(server, m.mod, Choices.INSTALL, jar);
				if (o.kind() == Install.Kind.RESTART && !restartFor.contains(m.mod.name())) {
					restartFor.add(m.mod.name());
					restartAsked = false;
				}
			}
			default -> {}
		}
		if (stale) {
			if (o.kind() == Install.Kind.RESTART) askRestart();
			return;
		}
		m.note = o.message() == null ? "" : o.message();
		m.state = switch (o.kind()) {
			case NOW -> State.INSTALLED;
			case RESTART -> State.RESTART;
			case REJOIN -> State.REJOIN;
			case HOTWIRE_PROMPT -> State.HOTWIRE_PROMPT;
			case FAILED -> State.FAILED;
		};
		status(m.mod.id(), switch (o.kind()) {
			case NOW -> "installed";
			case RESTART -> "installed_after_restart";
			case REJOIN -> "installed_after_rejoin";
			case HOTWIRE_PROMPT -> "waiting_for_hotwire";
			case FAILED -> "failed";
		});
		if (o.kind() == Install.Kind.FAILED) {
			JaceServerMods.LOG.warn("Couldn't install {}: {}", m.mod.name(), o.message());
		}
		// everything answered and done, and something needs a restart: ask now
		if (!restartFor.isEmpty() && !restartAsked && !busy() && !hasQuestions()) {
			if (Mc.screen() instanceof OfferScreen offerScreen) Mc.setScreen(offerScreen.parent());
			askRestart();
		}
	}

	private static void fail(ModState m, String why) {
		m.state = State.FAILED;
		m.note = why;
		JaceServerMods.LOG.warn("{}: {}", m.mod.name(), why);
		status(m.mod.id(), "failed");
	}

	/** Tells the server how it went, for its log. */
	private static void status(String id, String result) {
		if (!Net.canSend()) return;
		JsonObject status = new JsonObject();
		status.addProperty("type", "status");
		status.addProperty("id", id);
		status.addProperty("result", result);
		Net.send(status);
	}

	private static void discard(Path temp) {
		if (temp == null) return;
		try {
			Files.deleteIfExists(temp);
		} catch (IOException ignored) {
		}
	}

	// ---- screens ----

	static boolean busy() {
		return mods.values().stream().anyMatch(m -> m.state == State.DOWNLOADING || m.state == State.INSTALLING);
	}

	static boolean hasQuestions() {
		return !packs.isEmpty() || mods.values().stream().anyMatch(m -> m.state == State.ASK || m.state == State.HOTWIRE_PROMPT);
	}

	/** Shows the offer screen (on top of whatever is open). */
	static void open() {
		screenDismissed = false;
		if (Mc.screen() instanceof OfferScreen) return;
		Mc.setScreen(new OfferScreen(Mc.screen()));
	}

	/** /servermods: everything this server offers, including what was said no to. False when it offers nothing. */
	static boolean showAll() {
		if (mods.isEmpty() && packs.isEmpty()) return false;
		Minecraft.getInstance().execute(Session::open);
		return true;
	}

	/** The player closed the offer screen. Unanswered mods stay unanswered (asked again next time). */
	static void dismissed() {
		screenDismissed = true;
		long open = mods.values().stream().filter(m -> m.state == State.ASK).count();
		if (open > 0) {
			Mc.chat(JaceServerMods.say("Nothing was installed for the mods you didn't choose. Type /servermods to see them again."));
		}
		askRestart();
	}

	static List<String> restartFor() {
		return List.copyOf(restartFor);
	}

	/** After installs that need a restart: the restart question, once, when nothing else is on screen. */
	static void askRestart() {
		if (restartFor.isEmpty() || restartAsked || busy()) return;
		if (Mc.screen() instanceof OfferScreen || Mc.screen() instanceof RestartScreen) return;
		restartAsked = true;
		Mc.setScreen(new RestartScreen(Mc.screen()));
	}

	/**
	 * Every tick: say hello once the server says it listens on jace:mods (Bukkit tells the game its
	 * channels just after joining); drop stalled downloads; bring back a question another screen
	 * pushed away.
	 */
	static void tick() {
		if (!helloSent && Minecraft.getInstance().getConnection() != null) hello();
		long now = System.currentTimeMillis();
		for (var it = incoming.values().iterator(); it.hasNext();) {
			Incoming in = it.next();
			if (now - in.lastPiece > 30_000) {
				it.remove();
				in.discard();
				fail(in.m, "The server stopped sending it.");
			}
		}
		Minecraft mc = Minecraft.getInstance();
		if (mc.player == null) return;
		if (Mc.screen() == null) {
			// a pack must be answered (the server waits for it); a mod question comes back once
			if (!packs.isEmpty() || (!screenDismissed && hasQuestions())) open();
			else askRestart();
		}
	}
}
