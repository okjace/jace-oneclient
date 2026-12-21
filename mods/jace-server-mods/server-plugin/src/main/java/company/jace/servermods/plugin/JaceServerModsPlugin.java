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
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.InvalidConfigurationException;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.Material;
import org.bukkit.block.BlockState;
import org.bukkit.block.DoubleChest;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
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
	/** Jace Real Menus' channel: the game says hello, the plugin says which windows are menus. */
	static final String MENUS = "jace:menus";
	/**
	 * Jace Real Menus 1.1.1 and later talk here, so a 1.0 or 1.1.0 left in the same game hears
	 * nothing. (1.1.0 talked on jace:real_menus, which nothing answers now: its code had the same
	 * names as OneClient's Jace Menus, and could crash the game next to it.)
	 */
	static final String REAL_MENUS = "jace:real_menus_3";
	static final String REAL_MENUS_ID = "jace-real-menus";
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
	/** Players whose game has Jace Real Menus (they installed it when the server offered it). */
	private final Set<UUID> realMenus = ConcurrentHashMap.newKeySet();
	/** The channel each player's Jace Real Menus talks on (the newest, when 1.0 is there too). */
	private final Map<UUID, String> menusChannel = new ConcurrentHashMap<>();
	private List<String> keepAsChests = List.of();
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
		getServer().getMessenger().registerOutgoingPluginChannel(this, MENUS);
		getServer().getMessenger().registerIncomingPluginChannel(this, MENUS, this);
		getServer().getMessenger().registerOutgoingPluginChannel(this, REAL_MENUS);
		getServer().getMessenger().registerIncomingPluginChannel(this, REAL_MENUS, this);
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
		count += addRealMenus(next);
		catalog = next;
		keepAsChests = getConfig().getStringList("real-menus.keep-as-chests").stream()
				.filter(t -> t != null && !t.isBlank()).map(t -> t.strip().toLowerCase(Locale.ROOT)).toList();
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
		if (MENUS.equals(channel) || REAL_MENUS.equals(channel)) {
			menusMessage(player, channel, message);
			return;
		}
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
		listens(player, CHANNEL);
	}

	private void listens(Player player, String channel) {
		if (player.getListeningPluginChannels().contains(channel)) return;
		try {
			player.getClass().getMethod("addChannel", String.class).invoke(player, channel);
			getLogger().info(player.getName() + "'s game said hello without registering " + channel + " here; registered it");
		} catch (ReflectiveOperationException | LinkageError | RuntimeException e) {
			getLogger().warning(player.getName() + "'s game didn't register " + channel + " and it couldn't be added: " + e);
		}
	}

	private void send(Player player, JsonObject json) {
		send(player, CHANNEL, json);
	}

	private void send(Player player, String channel, JsonObject json) {
		byte[] text = json.toString().getBytes(StandardCharsets.UTF_8);
		byte[] data = new byte[text.length + 1];
		data[0] = JSON;
		System.arraycopy(text, 0, data, 1, text.length);
		player.sendPluginMessage(this, channel, data);
	}

	// ---- real menus ----

	/**
	 * Jace Real Menus comes inside this plugin (real-menus/ in the jar, one per Minecraft version).
	 * With real-menus.offer on, it's offered like any other mod, so only players with Jace Server
	 * Mods are asked, and only the ones who install it see real menus.
	 */
	private int addRealMenus(Map<String, List<ServerMod>> catalog) {
		if (!getConfig().getBoolean("real-menus.offer", true)) return 0;
		Path folder = getDataFolder().toPath().resolve("built-in");
		int added = 0;
		try (ZipFile jar = new ZipFile(getFile())) {
			Files.createDirectories(folder);
			var entries = jar.entries();
			while (entries.hasMoreElements()) {
				ZipEntry entry = entries.nextElement();
				String name = entry.getName();
				if (!name.startsWith("real-menus/") || !name.endsWith(".jar")) continue;
				String file = name.substring(name.lastIndexOf('/') + 1);
				// jace-real-menus-1.0.0+26.4.jar
				var m = java.util.regex.Pattern.compile("jace-real-menus-(.+)\\+([0-9.]+)\\.jar").matcher(file);
				if (!m.matches()) continue;
				Path out = folder.resolve(file);
				try (InputStream in = jar.getInputStream(entry)) {
					Files.copy(in, out, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
				}
				String minecraft = m.group(2);
				List<ServerMod> list = new ArrayList<>(catalog.getOrDefault(minecraft, List.of()));
				if (list.stream().anyMatch(mod -> mod.id().equals(REAL_MENUS_ID))) continue;
				list.add(new ServerMod(REAL_MENUS_ID, "Jace Real Menus",
						"Shows this server's menus (the store, map picker and the rest) as real menus instead of chest"
						+ " windows. Clicking works the same, and you can switch any menu back to the chest.",
						m.group(1), out, null, sha256(out), Files.size(out), "jace_real_menus_3"));
				catalog.put(minecraft, list);
				added++;
			}
		} catch (IOException e) {
			getLogger().warning("Couldn't unpack Jace Real Menus from this plugin's jar: " + e);
		}
		if (added == 0) getLogger().info("This build of the plugin has no Jace Real Menus inside, so it isn't offered");
		return added;
	}

	private void menusMessage(Player player, String channel, byte[] message) {
		if (message.length < 2 || message[0] != JSON) return;
		JsonObject json;
		try {
			json = JsonParser.parseString(new String(message, 1, message.length - 1, StandardCharsets.UTF_8)).getAsJsonObject();
		} catch (RuntimeException e) {
			return;
		}
		String type = json.has("type") ? json.get("type").getAsString() : "";
		if ("hello".equals(type)) {
			if (REAL_MENUS.equals(channel)) menusChannel.put(player.getUniqueId(), REAL_MENUS);
			else menusChannel.putIfAbsent(player.getUniqueId(), MENUS);
			listens(player, channel);
			if (realMenus.add(player.getUniqueId())) {
				getLogger().info(player.getName() + " sees real menus (Jace Real Menus"
						+ (json.has("mod") ? " " + json.get("mod").getAsString() : "") + ")");
			}
		} else if ("ask".equals(type) && json.has("id") && REAL_MENUS.equals(menusChannel.get(player.getUniqueId()))) {
			// the game has a window open that it wasn't told about (reopened to change its title, say)
			InventoryView view = player.getOpenInventory();
			String title = title(view);
			boolean menu = getConfig().getBoolean("real-menus.offer", true) && isMenu(view.getTopInventory(), title);
			JsonObject answer = new JsonObject();
			answer.addProperty("type", menu ? "window" : "chest");
			answer.addProperty("id", json.get("id").getAsInt());
			send(player, REAL_MENUS, answer);
			if (logMenus()) getLogger().info("[menus] " + player.getName() + "'s game asked about \"" + plain(title) + "\": "
					+ (menu ? "a menu" : "not a menu") + " (" + describe(view.getTopInventory()) + ")");
		}
	}

	private boolean logMenus() {
		return getConfig().getBoolean("real-menus.log", true);
	}

	private static String title(InventoryView view) {
		try {
			return view.getTitle();
		} catch (LinkageError | RuntimeException e) {
			return "";
		}
	}

	/** A title or name without colours or resource-pack pictures, for the log. */
	@SuppressWarnings("deprecation")
	private static String plain(String text) {
		if (text == null) return "";
		String stripped = org.bukkit.ChatColor.stripColor(text);
		StringBuilder out = new StringBuilder();
		stripped.codePoints().filter(c -> !(c >= 0xE000 && c <= 0xF8FF) && c < 0xF0000 && !Character.isISOControl(c))
				.forEach(out::appendCodePoint);
		return out.toString().strip();
	}

	private static String describe(Inventory top) {
		InventoryHolder holder;
		try {
			holder = top.getHolder();
		} catch (RuntimeException e) {
			holder = null;
		}
		return top.getType() + ", " + top.getSize() + " slots, held by " + (holder == null ? "nothing" : holder.getClass().getName());
	}

	/**
	 * A window a plugin made (no chest, barrel or minecart behind it) is a menu: players with
	 * Jace Real Menus get a word just before it opens, so their game shows it as a real menu.
	 */
	@EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
	public void onOpen(InventoryOpenEvent event) {
		if (!(event.getPlayer() instanceof Player player) || !realMenus.contains(player.getUniqueId())) return;
		if (!getConfig().getBoolean("real-menus.offer", true)) return;
		Inventory top = event.getInventory();
		String title = title(event.getView());
		boolean menu = isMenu(top, title);
		if (logMenus()) getLogger().info("[menus] " + player.getName() + " opened \"" + plain(title) + "\": "
				+ (menu ? "a menu" : "not a menu") + " (" + describe(top) + ")");
		if (!menu) return;
		JsonObject json = new JsonObject();
		String channel = menusChannel.getOrDefault(player.getUniqueId(), MENUS);
		json.addProperty("type", REAL_MENUS.equals(channel) ? "window" : "menu");
		json.addProperty("title", title);
		send(player, channel, json);
	}

	/** What players with real menus click in menus, in the log, so a click that goes wrong can be looked into. */
	@EventHandler(priority = EventPriority.MONITOR)
	@SuppressWarnings("deprecation")
	public void onMenuClick(InventoryClickEvent event) {
		if (!logMenus() || !(event.getWhoClicked() instanceof Player player) || !realMenus.contains(player.getUniqueId())) return;
		Inventory top = event.getView().getTopInventory();
		if (event.getClickedInventory() != top || !isMenu(top, title(event.getView()))) return;
		ItemStack clicked = event.getCurrentItem();
		String name = clicked == null || clicked.getType().isAir() ? "nothing"
				: clicked.hasItemMeta() && clicked.getItemMeta().hasDisplayName() ? plain(clicked.getItemMeta().getDisplayName())
				: clicked.getType().name().toLowerCase(Locale.ROOT);
		getLogger().info("[menus] " + player.getName() + " clicked slot " + event.getRawSlot() + " (" + name + ") with "
				+ event.getClick() + " in \"" + plain(title(event.getView())) + "\"");
	}

	private static final Set<InventoryType> MENU_TYPES = Set.of(InventoryType.CHEST, InventoryType.BARREL,
			InventoryType.SHULKER_BOX, InventoryType.ENDER_CHEST, InventoryType.HOPPER, InventoryType.DISPENSER,
			InventoryType.DROPPER);

	private boolean isMenu(Inventory top, String title) {
		if (!MENU_TYPES.contains(top.getType())) return false;
		InventoryHolder holder;
		try {
			holder = top.getHolder();
		} catch (RuntimeException e) {
			holder = null;
		}
		// a real chest, barrel, shulker box, minecart, chest boat or ender chest stays a chest
		if (holder instanceof BlockState || holder instanceof DoubleChest || holder instanceof Entity) return false;
		if (holder instanceof LayoutPreview) return false; // shows how the game draws a resource-pack layout
		String lower = title == null ? "" : title.toLowerCase(Locale.ROOT);
		return keepAsChests.stream().noneMatch(lower::contains);
	}

	/** The preview menu's window, so its clicks are known, and the category it shows. */
	private static final class Preview implements InventoryHolder {
		Inventory inventory;
		String category = "Store";

		@Override
		public Inventory getInventory() {
			return inventory;
		}
	}

	/**
	 * A sample menu built the way server menus often are, to see how they look with and without
	 * Jace Real Menus: category tabs along the top (the open one glints), a background picture
	 * from a resource pack in the title, a game button two slots wide, a tab with its tooltip
	 * hidden, Back and Close along the bottom. Store opens a new window, Games changes the title
	 * of the same window (which reopens it in the game), Maps changes the items in place.
	 */
	private void openPreview(Player player) {
		Preview holder = new Preview();
		Inventory inv = Bukkit.createInventory(holder, 54, previewTitle(holder.category));
		holder.inventory = inv;
		fillPreview(holder);
		player.openInventory(inv);
	}

	private static String previewTitle(String category) {
		// U+E000 and U+F801: the kind of characters a resource pack draws a menu's background with
		return "\u00a7f\ue000\uf801\u00a7rJace Menu (preview) - " + category;
	}

	private static void fillPreview(Preview holder) {
		Inventory inv = holder.inventory;
		inv.clear();
		ItemStack pane = item(Material.BLACK_STAINED_GLASS_PANE, " ");
		for (int i = 9; i < 18; i++) inv.setItem(i, pane);
		for (int i = 45; i < 54; i++) inv.setItem(i, pane);
		inv.setItem(1, tab(Material.DIAMOND_SWORD, "Games", holder));
		inv.setItem(4, tab(Material.EMERALD, "Store", holder));
		ItemStack maps = tab(Material.MAP, "Maps", holder);
		ItemMeta mapsMeta = maps.getItemMeta();
		if (mapsMeta != null) {
			mapsMeta.setHideTooltip(true); // hidden, as menus drawn with a resource pack do
			maps.setItemMeta(mapsMeta);
		}
		inv.setItem(7, maps);
		switch (holder.category) {
			case "Games" -> {
				ItemStack spleef = item(Material.DIAMOND_SHOVEL, "\u00a7bSpleef", "\u00a77Dig the floor out from under them.", "\u00a77Playing: \u00a7f4");
				inv.setItem(20, spleef);
				inv.setItem(21, spleef.clone()); // one button, two slots wide
				inv.setItem(23, item(Material.TNT, "\u00a7cTNT Run", "\u00a77Keep running.", "\u00a77Playing: \u00a7f2"));
				inv.setItem(25, item(Material.RED_BED, "\u00a7cBedwars", "\u00a77Protect your bed.", "\u00a77Playing: \u00a7f8"));
				inv.setItem(40, item(Material.OAK_SIGN, "\u00a7eLeaderboard", "\u00a77Who has won the most."));
			}
			case "Maps" -> {
				inv.setItem(20, item(Material.GRASS_BLOCK, "\u00a7aLobby", "\u00a77Where everyone starts."));
				inv.setItem(22, item(Material.SNOW_BLOCK, "\u00a7fArena", "\u00a77The Spleef arena."));
			}
			default -> {
				inv.setItem(20, item(Material.EMERALD, "\u00a7aVIP rank", "\u00a77A green name tag and /hat.", "\u00a77Price: \u00a7f$5"));
				inv.setItem(22, item(Material.DIAMOND, "\u00a7bMVP rank", "\u00a77Everything in VIP, plus /fly in the lobby.", "\u00a77Price: \u00a7f$10"));
				inv.setItem(24, item(Material.NETHER_STAR, "\u00a7dJace+ rank", "\u00a77Everything, and a say in new games.", "\u00a77Price: \u00a7f$20"));
			}
		}
		inv.setItem(45, item(Material.ARROW, "\u00a77Back"));
		inv.setItem(49, item(Material.BARRIER, "\u00a7cClose"));
	}

	private static ItemStack tab(Material material, String name, Preview holder) {
		boolean open = name.equals(holder.category);
		ItemStack stack = item(material, (open ? "\u00a7a" : "\u00a77") + name, open ? "\u00a77Open now" : "\u00a77Click to see " + name);
		ItemMeta meta = stack.getItemMeta();
		if (meta != null) {
			meta.setEnchantmentGlintOverride(open);
			stack.setItemMeta(meta);
		}
		return stack;
	}

	@SuppressWarnings("deprecation")
	private static ItemStack item(Material material, String name, String... lore) {
		ItemStack stack = new ItemStack(material);
		ItemMeta meta = stack.getItemMeta();
		if (meta != null) {
			meta.setDisplayName(name);
			if (lore.length > 0) meta.setLore(List.of(lore));
			stack.setItemMeta(meta);
		}
		return stack;
	}

	@EventHandler(ignoreCancelled = true)
	@SuppressWarnings("deprecation")
	public void onPreviewClick(InventoryClickEvent event) {
		if (!(event.getView().getTopInventory().getHolder() instanceof Preview holder)) return;
		event.setCancelled(true);
		if (!(event.getWhoClicked() instanceof Player player) || event.getClickedInventory() != event.getView().getTopInventory()) return;
		ItemStack clicked = event.getCurrentItem();
		if (clicked == null || clicked.getType().isAir() || clicked.getType() == Material.BLACK_STAINED_GLASS_PANE) return;
		if (clicked.getType() == Material.BARRIER) {
			getServer().getScheduler().runTask(this, () -> player.closeInventory());
			return;
		}
		String name = clicked.hasItemMeta() && clicked.getItemMeta().hasDisplayName()
				? org.bukkit.ChatColor.stripColor(clicked.getItemMeta().getDisplayName()) : clicked.getType().name();
		int slot = event.getRawSlot();
		if (slot == 1 || slot == 4 || slot == 7) {
			String category = name;
			getLogger().info(player.getName() + " opened the " + category + " category of the preview menu");
			getServer().getScheduler().runTask(this, () -> {
				switch (category) {
					case "Store" -> { // a new window
						Preview next = new Preview();
						next.category = category;
						next.inventory = Bukkit.createInventory(next, 54, previewTitle(category));
						fillPreview(next);
						player.openInventory(next.inventory);
					}
					case "Games" -> { // the same window under a new title, as for a new background picture
						holder.category = category;
						fillPreview(holder);
						try {
							player.getOpenInventory().setTitle(previewTitle(category));
						} catch (LinkageError | RuntimeException e) {
							getLogger().info("This server can't change a window's title: " + e);
						}
					}
					default -> { // the same window, new items
						holder.category = category;
						fillPreview(holder);
					}
				}
			});
			return;
		}
		player.sendMessage("Jace Server Mods: you chose " + name + " in the preview menu.");
		getLogger().info(player.getName() + " chose " + name + " in the preview menu");
	}

	@EventHandler(ignoreCancelled = true)
	public void onPreviewDrag(InventoryDragEvent event) {
		if (event.getView().getTopInventory().getHolder() instanceof Preview) event.setCancelled(true);
	}

	@EventHandler
	public void onQuit(PlayerQuitEvent event) {
		UUID id = event.getPlayer().getUniqueId();
		versions.remove(id);
		packSent.remove(id);
		realMenus.remove(id);
		menusChannel.remove(id);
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
			case "preview" -> {
				Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
				if (target == null) {
					sender.sendMessage("Jace Server Mods: say which player, like /" + label + " preview Jace");
					return true;
				}
				openPreview(target);
				sender.sendMessage("Jace Server Mods: opened the preview menu for " + target.getName()
						+ (realMenus.contains(target.getUniqueId()) ? ", who sees real menus." : ", who sees the chest (no Jace Real Menus)."));
			}
			case "layout" -> {
				Player target = args.length > 1 ? Bukkit.getPlayerExact(args[1]) : sender instanceof Player p ? p : null;
				if (target == null) {
					sender.sendMessage("Jace Server Mods: say which player, like /" + label + " layout Jace");
					return true;
				}
				try {
					LayoutPreview.open(target);
					sender.sendMessage("Jace Server Mods: opened the resource-pack layout preview for " + target.getName() + ".");
				} catch (NoClassDefFoundError | NoSuchMethodError e) {
					sender.sendMessage("Jace Server Mods: the layout preview needs Paper or one of its forks.");
				}
			}
			default -> sender.sendMessage("/" + label + " reload  reads config.yml again\n/" + label + " list  shows what each Minecraft version is offered"
					+ "\n/" + label + " preview [player]  opens a sample menu, to see real menus"
					+ "\n/" + label + " layout [player]  opens a chest drawn with the Jace resource pack, as a chest");
		}
		return true;
	}
}
