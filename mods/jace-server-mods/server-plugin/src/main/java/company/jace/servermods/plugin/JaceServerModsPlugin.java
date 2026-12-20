package company.jace.servermods.plugin;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Deque;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.plugin.messaging.PluginMessageListener;

/**
 * Jace Server Mods, the server side. Talks to the Jace Server Mods mod over the plugin channel
 * jace:mods (the mod's Net.java describes the messages): the game says hello with its Minecraft
 * version, the plugin answers with the mods for that version and a word about the resource pack,
 * and sends a jar when the player chose to install one that's kept on this server. The player's
 * game asks them about everything; this plugin never installs anything itself.
 */
public final class JaceServerModsPlugin extends JavaPlugin implements PluginMessageListener, Listener {
	static final String CHANNEL = "jace:mods";
	static final int PROTOCOL = 1;
	static final byte JSON = 1;
	static final byte CHUNK = 2;
	/** Bytes of jar in one message: well under every server's and client's limit. */
	static final int PIECE = 30_000;
	/** The game refuses bigger jars, so the plugin doesn't offer them. */
	static final long MAX_SIZE = 64L * 1024 * 1024;

	private static final Comparator<String> MOST_EXACT_FIRST =
			Comparator.comparing((String key) -> key.equals("*")).thenComparing(Comparator.comparingInt(String::length).reversed());

	/** Minecraft version (a key in config.yml) to its mods. */
	private volatile Map<String, List<ServerMod>> catalog = Map.of();
	/** Players who said hello: their game's Minecraft version. */
	private final Map<UUID, String> versions = new ConcurrentHashMap<>();
	private final Map<UUID, Deque<Transfer>> transfers = new HashMap<>();
	/** Players this plugin already sent its resource pack (resource-pack.url in config.yml). */
	private final Set<UUID> packSent = ConcurrentHashMap.newKeySet();
	/** Ticks to wait for a game with the mod to say hello before sending the pack on its own. */
	private static final long PACK_WAIT = 100L;
	private int piecesPerTick = 24;
	private final HttpClient http = HttpClient.newBuilder()
			.followRedirects(HttpClient.Redirect.NORMAL)
			.connectTimeout(Duration.ofSeconds(15))
			.build();

	@Override
	public void onEnable() {
		saveDefaultConfig();
		try {
			Files.createDirectories(modsFolder());
		} catch (IOException e) {
			getLogger().warning("Couldn't make " + modsFolder() + ": " + e);
		}
		getServer().getMessenger().registerOutgoingPluginChannel(this, CHANNEL);
		getServer().getMessenger().registerIncomingPluginChannel(this, CHANNEL, this);
		getServer().getPluginManager().registerEvents(this, this);
		load();
		getServer().getScheduler().runTaskTimer(this, this::sendPieces, 1L, 1L);
	}

	@Override
	public void onDisable() {
		getServer().getMessenger().unregisterIncomingPluginChannel(this);
		getServer().getMessenger().unregisterOutgoingPluginChannel(this);
		transfers.clear();
	}

	Path modsFolder() {
		return getDataFolder().toPath().resolve("mods");
	}

	// ---- config ----

	/** Reads config.yml. Jars kept here are hashed now; links without a sha256 are hashed in the background. */
	private void load() {
		reloadConfig();
		piecesPerTick = Math.max(1, Math.min(200, getConfig().getInt("pieces-per-tick", 24)));
		Map<String, List<ServerMod>> next = new LinkedHashMap<>();
		ConfigurationSection mods = modsSection();
		int count = 0;
		if (mods != null) {
			for (String key : mods.getKeys(false)) {
				List<ServerMod> list = new ArrayList<>();
				for (Map<?, ?> entry : mods.getMapList(key)) {
					ServerMod mod = read(key, entry);
					if (mod != null) {
						list.add(mod);
						count++;
					}
				}
				next.put(key.trim(), list);
			}
		}
		catalog = next;
		String fromProperties = "";
		try {
			fromProperties = Bukkit.getServer().getResourcePack();
		} catch (LinkageError | RuntimeException ignored) {
		}
		if (packUrl().isEmpty() && fromProperties != null && !fromProperties.isBlank()) {
			getLogger().info("The resource pack is in server.properties, so Minecraft asks about it while players join,"
					+ " before the mods can be offered. To ask about both on one screen, move it to resource-pack.url"
					+ " in this plugin's config.yml.");
		}
		getLogger().info("Offering " + count + " mod" + (count == 1 ? "" : "s") + " across " + next.size()
				+ " Minecraft version" + (next.size() == 1 ? "" : "s"));
	}

	/**
	 * The mods: section, read with '/' between keys instead of Bukkit's '.', since the keys are
	 * versions like "26.4" (with '.', Bukkit would read that as "26" holding "4").
	 */
	private ConfigurationSection modsSection() {
		YamlConfiguration yaml = new YamlConfiguration();
		yaml.options().pathSeparator('/');
		try {
			yaml.load(getDataFolder().toPath().resolve("config.yml").toFile());
		} catch (IOException | InvalidConfigurationException e) {
			getLogger().warning("Couldn't read config.yml: " + e.getMessage());
			return null;
		}
		return yaml.getConfigurationSection("mods");
	}

	private ServerMod read(String version, Map<?, ?> entry) {
		String id = text(entry, "id");
		String where = "mods." + version + (id.isEmpty() ? "" : " '" + id + "'") + ": ";
		if (!id.matches("[A-Za-z0-9._-]{1,64}")) {
			getLogger().warning(where + "needs an id made of letters, digits and dashes; skipped");
			return null;
		}
		String name = text(entry, "name");
		if (name.isEmpty()) name = id;
		String description = text(entry, "description");
		if (description.isEmpty()) {
			getLogger().warning(where + "has no description. Players are told the server didn't say what it does.");
		}
		String modVersion = text(entry, "version");
		String file = text(entry, "file");
		String url = text(entry, "url");
		String sha256 = text(entry, "sha256").toLowerCase(Locale.ROOT);
		if (!file.isEmpty() == !url.isEmpty()) {
			getLogger().warning(where + "needs either file or url (not both); skipped");
			return null;
		}
		if (!file.isEmpty()) {
			Path jar = modsFolder().resolve(file).normalize();
			if (!jar.startsWith(modsFolder().normalize()) || !Files.isRegularFile(jar)) {
				getLogger().warning(where + "there's no " + file + " in " + modsFolder() + "; skipped");
				return null;
			}
			try {
				long size = Files.size(jar);
				if (size > MAX_SIZE) {
					getLogger().warning(where + file + " is over 64 MB, which players' games refuse; skipped");
					return null;
				}
				String actual = sha256(jar);
				if (!sha256.isEmpty() && !sha256.equals(actual)) {
					getLogger().warning(where + "the sha256 in config.yml doesn't match " + file + " (it's " + actual
							+ "); skipped. Fix or remove the sha256.");
					return null;
				}
				return new ServerMod(id, name, description, modVersion, jar, null, actual, size);
			} catch (IOException e) {
				getLogger().warning(where + "couldn't read " + file + ": " + e + "; skipped");
				return null;
			}
		}
		if (!url.startsWith("https://")) {
			getLogger().warning(where + "the url must start with https://; skipped");
			return null;
		}
		long size = entry.get("size") instanceof Number n ? n.longValue() : -1;
		if (sha256.matches("[0-9a-f]{64}")) {
			return new ServerMod(id, name, description, modVersion, null, url, sha256, size);
		}
		if (!sha256.isEmpty()) {
			getLogger().warning(where + "sha256 should be 64 letters and digits; skipped");
			return null;
		}
		// No hash: fetch it once, so players' games can still check what they download
		String key = version;
		String finalName = name;
		getLogger().info(where + "no sha256 given, so downloading it once to work it out");
		getServer().getScheduler().runTaskAsynchronously(this, () -> {
			try {
				Hashed hashed = hashUrl(url);
				ServerMod mod = new ServerMod(id, finalName, description, modVersion, null, url, hashed.sha256(), hashed.size());
				getLogger().info(where + "sha256 is " + hashed.sha256() + " (add  sha256: " + hashed.sha256()
						+ "  to config.yml so a changed file is refused)");
				getServer().getScheduler().runTask(this, () -> {
					Map<String, List<ServerMod>> copy = new LinkedHashMap<>(catalog);
					List<ServerMod> list = new ArrayList<>(copy.getOrDefault(key, List.of()));
					list.removeIf(m -> m.id().equals(id));
					list.add(mod);
					copy.put(key, list);
					catalog = copy;
				});
			} catch (IOException | InterruptedException e) {
				getLogger().warning(where + "couldn't download " + url + " to work out its sha256 (" + e
						+ "); not offered until it has one");
			}
		});
		return null;
	}

	private record Hashed(String sha256, long size) {}

	private Hashed hashUrl(String url) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(url)).timeout(Duration.ofMinutes(2))
				.header("User-Agent", "JaceServerMods/" + getDescription().getVersion()).build();
		HttpResponse<InputStream> response = http.send(request, HttpResponse.BodyHandlers.ofInputStream());
		if (response.statusCode() != 200) throw new IOException("HTTP " + response.statusCode());
		if (!response.uri().getScheme().equals("https")) throw new IOException("it moved to a link that isn't https");
		try (InputStream in = response.body()) {
			MessageDigest digest = digest();
			byte[] buffer = new byte[65536];
			long size = 0;
			for (int n; (n = in.read(buffer)) > 0;) {
				size += n;
				if (size > MAX_SIZE) throw new IOException("it's over 64 MB, which players' games refuse");
				digest.update(buffer, 0, n);
			}
			return new Hashed(HexFormat.of().formatHex(digest.digest()), size);
		}
	}

	private static String text(Map<?, ?> entry, String key) {
		Object value = entry.get(key);
		return value == null ? "" : value.toString().strip();
	}

	static String sha256(Path file) throws IOException {
		MessageDigest digest = digest();
		try (InputStream in = Files.newInputStream(file)) {
			byte[] buffer = new byte[65536];
			for (int n; (n = in.read(buffer)) > 0;) digest.update(buffer, 0, n);
		}
		return HexFormat.of().formatHex(digest.digest());
	}

	private static MessageDigest digest() throws IOException {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IOException(e);
		}
	}

	/** The mods for a game on this Minecraft version: most exact key first, each id once. */
	List<ServerMod> modsFor(String minecraft) {
		Map<String, ServerMod> found = new LinkedHashMap<>();
		Map<String, List<ServerMod>> all = catalog;
		all.keySet().stream().filter(key -> matches(key, minecraft)).sorted(MOST_EXACT_FIRST)
				.forEach(key -> all.get(key).forEach(mod -> found.putIfAbsent(mod.id(), mod)));
		return List.copyOf(found.values());
	}

	static boolean matches(String key, String minecraft) {
		return key.equals("*") || minecraft.equals(key) || minecraft.startsWith(key + ".");
	}

	// ---- talking to players' games ----

	@Override
	public void onPluginMessageReceived(String channel, Player player, byte[] message) {
		if (!CHANNEL.equals(channel) || message.length < 2 || message[0] != JSON) return;
		JsonObject json;
		try {
			json = JsonParser.parseString(new String(message, 1, message.length - 1, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			return;
		}
		String type = json.has("type") ? json.get("type").getAsString() : "";
		switch (type) {
			case "hello" -> hello(player, json);
			case "get" -> get(player, json.has("id") ? json.get("id").getAsString() : "");
			case "status" -> status(player, json);
			default -> {}
		}
	}

	private void hello(Player player, JsonObject json) {
		String minecraft = json.has("minecraft") ? json.get("minecraft").getAsString().strip() : "";
		if (!minecraft.matches("[0-9][0-9A-Za-z.\\-+ ]{0,30}")) return;
		versions.put(player.getUniqueId(), minecraft);
		listens(player);
		JsonObject offer = new JsonObject();
		offer.addProperty("type", "offer");
		offer.addProperty("protocol", PROTOCOL);
		String name = getConfig().getString("server-name", "");
		if (name == null || name.isBlank()) name = Bukkit.getServer().getName();
		offer.addProperty("server", name.strip());
		JsonArray mods = new JsonArray();
		for (ServerMod mod : modsFor(minecraft)) mods.add(mod.toJson());
		offer.add("mods", mods);
		JsonObject pack = packNote();
		if (pack != null) offer.add("pack", pack);
		send(player, offer);
		// right after the offer, so the game asks about the mods and the pack on one screen
		if (!packUrl().isEmpty()) sendPack(player);
		if (!mods.isEmpty()) {
			getLogger().info("Offered " + player.getName() + " " + mods.size() + " mod" + (mods.size() == 1 ? "" : "s")
					+ " for Minecraft " + minecraft);
		}
	}

	/** A word about the resource pack, when the server has one. */
	private JsonObject packNote() {
		ConfigurationSection config = getConfig().getConfigurationSection("resource-pack");
		boolean byPlugin = config != null && (config.getBoolean("sent-by-a-plugin", false) || !packUrl().isEmpty());
		String fromProperties = "";
		boolean required = false;
		String prompt = "";
		try {
			fromProperties = Bukkit.getServer().getResourcePack();
			required = Bukkit.getServer().isResourcePackRequired();
			prompt = Bukkit.getServer().getResourcePackPrompt();
		} catch (LinkageError | RuntimeException ignored) {
			// an old server without these
		}
		if (!byPlugin && (fromProperties == null || fromProperties.isBlank())) return null;
		String description = config == null ? "" : config.getString("description", "");
		if (description == null || description.isBlank()) description = prompt == null ? "" : prompt;
		JsonObject pack = new JsonObject();
		pack.addProperty("description", description.strip());
		pack.addProperty("required", byPlugin ? config.getBoolean("required", false) : required);
		return pack;
	}

	/** resource-pack.url in config.yml: a pack this plugin sends itself, or "". */
	private String packUrl() {
		String url = getConfig().getString("resource-pack.url", "");
		return url == null ? "" : url.strip();
	}

	/** Sends the pack from resource-pack.url once per visit. Minecraft asks the player about it as usual. */
	private void sendPack(Player player) {
		String url = packUrl();
		if (url.isEmpty() || !player.isOnline() || !packSent.add(player.getUniqueId())) return;
		String sha1 = getConfig().getString("resource-pack.sha1", "");
		byte[] hash = null;
		if (sha1 != null && sha1.strip().matches("[0-9a-fA-F]{40}")) hash = HexFormat.of().parseHex(sha1.strip());
		else if (sha1 != null && !sha1.isBlank()) getLogger().warning("resource-pack.sha1 isn't 40 hex digits; sending the pack without it");
		String description = getConfig().getString("resource-pack.description", "");
		boolean required = getConfig().getBoolean("resource-pack.required", false);
		UUID id = UUID.nameUUIDFromBytes(url.getBytes(StandardCharsets.UTF_8));
		try {
			player.addResourcePack(id, url, hash, description == null || description.isBlank() ? null : description.strip(), required);
		} catch (LinkageError | RuntimeException e) {
			getLogger().warning("Couldn't send " + player.getName() + " the resource pack: " + e);
		}
	}

	/** Players without the mod never say hello: they get the pack on its own after a moment. */
	@EventHandler
	public void onJoin(PlayerJoinEvent event) {
		if (packUrl().isEmpty()) return;
		Player player = event.getPlayer();
		getServer().getScheduler().runTaskLater(this, () -> sendPack(player), PACK_WAIT);
	}

	private void get(Player player, String id) {
		String minecraft = versions.get(player.getUniqueId());
		if (minecraft == null) return;
		ServerMod mod = modsFor(minecraft).stream().filter(m -> m.id().equals(id)).findFirst().orElse(null);
		if (mod == null || !mod.fromServer()) {
			JsonObject error = new JsonObject();
			error.addProperty("type", "error");
			error.addProperty("id", id);
			error.addProperty("message", "The server doesn't offer that mod any more.");
			send(player, error);
			return;
		}
		Deque<Transfer> queue = transfers.computeIfAbsent(player.getUniqueId(), u -> new ArrayDeque<>());
		if (queue.stream().anyMatch(t -> t.mod.id().equals(id))) return;
		try {
			queue.add(new Transfer(mod));
		} catch (IOException e) {
			getLogger().warning("Couldn't open " + mod.file() + ": " + e);
		}
	}

	private void status(Player player, JsonObject json) {
		String id = json.has("id") ? json.get("id").getAsString() : "?";
		String result = json.has("result") ? json.get("result").getAsString() : "?";
		if (!id.matches("[A-Za-z0-9._:-]{1,64}") || !result.matches("[a-z_]{1,20}")) return;
		getLogger().info(player.getName() + ": " + id + " " + result.replace('_', ' '));
	}

	/** One jar on its way to one player. */
	private static final class Transfer {
		final ServerMod mod;
		final RandomAccessFile file;
		final long total;
		long offset;

		Transfer(ServerMod mod) throws IOException {
			this.mod = mod;
			this.file = new RandomAccessFile(mod.file().toFile(), "r");
			this.total = file.length();
		}

		void close() {
			try {
				file.close();
			} catch (IOException ignored) {
			}
		}
	}

	/** Every tick: a few pieces of each player's current jar. */
	private void sendPieces() {
		if (transfers.isEmpty()) return;
		var it = transfers.entrySet().iterator();
		while (it.hasNext()) {
			var entry = it.next();
			Player player = Bukkit.getPlayer(entry.getKey());
			Deque<Transfer> queue = entry.getValue();
			if (player == null || !player.isOnline()) {
				queue.forEach(Transfer::close);
				it.remove();
				continue;
			}
			for (int i = 0; i < piecesPerTick && !queue.isEmpty(); i++) {
				Transfer t = queue.peek();
				try {
					int length = (int) Math.min(PIECE, t.total - t.offset);
					byte[] bytes = new byte[length];
					t.file.seek(t.offset);
					t.file.readFully(bytes);
					ByteArrayOutputStream out = new ByteArrayOutputStream(length + 64);
					DataOutputStream data = new DataOutputStream(out);
					data.writeByte(CHUNK);
					data.writeUTF(t.mod.id());
					data.writeLong(t.offset);
					data.writeLong(t.total);
					data.write(bytes);
					player.sendPluginMessage(this, CHANNEL, out.toByteArray());
					t.offset += length;
					if (t.offset >= t.total) {
						t.close();
						queue.poll();
					}
				} catch (IOException e) {
					getLogger().warning("Couldn't send " + t.mod.file().getFileName() + " to " + player.getName() + ": " + e);
					t.close();
					queue.poll();
				}
			}
			if (queue.isEmpty()) it.remove();
		}
	}

	/**
	 * A game that says hello on jace:mods listens on it, but Bukkit only sends a channel to games
	 * that registered it in the play phase, and Fabric can register its channels earlier, while
	 * joining, where Bukkit doesn't keep them. Then every message to the game would be dropped
	 * without a word, so the hello counts as registering (CraftBukkit's addChannel, as a
	 * minecraft:register would).
	 */
	private void listens(Player player) {
		if (player.getListeningPluginChannels().contains(CHANNEL)) return;
		try {
			player.getClass().getMethod("addChannel", String.class).invoke(player, CHANNEL);
			getLogger().info(player.getName() + "'s game said hello without registering " + CHANNEL + " here; registered it");
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			getLogger().warning(player.getName() + "'s game didn't register " + CHANNEL + " and it couldn't be added: " + e);
		}
	}

	private void send(Player player, JsonObject json) {
		byte[] text = json.toString().getBytes(StandardCharsets.UTF_8);
		byte[] data = new byte[text.length + 1];
		data[0] = JSON;
		System.arraycopy(text, 0, data, 1, text.length);
		player.sendPluginMessage(this, CHANNEL, data);
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		UUID id = event.getPlayer().getUniqueId();
		versions.remove(id);
		packSent.remove(id);
		Deque<Transfer> queue = transfers.remove(id);
		if (queue != null) queue.forEach(Transfer::close);
	}

	// ---- /jaceservermods ----

	@Override
	public boolean onCommand(CommandSender sender, Command command, String label, String[] args) {
		String what = args.length == 0 ? "" : args[0].toLowerCase(Locale.ROOT);
		switch (what) {
			case "reload" -> {
				load();
				sender.sendMessage("Jace Server Mods: config reloaded. Players get the new list when they next join.");
			}
			case "list" -> {
				Map<String, List<ServerMod>> all = catalog;
				if (all.values().stream().allMatch(List::isEmpty)) {
					sender.sendMessage("Jace Server Mods offers no mods yet. Add some to plugins/JaceServerMods/config.yml.");
				}
				for (var entry : all.entrySet()) {
					if (entry.getValue().isEmpty()) continue;
					sender.sendMessage("Minecraft " + entry.getKey() + ":");
					for (ServerMod mod : entry.getValue()) {
						sender.sendMessage("  " + mod.name() + " (" + mod.id() + "), "
								+ (mod.fromServer() ? "sent by this server" : "from " + URI.create(mod.url()).getHost()));
					}
				}
			}
			default -> sender.sendMessage("/" + label + " reload  reads config.yml again\n/" + label + " list  shows what each Minecraft version is offered");
		}
		return true;
	}
}
