package com.jace.worlds;

import com.jace.core.JaceCore;
import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * Jace Worlds: the lobby and its game selector, a separate inventory for each game,
 * the Map Maker (players make maps, the owner marks the good ones Jace Verified), and world tools (/jw).
 */
public final class JaceWorlds extends JavaPlugin implements Listener {
    private static JaceWorlds instance;
    private final Map<String, Game> games = new LinkedHashMap<>();
    private final Set<UUID> permits = new HashSet<>();
    private final Map<UUID, Location> leaving = new HashMap<>();
    private Maps maps;
    private Inventories inventories;
    private Lobby lobby;
    private MapMaker maker;
    private Events events;
    private Replays replays;
    Replays replays() { return replays; }
    Events events() { return events; }

    public static JaceWorlds get() { return instance; }
    public Maps maps() { return maps; }

    /** Sends a player the world upload link for a new map (set by Jace Realms, which runs the upload page). */
    public interface MapImporter { void link(Player p, Game game, String mapName); }
    public static MapImporter mapImporter;
    Inventories inventories() { return inventories; }
    Lobby lobby() { return lobby; }
    private Cosmetics cosmetics;
    /** Opens the store perks menu (/cosmetics): trails, pet, name color, lobby fly. */
    public void openCosmetics(Player p) { cosmetics.open(p); }

    private Leaderboards leaderboards;
    private Watchers watchers;
    Watchers watchers() { return watchers; }
    Leaderboards leaderboards() { return leaderboards; }
    MapMaker maker() { return maker; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        maps = new Maps(this);
        maps.load();
        maps.cleanCopies();
        inventories = new Inventories(this);
        lobby = new Lobby(this);
        getServer().getPluginManager().registerEvents(new Combat(), this);
        com.jace.core.Settings.watch((pl, o) -> { if (o.group().equals("Lobby")) lobby.applySettings(pl); });
        lobby.setUp();
        for (String w : getConfig().getStringList("load-on-start")) loadWorld(w);
        maker = new MapMaker(this);
        leaderboards = new Leaderboards(this);
        getServer().getPluginManager().registerEvents(new GamePause(this), this);
        watchers = new Watchers(this);
        getServer().getPluginManager().registerEvents(watchers, this);
        Bukkit.getScheduler().runTaskTimer(this, watchers::tick, 60L, 60L);
        register(new SurvivalGame(this));
        com.jace.core.web.Site.games = () -> {   // the games on the website
            List<com.jace.core.web.Site.Game> out = new java.util.ArrayList<>();
            for (Game g : games()) out.add(new com.jace.core.web.Site.Game(g.name(), Menus.categoryOf(g),
                    g.description().replaceAll("<[^>]+>", "").replace("\n", " ").trim(), g.playing()));
            return out;
        };
        var pm = getServer().getPluginManager();
        pm.registerEvents(this, this);
        pm.registerEvents(lobby, this);
        pm.registerEvents(maker, this);
        pm.registerEvents(new Menu.Clicks(), this);
        pm.registerEvents(new BotCommands(), this);
        pm.registerEvents(new SurvivalRespawn(this), this);
        replays = new Replays(this);
        pm.registerEvents(replays, this);
        JaceCore.get().registerCommands(this, List.of(replays.command()));
        events = new Events(this);
        pm.registerEvents(events, this);
        JaceCore.get().registerCommands(this, new Commands(this).all());
        cosmetics = new Cosmetics(this);
        pm.registerEvents(cosmetics, this);
        JaceCore.get().registerCommands(this, List.of(com.jace.core.commands.JCmd.of("cosmetics", "Trails, pets, name color and lobby fly")
                .aliases("perks", "trails", "pets").perm(null).players().run((s, a) -> cosmetics.open((Player) s))));
        for (String node : List.of("jaceworlds.verify", "jaceworlds.maps.unlimited")) JaceCore.addPermission(pm, node);
        JaceCore.get().webEditor().register(new WorldsPanel(this));
        Bukkit.getScheduler().runTaskTimer(this, maps::unloadIdle, 20 * 60, 20 * 60);
        // Players already online (after /reload) go to the lobby too.
        for (Player p : Bukkit.getOnlinePlayers()) if (sendOnJoin()) toLobby(p);
        getLogger().info("Jace Worlds is ready: lobby '" + lobby.worldName() + "', " + maps.all().size() + " maps.");
    }

    @Override
    public void onDisable() {
        if (leaderboards != null) leaderboards.removeSign();
        for (Player p : Bukkit.getOnlinePlayers()) maker.end(p);
        if (lobby != null) lobby.shutdown();
        if (cosmetics != null) cosmetics.shutdown();
        if (JaceCore.get() != null && JaceCore.get().webEditor() != null) JaceCore.get().webEditor().unregister("maps");
        maps.save();
    }

    // ---------------------------------------------------------------- games

    /** Adds a game to the lobby's game selector. */
    public void register(Game game) {
        games.put(game.id(), game);
    }

    /** Opens the lobby game selector. */
    public void openSelector(Player p) { Menus.selector(p); }

    public void unregister(String id) {
        games.remove(id);
    }

    public Game game(String id) {
        return games.get(id);
    }

    public List<Game> games() {
        return new ArrayList<>(games.values());
    }

    // ---------------------------------------------------------------- moving players around

    /** Teleports a player into a game world (map worlds can't be reached with /tpa, /home and so on). */
    public CompletableFuture<Boolean> send(Player p, Location to) {
        permits.add(p.getUniqueId());
        return p.teleportAsync(to).whenComplete((ok, err) -> permits.remove(p.getUniqueId()));
    }

    /** Quick Play: straight into a game, on a Jace Verified map if there is one. */
    public void quickPlay(Player p, Game g) {
        if (!g.usesMaps()) { g.join(p); return; }
        List<GameMap> list = maps.verified(g.id());
        if (list.isEmpty()) list = maps.community(g.id());
        GameMap pick = g.quickPick(list);
        if (pick == null) {
            Msg.error(p, "There are no " + g.name() + " maps yet. Make one with /map!");
            return;
        }
        Msg.send(p, "<green>Quick Play: <white><n></white> by <a>", Msg.p("n", pick.name), Msg.p("a", pick.authorName));
        maker.play(p, pick);
    }

    /** Quick Play from the game menu: a map that fits the mode, with or without bots. */
    public void quickPlay(Player p, Game g, PlayMode mode, BotLevel bots) {
        if (mode == null && bots == BotLevel.NONE) { quickPlay(p, g); return; }
        List<GameMap> list = maps.verified(g.id()).stream().filter(m -> mode == null || g.fits(m, mode)).toList();
        if (list.isEmpty()) list = maps.community(g.id()).stream().filter(m -> mode == null || g.fits(m, mode)).toList();
        GameMap pick = g.quickPick(list, mode, bots);
        if (pick == null) { GameFlow.noMaps(p, g); return; }
        Msg.send(p, "<green>Quick Play: <white><n></white> by <a>", Msg.p("n", pick.name), Msg.p("a", pick.authorName));
        maker.play(p, pick, mode, bots);
    }

    /** Plays a map the normal way (like clicking it in a menu). */
    public void playMap(Player p, GameMap map) {
        maker.play(p, map);
    }

    /** Back to the lobby (ends any game or map editing). */
    /** True while a player is trying out a map they were building (/map back takes them back). */
    public boolean tryingOut(Player p) {
        return maker.tryingOut(p);
    }

    public void toLobby(Player p) {
        if (maker.backFromTryOut(p)) return;   // trying out their own map: back to building instead
        maker.end(p);
        Location spawn = lobby.spawn();
        if (p.getWorld().equals(spawn.getWorld())) {
            p.teleportAsync(spawn);
            lobby.give(p);
        } else {
            p.teleportAsync(spawn);
        }
    }

    boolean sendOnJoin() {
        return getConfig().getBoolean("lobby.send-on-join", true);
    }

    // ---------------------------------------------------------------- world groups

    /** Which "inventory group" a world is in. Worlds in the same group share an inventory. */
    public String group(World w) {
        String n = w.getName();
        if (n.equals(lobby.worldName())) return "lobby";
        if (n.startsWith(Maps.PREFIX) || n.startsWith(Maps.COPY_PREFIX)) return "games";
        if (survivalWorlds().contains(n)) return "survival";
        return getConfig().getString("worlds." + n + ".group", n).toLowerCase(Locale.ROOT);
    }

    /**
     * Where a world is, for things like game-specific tips: "lobby", "survival", the id of the game being played
     * there (e.g. "bedwars", "skywars"), or the world's group for anything else.
     */
    public String place(World w) {
        String n = w.getName();
        if (n.equals(lobby.worldName())) return "lobby";
        if (n.startsWith(Maps.COPY_PREFIX)) {
            // Copies are named jgame_<game>_<map id>_<number>; the map knows its game.
            String[] parts = n.substring(Maps.COPY_PREFIX.length()).split("_");
            if (parts.length >= 2) {
                GameMap m = maps.get(parts[parts.length - 2]);
                if (m != null) return m.game();
            }
            return "games";
        }
        if (n.startsWith(Maps.PREFIX)) {
            GameMap m = maps.byWorld(w);
            return m != null ? m.game() : "games";
        }
        return group(w);
    }

    /** Lobby and game inventories aren't kept: games hand out their own items. */
    static boolean kept(String group) {
        return !group.equals("lobby") && !group.equals("games");
    }

    List<String> survivalWorlds() {
        return getConfig().getStringList("survival.worlds");
    }

    boolean isGameWorld(World w) {
        return w.getName().startsWith(Maps.PREFIX) || w.getName().startsWith(Maps.COPY_PREFIX);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Location to = e.getTo();
        if (to.getWorld() == null || to.getWorld().equals(e.getFrom().getWorld())) return;
        Player p = e.getPlayer();
        // Game worlds only through the game menus (no /tpa or /home into someone's Bedwars round).
        if (isGameWorld(to.getWorld()) && !permits.contains(p.getUniqueId()) && !p.hasPermission("jaceworlds.admin")) {
            e.setCancelled(true);
            Msg.error(p, "Join games and maps from the game menu (/games).");
            return;
        }
        p.closeInventory();
        leaving.put(p.getUniqueId(), e.getFrom().clone());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        Location last = leaving.remove(p.getUniqueId());
        maker.leftWorld(p, e.getFrom());
        if (e.getFrom().getName().equals(lobby.worldName())) lobby.left(p);
        String from = group(e.getFrom()), to = group(p.getWorld());
        if (!from.equals(to)) {
            if (kept(from) && !inventories.save(p, from, last)) {
                // Never empty someone whose stuff didn't save: they keep it and staff get told.
                Msg.error(p, "Your inventory couldn't be saved, so you kept it. Tell staff!");
                getLogger().severe("Left " + p.getName() + "'s " + from + " inventory on them because it couldn't be saved.");
                applyRules(p);
                return;
            }
            boolean had;
            try {
                had = kept(to) && inventories.load(p, to);
            } catch (IllegalStateException damaged) {
                Msg.error(p, "Your saved " + to + " inventory file is damaged. Tell staff! (Nothing was deleted.)");
                getLogger().severe(p.getName() + "'s inventory file is damaged; restore it from plugins/JaceWorlds/players/" + p.getUniqueId() + ".yml.bak");
                had = false;
            }
            if (!had) {
                Inventories.clear(p);
                if (kept(to)) p.setGameMode(Bukkit.getDefaultGameMode());
            }
        }
        applyRules(p);
    }

    /** Gamemode and lobby items for the world the player is in now. */
    void applyRules(Player p) {
        World w = p.getWorld();
        if (watchers != null && watchers.isWatching(p)) { p.setGameMode(GameMode.SPECTATOR); return; }   // spectate lasts until /spectate stop
        if (w.getName().equals(lobby.worldName())) {
            // Everyone (staff too) arrives in Adventure, so Creative from a realm or build world doesn't carry over.
            // Staff can still switch to Creative here afterwards (this only runs on arriving or joining).
            p.setGameMode(GameMode.ADVENTURE);
            lobby.give(p);
            return;
        }
        String gm = getConfig().getString("worlds." + w.getName() + ".gamemode", "");
        if (!gm.isEmpty()) {
            try { p.setGameMode(GameMode.valueOf(gm.toUpperCase(Locale.ROOT))); } catch (IllegalArgumentException ignore) { }
        }
        if (isGameWorld(w) && !maker.inSession(p)) p.setGameMode(GameMode.ADVENTURE);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // A little later, so Jace Teleport / Jace Kits finish their first-join work in Survival first.
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            if (sendOnJoin() || isGameWorld(p.getWorld())) {
                toLobby(p);
                Bukkit.getScheduler().runTaskLater(this, () -> { if (p.isOnline() && lobby.in(p)) lobby.welcome(p); }, 15L);
            } else applyRules(p);
            Welcome.checkReset(p);
            if (!Welcome.seen(p)) Welcome.firstJoin(p);
        }, 3L);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        maker.end(e.getPlayer());
        lobby.quit(e.getPlayer());
        leaving.remove(e.getPlayer().getUniqueId());
    }

    /** Where Survival players go: where they left it, else the Survival spawn. */
    Location survivalSpot(Player p) {
        Location last = inventories.last(p, "survival");
        if (last != null) return last;
        var tp = Bukkit.getPluginManager().getPlugin("JaceTeleport");
        if (tp != null && tp.isEnabled()) {
            try {
                if (tp instanceof com.jace.teleport.JaceTeleport t && t.locations().hasCustomSpawn()) return t.locations().spawn();
            } catch (Throwable ignore) { }  // older or missing JaceTeleport: fall back to the world spawn
        }
        World w = Bukkit.getWorld(survivalWorlds().isEmpty() ? "world" : survivalWorlds().get(0));
        if (w == null) w = Bukkit.getWorlds().get(0);
        return w.getSpawnLocation().add(0.5, 0, 0.5);
    }

    /** Loads a world folder (made with /jw create, or copied in). Null if there's no such folder. */
    World loadWorld(String name) {
        World w = Bukkit.getWorld(name);
        if (w != null) return w;
        if (!Maps.folder(name).isDirectory()) return null;
        org.bukkit.WorldCreator wc = new org.bukkit.WorldCreator(name);
        String gen = getConfig().getString("worlds." + name + ".generator", "normal");
        if (gen.equals("void")) wc.generator(new VoidGen());
        else if (gen.equals("flat")) wc.type(org.bukkit.WorldType.FLAT);
        return wc.createWorld();
    }

    static Material material(String name, Material fallback) {
        Material m = name == null ? null : Material.matchMaterial(name);
        return m == null ? fallback : m;
    }
}
