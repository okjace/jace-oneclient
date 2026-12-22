package com.jace.worlds;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.stream.Stream;
import org.bukkit.Bukkit;
import org.bukkit.Difficulty;
import org.bukkit.GameRule;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** All maps made with the Map Maker (maps.yml). Each map is its own world called jmap_<id>. */
public final class Maps {
    static final String PREFIX = "jmap_";
    static final String COPY_PREFIX = "jgame_";
    private final JaceWorlds plugin;
    private final File file;
    private final Map<String, GameMap> maps = new LinkedHashMap<>();
    private final Map<String, Long> emptySince = new HashMap<>();
    private final SecureRandom random = new SecureRandom();

    Maps(JaceWorlds plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "maps.yml");
    }

    void load() {
        maps.clear();
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection all = y.getConfigurationSection("maps");
        if (all == null) return;
        for (String id : all.getKeys(false)) {
            ConfigurationSection m = all.getConfigurationSection(id);
            if (m == null) continue;
            try {
                ConfigurationSection data = new MemoryConfiguration();
                ConfigurationSection saved = m.getConfigurationSection("data");
                if (saved != null) for (String k : saved.getKeys(true)) if (!saved.isConfigurationSection(k)) data.set(k, saved.get(k));
                GameMap g = new GameMap(id, m.getString("game", "?"), m.getString("name", id), UUID.fromString(m.getString("author", "")),
                        m.getString("author-name", "?"), m.getString("world", PREFIX + id), m.getLong("created"), data);
                for (String b : m.getStringList("builders")) g.builders.add(UUID.fromString(b));
                g.published = m.getBoolean("published");
                g.verified = m.getBoolean("verified");
                g.visibility = m.getString("visibility", "public");
                g.collab = m.getString("collab", "off");
                for (String b : m.getStringList("invited")) g.invited.add(UUID.fromString(b));
                g.cleared = m.getBoolean("cleared", g.published);   // maps published before this rule count as beaten
                g.plays = m.getInt("plays");
                List<Double> sp = m.getDoubleList("spawn");
                if (sp.size() == 5) g.spawn = sp.stream().mapToDouble(Double::doubleValue).toArray();
                maps.put(id, g);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Skipped map " + id + " in maps.yml: " + e.getMessage());
            }
        }
    }

    synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of("Maps made with the Jace Map Maker. Easier to manage in game (/map) or on the web panel's Maps tab."));
        for (GameMap g : maps.values()) {
            String b = "maps." + g.id + ".";
            y.set(b + "game", g.game);
            y.set(b + "name", g.name);
            y.set(b + "author", g.author.toString());
            y.set(b + "author-name", g.authorName);
            y.set(b + "builders", g.builders.stream().map(UUID::toString).toList());
            y.set(b + "world", g.worldName);
            y.set(b + "published", g.published);
            y.set(b + "verified", g.verified);
            y.set(b + "visibility", g.visibility);
            y.set(b + "collab", g.collab);
            y.set(b + "invited", g.invited.stream().map(UUID::toString).toList());
            y.set(b + "cleared", g.cleared);
            y.set(b + "created", g.created);
            y.set(b + "plays", g.plays);
            y.set(b + "spawn", java.util.Arrays.stream(g.spawn).boxed().toList());
            for (String k : g.data.getKeys(true)) if (!g.data.isConfigurationSection(k)) y.set(b + "data." + k, g.data.get(k));
        }
        try {
            plugin.getDataFolder().mkdirs();
            y.save(file);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't save maps.yml", e);
        }
    }

    public GameMap get(String id) {
        return id == null ? null : maps.get(id.toLowerCase(Locale.ROOT));
    }

    /** The map whose world this is (the map itself, not a game copy). */
    public GameMap byWorld(World w) {
        if (w == null || !w.getName().startsWith(PREFIX)) return null;
        return get(w.getName().substring(PREFIX.length()));
    }

    public List<GameMap> all() {
        return new ArrayList<>(maps.values());
    }

    public List<GameMap> of(String game) {
        return maps.values().stream().filter(m -> m.game.equals(game)).toList();
    }

    /** Maps in the main menu: published and Jace Verified, most played first. */
    public List<GameMap> verified(String game) {
        return of(game).stream().filter(m -> m.published && m.verified).sorted(Comparator.comparingInt((GameMap m) -> -m.plays)).toList();
    }

    /** Community maps: published for everyone but not verified (yet), most played first. */
    public List<GameMap> community(String game) {
        return of(game).stream().filter(m -> m.published && !m.verified && m.visibility.equals("public")).sorted(Comparator.comparingInt((GameMap m) -> -m.plays)).toList();
    }

    /** Community maps this player can see: the public ones plus maps shared with them (or their own private ones). */
    public List<GameMap> community(String game, org.bukkit.entity.Player viewer) {
        return of(game).stream().filter(m -> m.published && !m.verified && m.canPlay(viewer))
                .sorted(Comparator.comparingInt((GameMap m) -> (m.visibility.equals("public") ? 0 : -100000) - m.plays)).toList();
    }

    /** Maps someone else opened for building that this player can join (not their own / not a builder). */
    public List<GameMap> openToBuild(org.bukkit.entity.Player p) {
        return maps.values().stream().filter(m -> !m.author.equals(p.getUniqueId()) && !m.builders.contains(p.getUniqueId()) && m.openTo(p))
                .sorted(Comparator.comparing((GameMap m) -> m.name.toLowerCase(Locale.ROOT))).toList();
    }

    public List<GameMap> madeBy(UUID player) {
        return maps.values().stream().filter(m -> m.author.equals(player) || m.builders.contains(player)).toList();
    }

    public long ownedBy(UUID player) {
        return maps.values().stream().filter(m -> m.author.equals(player)).count();
    }

    private String newId() {
        String chars = "abcdefghijkmnpqrstuvwxyz23456789";
        while (true) {
            StringBuilder b = new StringBuilder();
            for (int i = 0; i < 6; i++) b.append(chars.charAt(random.nextInt(chars.length())));
            if (!maps.containsKey(b.toString()) && !folder(PREFIX + b).exists()) return b.toString();
        }
    }

    /**
     * The folder of a world. Newer Paper keeps extra worlds in world/dimensions/minecraft/<name>;
     * older ones keep them next to the server jar. Works for loaded and unloaded worlds.
     */
    public static File folder(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null && w.getWorldFolder().getName().equals(name)) return w.getWorldFolder();
        File container = Bukkit.getWorldContainer();
        File old = new File(container, name);
        if (old.isDirectory()) return old;
        String main = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().get(0).getName();
        return new File(container, main + "/dimensions/minecraft/" + name);
    }

    /** All world folders whose name starts with this (both layouts). */
    private static List<File> foldersStartingWith(String prefix) {
        List<File> out = new ArrayList<>();
        File container = Bukkit.getWorldContainer();
        String main = Bukkit.getWorlds().isEmpty() ? "world" : Bukkit.getWorlds().get(0).getName();
        for (File dir : new File[] {container, new File(container, main + "/dimensions/minecraft")}) {
            File[] found = dir.listFiles((d, n) -> n.startsWith(prefix));
            if (found != null) for (File f : found) if (f.isDirectory()) out.add(f);
        }
        return out;
    }

    /** Makes a new map world with a small platform to start building on. */
    GameMap create(Game game, String name, Player author) {
        return create(game, name, author.getUniqueId(), author.getName());
    }

    /** Makes a new map for a game (used by map generators like /bw makemap). Not published yet. */
    public GameMap create(Game game, String name, UUID authorId, String authorName) {
        String id = newId();
        GameMap g = new GameMap(id, game.id(), name, authorId, authorName, PREFIX + id, System.currentTimeMillis(), null);
        World w = new WorldCreator(g.worldName).generator(new VoidGen()).generateStructures(false).createWorld();
        if (w == null) throw new IllegalStateException("Couldn't make the world " + g.worldName);
        quietWorld(w);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) w.getBlockAt(x, 63, z).setType(Material.WHITE_CONCRETE);
        w.setSpawnLocation(0, 64, 0);
        g.spawn = new double[] {0.5, 64, 0.5, 0, 0};
        maps.put(id, g);
        save();
        plugin.getLogger().info(authorName + " made a new " + game.name() + " map: " + name + " (" + id + ").");
        return g;
    }

    /**
     * Makes a new map from an uploaded world folder (already checked and unpacked, see Jace Realms' importer).
     * The folder is moved in as the map's world; anything not generated yet stays empty.
     */
    public GameMap importFolder(Game game, String name, UUID authorId, String authorName, java.nio.file.Path unpacked) throws IOException {
        String id = newId();
        GameMap g = new GameMap(id, game.id(), name, authorId, authorName, PREFIX + id, System.currentTimeMillis(), null);
        java.nio.file.Path dest = Bukkit.getWorldContainer().toPath().resolve(g.worldName);
        try {
            Files.move(unpacked, dest, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(unpacked, dest);
        }
        Files.deleteIfExists(dest.resolve("uid.dat"));
        Files.deleteIfExists(dest.resolve("session.lock"));
        World w = new WorldCreator(g.worldName).generator(new VoidGen()).generateStructures(false).createWorld();
        if (w == null) throw new IOException("Couldn't open the imported world.");
        quietWorld(w);
        org.bukkit.Location s = w.getSpawnLocation();
        int top = w.getHighestBlockYAt(s.getBlockX(), s.getBlockZ());
        g.spawn = new double[] {s.getBlockX() + 0.5, Math.max(top + 1, s.getY()), s.getBlockZ() + 0.5, 0, 0};
        maps.put(id, g);
        save();
        plugin.getLogger().info(authorName + " imported a world as a new " + game.name() + " map: " + name + " (" + id + ").");
        return g;
    }

    /** Day, no weather, no mobs: good for building and playing. */
    static void quietWorld(World w) {
        w.setGameRule(GameRule.DO_DAYLIGHT_CYCLE, false);
        w.setGameRule(GameRule.DO_WEATHER_CYCLE, false);
        w.setGameRule(GameRule.DO_MOB_SPAWNING, false);
        w.setGameRule(GameRule.DO_FIRE_TICK, false);
        w.setGameRule(GameRule.MOB_GRIEFING, false);
        w.setTime(6000);
        w.setStorm(false);
        w.setDifficulty(Difficulty.NORMAL);
        w.setAutoSave(true);
    }

    /** Deleting a map keeps its world: it moves to plugins/JaceWorlds/deleted-maps so it can be brought back. */
    boolean delete(GameMap g) {
        World w = Bukkit.getWorld(g.worldName);
        if (w != null) {
            for (Player p : w.getPlayers()) plugin.toLobby(p);
            if (!Bukkit.unloadWorld(w, true)) return false;
        }
        File from = folder(g.worldName);
        if (!from.getName().equals(g.worldName)) return false;   // never move anything but the map's own folder
        File to = new File(plugin.getDataFolder(), "deleted-maps/" + g.worldName + "-" + System.currentTimeMillis());
        try {
            if (from.exists()) {
                to.getParentFile().mkdirs();
                Files.move(from.toPath(), to.toPath());
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't move the world of map " + g.id, e);
            return false;
        }
        YamlConfiguration info = new YamlConfiguration();
        info.set("name", g.name);
        info.set("game", g.game);
        info.set("author", g.authorName);
        try { info.save(new File(to, "jace-map.yml")); } catch (IOException ignore) { }
        maps.remove(g.id);
        save();
        return true;
    }

    // ---------------------------------------------------------------- copies for games (Bedwars rounds)

    /** Makes a fresh copy of a map's world for one round of a game. Remove it with {@link #removeCopy}. */
    public World copyForGame(GameMap g, String copyName) {
        String name = COPY_PREFIX + copyName.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_]", "");
        World src = g.world();   // loads it if needed, so it's saved and its folder is known
        if (src != null) src.save();
        File fromDir = folder(g.worldName);
        if (!fromDir.isDirectory() || !fromDir.getName().equals(g.worldName)) {
            plugin.getLogger().warning("Couldn't find the folder of map " + g.id + " (looked at " + fromDir + ")");
            return null;
        }
        Path from = fromDir.toPath();
        Path to = new File(fromDir.getParentFile(), name).toPath();   // right next to it, so the server finds it
        try {
            if (Files.exists(to)) deleteTree(to);
            try (Stream<Path> files = Files.walk(from)) {
                for (Path f : (Iterable<Path>) files::iterator) {
                    String rel = from.relativize(f).toString();
                    // The world's own id: a copy needs a new one (Paper won't load two worlds with the same id).
                    // Only the blocks and entities. The rest (world id, weather, clocks...) the copy makes fresh:
                    // Paper won't load two worlds with the same id, and those files may be mid-save.
                    String top = rel.replace('\\', '/').split("/")[0];
                    if (!rel.isEmpty() && !List.of("region", "entities", "poi", "paper-world.yml").contains(top)) continue;
                    Path t = to.resolve(rel);
                    if (Files.isDirectory(f)) Files.createDirectories(t);
                    else Files.copy(f, t, StandardCopyOption.REPLACE_EXISTING);
                }
            }
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't copy map " + g.id + " for a game", e);
            return null;
        }
        farSight(name);
        World w = new WorldCreator(name).generator(new VoidGen()).generateStructures(false).createWorld();
        if (w != null) {
            quietWorld(w);
            w.setAutoSave(false);
            try { w.setViewDistance(sight(name) > 160 ? 12 : 10); } catch (Throwable ignore) { }
            plugin.getLogger().info("Game world " + name + ": " + sightInfo(w));
        }
        return w;
    }

    /**
     * Game maps are small, so players there see players, bots and mobs across the whole map (Survival keeps its
     * shorter lag-saving ranges). Spigot reads these per-world settings when the world is made; nothing is saved.
     */
    static final int SIGHT = 128;   // blocks: players and bots are shown this far away in game worlds
    static final int BEDWARS_SIGHT = 180;   // Bedwars maps are wider

    static int sight(String world) { return world.startsWith(COPY_PREFIX + "bw_") ? BEDWARS_SIGHT : SIGHT; }

    static void farSight(String world) {
        try {
            var c = Bukkit.spigot().getConfig();
            for (String key : new String[]{world, "minecraft:" + world}) {   // newer servers use the namespaced key
                String b = "world-settings." + key + ".entity-tracking-range.";
                for (String k : new String[]{"players", "animals", "monsters", "misc", "display", "other"}) c.set(b + k, sight(world));
            }
        } catch (Throwable ignore) { }
    }

    /** What the server really uses in a world: how far away players and mobs are shown. */
    static String sightInfo(World w) {
        String vd = "view distance " + w.getViewDistance();
        try {
            Object h = w.getClass().getMethod("getHandle").invoke(w);
            java.lang.reflect.Field f = null;
            for (Class<?> c = h.getClass(); c != null && f == null; c = c.getSuperclass()) {
                try { f = c.getDeclaredField("spigotConfig"); } catch (NoSuchFieldException ignore) { }
            }
            if (f == null) return vd + ", tracking unknown";
            f.setAccessible(true);
            Object sc = f.get(h);
            Object key = null; try { java.lang.reflect.Field wn = sc.getClass().getDeclaredField("worldName"); wn.setAccessible(true); key = wn.get(sc); } catch (Throwable ignore) { }
            return vd + " (config key " + key + ")" + ", players shown from " + sc.getClass().getField("playerTrackingRange").get(sc)
                    + " blocks, mobs/bots from " + sc.getClass().getField("monsterTrackingRange").get(sc) + " blocks";
        } catch (Throwable t) {
            return vd + ", tracking unknown (" + t.getClass().getSimpleName() + ")";
        }
    }

    /** Throws away a game copy made by {@link #copyForGame} (only jgame_ worlds; never a real map). */
    public void removeCopy(World w) {
        if (w == null || !w.getName().startsWith(COPY_PREFIX)) return;
        for (Player p : w.getPlayers()) plugin.toLobby(p);
        File folder = folder(w.getName());
        if (!folder.getName().equals(w.getName())) {   // safety: only ever delete the copy's own folder
            plugin.getLogger().warning("Not deleting " + folder + ": it isn't the folder of " + w.getName());
            Bukkit.unloadWorld(w, false);
            return;
        }
        Path dir = folder.toPath();
        if (!Bukkit.unloadWorld(w, false)) {
            plugin.getLogger().warning("Couldn't unload game copy " + w.getName());
            return;
        }
        try {
            deleteTree(dir);
        } catch (IOException e) {
            plugin.getLogger().log(Level.WARNING, "Couldn't remove game copy " + dir, e);
        }
    }

    private static void deleteTree(Path dir) throws IOException {
        if (!Files.exists(dir)) return;
        try (Stream<Path> files = Files.walk(dir)) {
            for (Path f : files.sorted(Comparator.reverseOrder()).toList()) Files.delete(f);
        }
    }

    /** Leftover game copies from a crash: removed when the server starts. */
    void cleanCopies() {
        for (File d : foldersStartingWith(COPY_PREFIX)) {
            if (Bukkit.getWorld(d.getName()) != null) continue;
            try { deleteTree(d.toPath()); } catch (IOException ignore) { }
        }
    }

    /** Unloads map worlds nobody has been in for 5 minutes, to save memory. */
    void unloadIdle() {
        long now = System.currentTimeMillis();
        for (World w : Bukkit.getWorlds()) {
            GameMap g = byWorld(w);
            if (g == null) continue;
            Game game = plugin.game(g.game);
            if (!w.getPlayers().isEmpty() || (game != null && game.busy(g))) {
                emptySince.remove(w.getName());
                continue;
            }
            long since = emptySince.computeIfAbsent(w.getName(), k -> now);
            if (now - since > 5 * 60_000L) {
                Bukkit.unloadWorld(w, true);
                emptySince.remove(w.getName());
            }
        }
    }
}
