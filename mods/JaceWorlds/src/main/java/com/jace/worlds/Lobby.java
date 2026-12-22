package com.jace.worlds;

import com.jace.core.Msg;
import io.papermc.paper.scoreboard.numbers.NumberFormat;
import java.time.Duration;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.event.player.PlayerToggleFlightEvent;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** The lobby world: where players pick a game. Safe (no damage, no hunger, no building) and items can't be lost. */
final class Lobby implements Listener {
    private final JaceWorlds plugin;
    final NamespacedKey itemKey;

    private final LobbyHub hub;
    private final Map<UUID, Long> toggled = new HashMap<>();
    private final Map<UUID, Scoreboard> sidebars = new HashMap<>();

    Lobby(JaceWorlds plugin) {
        this.plugin = plugin;
        this.itemKey = new NamespacedKey(plugin, "item");
        this.hub = new LobbyHub(plugin);
    }

    String worldName() {
        return plugin.getConfig().getString("lobby.world", "lobby");
    }

    World world() {
        World w = Bukkit.getWorld(worldName());
        if (w != null) return w;
        w = new WorldCreator(worldName()).generator(new VoidGen()).generateStructures(false).createWorld();
        if (w != null) Maps.quietWorld(w);
        return w;
    }

    /** Makes the lobby world the first time and (re)builds the hub when it's an older version. */
    void setUp() {
        World w = world();
        if (w == null) {
            plugin.getLogger().severe("Couldn't make the lobby world " + worldName());
            return;
        }
        w.setTime(6000);
        w.setStorm(false);
        hub.buildIfNeeded(w);
        Bukkit.getPluginManager().registerEvents(hub, plugin);
        // A moment later, so games from other plugins are registered first (and it updates itself when games change).
        Bukkit.getScheduler().runTaskLater(plugin, hub::refresh, 40L);
        Bukkit.getScheduler().runTaskTimer(plugin, hub::tick, 50L, 10L);
        Bukkit.getScheduler().runTaskTimer(plugin, this::updateSidebars, 60L, 20L);
    }

    private java.io.File backups() {
        return new java.io.File(plugin.getDataFolder(), "lobby-backups");
    }

    /** Saves everything within the hub area (blocks and entities) so /jw lobbyundo can put it back. Returns the file, or null. */
    java.io.File backup() {
        World w = world();
        if (w == null) return null;
        try {
            var sm = Bukkit.getStructureManager();
            var st = sm.createStructure();
            st.fill(new Location(w, -40, 46, -40), new Location(w, 40, 82, 40), false);
            backups().mkdirs();
            java.io.File f = new java.io.File(backups(), "lobby-" + new java.text.SimpleDateFormat("yyyy-MM-dd_HH-mm-ss").format(new java.util.Date()) + ".nbt");
            sm.saveStructure(f, st);
            return f;
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't back up the lobby: " + e);
            return null;
        }
    }

    /** Puts the newest lobby backup back. */
    String undo() {
        World w = world();
        java.io.File[] files = backups().listFiles((d, n) -> n.endsWith(".nbt"));
        if (w == null || files == null || files.length == 0) return null;
        java.util.Arrays.sort(files);
        java.io.File f = files[files.length - 1];
        try {
            var st = Bukkit.getStructureManager().loadStructure(f);
            st.place(new Location(w, -40, 46, -40), false, org.bukkit.block.structure.StructureRotation.NONE, org.bukkit.block.structure.Mirror.NONE, 0, 1f, new java.util.Random());
            String before = plugin.getConfig().getString("lobby.previous-style");
            if (before != null) { plugin.getConfig().set("lobby.style", before); plugin.saveConfig(); }
            hub.refresh();
            return f.getName();
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't restore the lobby: " + e);
            return null;
        }
    }

    /** /jw rebuildlobby <style> confirm: backs up, then builds the hub again from scratch. */
    String rebuild(String style) {
        World w = world();
        if (w == null) return null;
        java.io.File saved = backup();
        if (saved == null) return null;
        plugin.getConfig().set("lobby.previous-style", hub.style());
        plugin.getConfig().set("lobby.style", style);
        hub.build(w, style);
        plugin.getConfig().set("lobby.hub-version", LobbyHub.VERSION);
        plugin.saveConfig();
        hub.refresh();
        for (Player p : w.getPlayers()) p.teleportAsync(spawn());
        return saved.getName();
    }

    void shutdown() {
        hub.shutdown();
        for (Player p : Bukkit.getOnlinePlayers()) if (sidebars.containsKey(p.getUniqueId())) left(p);
    }

    Location spawn() {
        List<Double> s = plugin.getConfig().getDoubleList("lobby.spawn");
        if (s.size() == 5) return new Location(world(), s.get(0), s.get(1), s.get(2), s.get(3).floatValue(), s.get(4).floatValue());
        return new Location(world(), 0.5, 65, 9.5, 180, 0);
    }

    void setSpawn(Location l) {
        plugin.getConfig().set("lobby.spawn", List.of(l.getX(), l.getY(), l.getZ(), (double) l.getYaw(), (double) l.getPitch()));
        plugin.saveConfig();
    }

    boolean in(Player p) {
        return p.getWorld().getName().equals(worldName());
    }

    // ---------------------------------------------------------------- items

    private ItemStack tagged(ItemStack it, String id) {
        it.editMeta(m -> m.getPersistentDataContainer().set(itemKey, PersistentDataType.STRING, id));
        return it;
    }

    String idOf(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(itemKey, PersistentDataType.STRING);
    }

    /** The lobby hotbar: game selector, Quick Play, leaderboards, settings. */
    void give(Player p) {
        var inv = p.getInventory();
        inv.clear();
        // Looks like a compass but isn't one: a real compass is WorldEdit's teleport tool for staff ("No free spot ahead of you").
        ItemStack games = Menu.item(Material.PAPER, "<gradient:#3fbf6f:#5b9cf0><bold>Games</bold></gradient> <gray>(right-click)", "<gray>Pick a game to play.");
        games.editMeta(meta -> meta.setItemModel(org.bukkit.NamespacedKey.minecraft("compass")));
        inv.setItem(4, tagged(games, "games"));
        inv.setItem(0, tagged(Menu.item(Material.NETHER_STAR, "<aqua><bold>Quick Play</bold></aqua> <gray>(right-click)",
                "<gray>Jump straight into the", "<gray>most popular game right now."), "quick"));
        // Paper that looks like a golden helmet: a real helmet goes on your head when you right-click it.
        ItemStack leaders = Menu.item(Material.PAPER, "<gold><bold>Leaderboards</bold></gold> <gray>(right-click)", "<gray>Top players in every game.");
        leaders.editMeta(meta -> meta.setItemModel(org.bukkit.NamespacedKey.minecraft("golden_helmet")));
        inv.setItem(2, tagged(leaders, "leaders"));
        inv.setItem(6, visibilityItem(com.jace.core.Settings.get(p, "lobby_players")));
        inv.setItem(8, tagged(Menu.item(Material.COMPARATOR, "<white><bold>Settings</bold> <gray>(right-click)",
                "<gray>Tips, chat, lobby, friends", "<gray>and lots more."), "settings"));
        // No Map Maker item: new maps start from the New map button in a game's map list (or /map, or the lobby stand).
        inv.setHeldItemSlot(4);
        arrive(p);
    }

    private ItemStack visibilityItem(String mode) {
        return tagged(Menu.item(switch (mode) { case "nobody" -> Material.GRAY_DYE; case "friends" -> Material.ORANGE_DYE; default -> Material.LIME_DYE; },
                switch (mode) {
                    case "nobody" -> "<gray><bold>Players: Hidden</bold> <dark_gray>(right-click)";
                    case "friends" -> "<gold><bold>Players: Friends only</bold> <gray>(right-click)";
                    default -> "<green><bold>Players: Everyone</bold> <gray>(right-click)";
                },
                "<gray>Who you can see", "<gray>in the lobby."), "players");
    }

    /** Can viewer see other in the lobby? Staff are always seen. */
    private boolean sees(Player viewer, Player other) {
        if (staff(other)) return true;
        return switch (com.jace.core.Settings.get(viewer, "lobby_players")) {
            case "nobody" -> false;
            case "friends" -> com.jace.core.Hooks.friends.friends(viewer.getUniqueId(), other.getUniqueId());
            default -> true;
        };
    }

    /** Puts the lobby-only settings into effect: who you see, double jump, speed, time of day. */
    void applySettings(Player p) {
        if (!in(p)) return;
        for (Player o : world().getPlayers()) {
            if (o == p) continue;
            if (sees(p, o)) p.showPlayer(plugin, o); else p.hidePlayer(plugin, o);
            if (sees(o, p)) o.showPlayer(plugin, p); else o.hidePlayer(plugin, p);
        }
        boolean jump = com.jace.core.Settings.on(p, "double_jump");
        if (p.getGameMode() == GameMode.ADVENTURE || p.getGameMode() == GameMode.SURVIVAL) {
            if (flyOn(p)) p.setAllowFlight(true);
            else if (!jump) { p.setFlying(false); p.setAllowFlight(false); } else { p.setFlying(false); p.setAllowFlight(true); }
        }
        if (com.jace.core.Settings.on(p, "lobby_speed"))
            p.addPotionEffect(new org.bukkit.potion.PotionEffect(org.bukkit.potion.PotionEffectType.SPEED, org.bukkit.potion.PotionEffect.INFINITE_DURATION, 1, false, false, false));
        else if (p.getPotionEffect(org.bukkit.potion.PotionEffectType.SPEED) != null
                && p.getPotionEffect(org.bukkit.potion.PotionEffectType.SPEED).isInfinite()) p.removePotionEffect(org.bukkit.potion.PotionEffectType.SPEED);
        switch (com.jace.core.Settings.get(p, "lobby_time")) {
            case "sunset" -> p.setPlayerTime(12500, false);
            case "night" -> p.setPlayerTime(18000, false);
            default -> p.resetPlayerTime();
        }
        p.getInventory().setItem(6, visibilityItem(com.jace.core.Settings.get(p, "lobby_players")));
    }

    // ---------------------------------------------------------------- lobby feel

    /** In the lobby now: double jump, sidebar, hidden players. */
    private void arrive(Player p) {
        if ((p.getGameMode() == GameMode.ADVENTURE || p.getGameMode() == GameMode.SURVIVAL) && com.jace.core.Settings.on(p, "double_jump")) p.setAllowFlight(true);
        if (!sidebars.containsKey(p.getUniqueId()) && (p.getScoreboard() == Bukkit.getScoreboardManager().getMainScoreboard())) {
            Scoreboard b = Bukkit.getScoreboardManager().getNewScoreboard();
            Objective o = b.registerNewObjective("jace", Criteria.DUMMY, com.jace.core.Sidebar.title("JACE SERVER", "#3fbf6f", "#5b9cf0", List.of(p)));
            o.setDisplaySlot(DisplaySlot.SIDEBAR);
            o.numberFormat(NumberFormat.blank());
            sidebars.put(p.getUniqueId(), b);
            p.setScoreboard(b);
            sidebar(p, b);
        }
        applySettings(p);
    }

    /** Left the lobby (or the server): back to normal. */
    void left(Player p) {
        Scoreboard b = sidebars.remove(p.getUniqueId());
        if (b != null && p.getScoreboard() == b) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (p.getGameMode() == GameMode.ADVENTURE || p.getGameMode() == GameMode.SURVIVAL) {
            p.setFlying(false);
            p.setAllowFlight(false);
        }
        p.resetPlayerTime();
        org.bukkit.potion.PotionEffect sp = p.getPotionEffect(org.bukkit.potion.PotionEffectType.SPEED);
        if (sp != null && sp.isInfinite()) p.removePotionEffect(org.bukkit.potion.PotionEffectType.SPEED);
        for (Player o : Bukkit.getOnlinePlayers()) {
            if (o == p) continue;
            o.showPlayer(plugin, p);
            p.showPlayer(plugin, o);
        }
    }

    void quit(Player p) {
        left(p);
        toggled.remove(p.getUniqueId());
    }

    private static boolean staff(Player p) {
        return p.hasPermission("jaceworlds.admin");
    }

    /** The welcome when someone joins the server. */
    void welcome(Player p) {
        p.showTitle(Title.title(Msg.parse("<gradient:#3fbf6f:#5b9cf0><bold>JACE SERVER</bold></gradient>"),
                Msg.parse("<gray>Welcome, <white>" + p.getName() + "</white>!"),
                Title.Times.times(Duration.ofMillis(400), Duration.ofMillis(2600), Duration.ofMillis(800))));
        p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.4f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || !in(p)) return;
            Msg.raw(p, "");
            Msg.raw(p, "<gradient:#3fbf6f:#5b9cf0><bold>  JACE SERVER</bold></gradient>");
            Msg.raw(p, "<gray>  Right-click the <white>compass</white> or a <white>game stand</white> to play.");
            Msg.raw(p, "<gray>  <white>Double jump</white> with space. Build your own maps with <white>/map</white>.");
            Msg.raw(p, "");
        }, 30L);
    }

    private void updateSidebars() {
        for (Map.Entry<UUID, Scoreboard> en : new ArrayList<>(sidebars.entrySet())) {
            Player p = Bukkit.getPlayer(en.getKey());
            if (p == null || !in(p)) { sidebars.remove(en.getKey()); continue; }
            sidebar(p, en.getValue());
        }
    }

    private void sidebar(Player p, Scoreboard b) {
        Objective o = b.getObjective("jace");
        if (o == null) return;
        int inGames = 0;
        for (Game g : plugin.games()) inGames += g.playing();
        String date = LocalDate.now().format(DateTimeFormatter.ofPattern("MM/dd/yy"));
        List<String> lines = List.of(
                "<dark_gray>" + date + "  Lobby",
                " ",
                "<white>Player: <green>" + p.getName(),
                "<white>Online: <green>" + Bukkit.getOnlinePlayers().size(),
                "  ",
                "<white>In games: <green>" + inGames,
                "<white>Games: <green>" + plugin.games().size(),
                "   ",
                "<gray>Play: <yellow>" + plugin.getConfig().getString("lobby.address", "mcplay.jace.company"),
                com.jace.core.web.Site.shortUrl() == null ? "    " : "<gray>Web: <aqua>" + com.jace.core.web.Site.shortUrl());
        com.jace.core.Sidebar.set(o, lines);
    }

    /** Store perk (VIP and higher): real flying in the lobby instead of double jump, if they turned it on. */
    static boolean flyOn(Player p) {
        return p.hasPermission("jaceworlds.lobby.fly") && com.jace.core.Settings.on(p, "lobby_fly");
    }

    @EventHandler(ignoreCancelled = true)
    public void onDoubleJump(PlayerToggleFlightEvent e) {
        Player p = e.getPlayer();
        if (!e.isFlying() || !in(p) || (p.getGameMode() != GameMode.ADVENTURE && p.getGameMode() != GameMode.SURVIVAL)) return;
        if (flyOn(p)) return;
        e.setCancelled(true);
        p.setFlying(false);
        p.setAllowFlight(false);
        p.setVelocity(p.getLocation().getDirection().setY(0).normalize().multiply(1.1).setY(0.85));
        p.playSound(p.getLocation(), Sound.ENTITY_BREEZE_JUMP, 0.6f, 1.2f);
        p.getWorld().spawnParticle(Particle.CLOUD, p.getLocation(), 8, 0.3, 0.05, 0.3, 0.02);
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL) return;
        String id = idOf(e.getItem());
        if (id == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (id.equals("games")) Menus.selector(p);
        else if (id.equals("maker")) Menus.maker(p);
        else if (id.equals("leaders")) plugin.leaderboards().open(p, null);
        else if (id.equals("quick")) quickPlay(p);
        else if (id.equals("players")) togglePlayers(p);
        else if (id.equals("settings")) com.jace.core.Settings.open(p, "Lobby");
    }

    /** Quick Play from the hotbar: the game with the most players right now (Bedwars if nobody's playing). */
    private void quickPlay(Player p) {
        Game best = null;
        for (Game g : plugin.games()) {
            if (g.id().equals("survival")) continue;
            if (best == null || g.playing() > best.playing() || (g.playing() == best.playing() && g.id().equals("bedwars"))) best = g;
        }
        if (best == null) { Menus.selector(p); return; }
        plugin.quickPlay(p, best);
    }

    private void togglePlayers(Player p) {
        long now = System.currentTimeMillis();
        Long last = toggled.get(p.getUniqueId());
        if (last != null && now - last < 1500) {
            Msg.error(p, "Wait a moment before switching again.");
            return;
        }
        toggled.put(p.getUniqueId(), now);
        String next = switch (com.jace.core.Settings.get(p, "lobby_players")) { case "everyone" -> "friends"; case "friends" -> "nobody"; default -> "everyone"; };
        com.jace.core.Settings.set(p, "lobby_players", next);   // the settings watcher applies it
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, next.equals("nobody") ? 0.8f : 1.4f);
        Msg.send(p, "<gray>In the lobby you now see <white>" + com.jace.core.Settings.nice(next).toLowerCase() + "</white>.");
    }

    // ---------------------------------------------------------------- keeping the lobby safe

    @EventHandler(priority = EventPriority.LOW)
    public void onBlockUse(PlayerInteractEvent e) {
        // No flipping trapdoors, trampling flowers or opening anything in the lobby.
        if (e.getClickedBlock() != null && in(e.getPlayer()) && !builder(e.getPlayer())
                && (e.getAction() == Action.PHYSICAL || e.getAction() == Action.RIGHT_CLICK_BLOCK)) e.setUseInteractedBlock(org.bukkit.event.Event.Result.DENY);
    }

    private boolean builder(Player p) {
        return p.hasPermission("jaceworlds.build") && p.getGameMode() == GameMode.CREATIVE;
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p && in(p)) {
            e.setCancelled(true);
            if (e.getCause() == EntityDamageEvent.DamageCause.VOID) p.teleportAsync(spawn());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && in(p)) e.setCancelled(true);
    }

    private final java.util.Map<java.util.UUID, Long> toldNoBuild = new java.util.HashMap<>();

    /** Tells creative players why the lobby won't let them take blocks or build (once every 10 seconds). */
    private void noBuild(Player p) {
        long now = System.currentTimeMillis();
        Long last = toldNoBuild.get(p.getUniqueId());
        if (last != null && now - last < 10_000) return;
        toldNoBuild.put(p.getUniqueId(), now);
        Msg.error(p, "Only builders can take blocks or build in the lobby (needs the Builder rank / jaceworlds.build).");
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (in(e.getPlayer()) && !builder(e.getPlayer())) { e.setCancelled(true); if (e.getPlayer().getGameMode() == GameMode.CREATIVE) noBuild(e.getPlayer()); }
    }

    @EventHandler(ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (in(e.getPlayer()) && !builder(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (in(e.getPlayer()) && !builder(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && in(p) && !builder(p)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (in(e.getPlayer()) && !builder(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && in(p) && !builder(p) && !(e.getInventory().getHolder() instanceof Menu)) {
            e.setCancelled(true);
            if (p.getGameMode() == GameMode.CREATIVE) noBuild(p);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (!in(p)) return;
        if (e.getTo().getY() < 0) { p.teleportAsync(spawn()); return; }
        // Landed: double jump is ready again.
        if (!p.getAllowFlight() && com.jace.core.Settings.on(p, "double_jump") && (p.getGameMode() == GameMode.ADVENTURE || p.getGameMode() == GameMode.SURVIVAL)
                && !e.getTo().clone().subtract(0, 0.1, 0).getBlock().isPassable()) p.setAllowFlight(true);
    }
}
