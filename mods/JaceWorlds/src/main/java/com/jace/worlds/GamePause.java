package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerToggleSneakEvent;
import org.bukkit.event.player.PlayerSwapHandItemsEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;

/**
 * Pausing a game everyone in it agrees to (/gamecon). While paused nothing in the game moves on, nobody can be hurt
 * and nothing can be built or broken. Players may leave and come back (for up to {@link #KEEP_HOURS} hours): they
 * land back in the map with a Resume button. When everyone has voted to resume, everyone goes back to exactly where
 * they were, with the same items and health.
 * <p>
 * Anywhere else (the lobby, Parkour, Dropper, Survival...) /pause pauses just you: you stay where you are, nothing
 * can hurt you and you can't move, and a game's clock (Parkour, Dropper) stops until you go on (sneak or /pause).
 */
public final class GamePause implements Listener {

    /** A game round that can be paused. */
    public interface Host {
        /** Shown in menus, e.g. "Bedwars on Jace Frost". */
        String title();
        World world();
        /** The real players still in the game (not bots, not people who are out). */
        Collection<UUID> members();
        /** Stop (true) or restart (false) the game's clocks, generators and bots. */
        void setFrozen(boolean frozen);
        /** A player gives up their spot: take them out of the game for real. */
        void forfeit(Player p);
        /** Nobody came back in time: end the game. */
        void abandon();
    }

    public static final int KEEP_HOURS = 2;
    private static final long VOTE_MS = 60_000;

    private record Snapshot(Location at, ItemStack[] contents, double health, int food, float saturation, int level, float exp,
                            GameMode mode, Collection<PotionEffect> effects, boolean flying) { }

    private static final class State {
        boolean paused;
        long pausedAt;
        final Map<UUID, Snapshot> saved = new HashMap<>();
        final Set<UUID> votes = new LinkedHashSet<>();
        long voteStarted;
        boolean resuming;   // the 3-2-1 before going on
    }

    private static GamePause instance;
    private final JaceWorlds plugin;
    private final NamespacedKey key;
    private final Map<Host, State> hosts = new HashMap<>();

    /** A player paused on their own. */
    private record Solo(Location at, boolean allowFlight, boolean flying, Game game) { }
    private final Map<UUID, Solo> solo = new HashMap<>();
    private final Map<UUID, Long> lastHurt = new HashMap<>();
    private static final long HURT_MS = 10_000;

    GamePause(JaceWorlds plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "pause");
        instance = this;
        Bukkit.getScheduler().runTaskTimer(plugin, this::second, 20L, 20L);
    }

    // ---------------------------------------------------------------- what games call

    /** A round started playing: it can be paused from now on. */
    public static void register(Host h) { if (instance != null) instance.hosts.putIfAbsent(h, new State()); }

    /** A round ended. */
    public static void unregister(Host h) { if (instance != null) instance.hosts.remove(h); }

    /** Whether the game is paused right now (games skip their clock while it is). */
    public static boolean paused(Host h) {
        if (instance == null) return false;
        State s = instance.hosts.get(h);
        return s != null && s.paused;
    }

    /**
     * A player is leaving the game's world or the server. Returns true if the game is paused, so their spot is kept
     * (the game must NOT take them out).
     */
    public static boolean keepSpot(Host h, Player p) {
        return paused(h) && h.members().contains(p.getUniqueId());
    }

    /** The game a player belongs to, if any. */
    static Host hostOf(UUID id) {
        if (instance == null) return null;
        for (Host h : instance.hosts.keySet()) if (h.members().contains(id)) return h;
        return null;
    }

    // ---------------------------------------------------------------- voting

    static void vote(Player p) {
        Host h = hostOf(p.getUniqueId());
        if (h == null || instance == null) { Msg.error(p, "You're not in a game that can be paused."); return; }
        State s = instance.hosts.get(h);
        if (s.resuming) return;
        if (!s.votes.contains(p.getUniqueId())) {
            if (s.votes.isEmpty()) s.voteStarted = System.currentTimeMillis();
            s.votes.add(p.getUniqueId());
            instance.tellAll(h, "<yellow>" + p.getName() + " <gray>votes to <white>" + (s.paused ? "resume" : "pause") + "</white> ("
                    + s.votes.size() + "/" + h.members().size() + "). <gray>Vote with <white>/gamecon</white>.");
        }
        instance.check(h, s);
    }

    static void unvote(Player p) {
        Host h = hostOf(p.getUniqueId());
        if (h == null || instance == null) return;
        State s = instance.hosts.get(h);
        if (s.votes.remove(p.getUniqueId())) instance.tellAll(h, "<gray>" + p.getName() + " took back their vote.");
    }

    private void check(Host h, State s) {
        Collection<UUID> members = h.members();
        if (members.isEmpty() || !s.votes.containsAll(members)) return;
        if (!s.paused) pause(h, s);
        else {
            // Everyone has to be back in the map to go on.
            List<String> away = new ArrayList<>();
            for (UUID id : members) {
                Player p = Bukkit.getPlayer(id);
                if (p == null || !p.getWorld().equals(h.world())) away.add(p == null ? Bukkit.getOfflinePlayer(id).getName() : p.getName());
            }
            if (!away.isEmpty()) { tellAll(h, "<yellow>Everyone voted to resume! Waiting for <white>" + String.join(", ", away) + "</white> to come back."); return; }
            resume(h, s);
        }
    }

    private void pause(Host h, State s) {
        s.paused = true;
        s.pausedAt = System.currentTimeMillis();
        s.votes.clear();
        h.setFrozen(true);
        for (UUID id : h.members()) {
            Player p = Bukkit.getPlayer(id);
            if (p == null || !p.getWorld().equals(h.world())) continue;
            s.saved.put(id, new Snapshot(p.getLocation().clone(), cloneAll(p.getInventory().getContents()), p.getHealth(), p.getFoodLevel(),
                    p.getSaturation(), p.getLevel(), p.getExp(), p.getGameMode(), new ArrayList<>(p.getActivePotionEffects()), p.isFlying()));
            pausedLook(p);
        }
        for (Player p : h.world().getPlayers()) {
            p.showTitle(Title.title(Msg.parse("<yellow><bold>GAME PAUSED"), Msg.parse("<gray>Leave if you need to. You have " + KEEP_HOURS + " hours to come back.")));
            p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.7f);
        }
        tellAll(h, "<yellow><bold>Game paused.</bold> <gray>Everyone must vote <white>Resume</white> to go on (/gamecon).");
    }

    /** While paused: no items from the game in hand, just the pause buttons. */
    private void pausedLook(Player p) {
        p.getInventory().clear();
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
        p.setGameMode(GameMode.ADVENTURE);
        p.setAllowFlight(true);
        p.getInventory().setItem(3, tagged(Menu.item(Material.LIME_DYE, "<green><bold>Resume <gray>(right-click)", "<gray>Vote to go on with the game."), "resume"));
        p.getInventory().setItem(5, tagged(Menu.item(Material.CLOCK, "<yellow><bold>Game controls <gray>(right-click)", "<gray>Who has voted, and more."), "menu"));
        p.getInventory().setItem(8, tagged(Menu.item(Material.RED_BED, "<red><bold>Leave for now <gray>(right-click)", "<gray>Your spot is kept for " + KEEP_HOURS + " hours."), "away"));
        p.getInventory().setHeldItemSlot(3);
    }

    private void resume(Host h, State s) {
        s.resuming = true;
        s.votes.clear();
        for (int i = 3; i >= 1; i--) {
            int n = i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                for (Player p : h.world().getPlayers()) {
                    p.showTitle(Title.title(Msg.parse("<green><bold>" + n), Msg.parse("<gray>Resuming...")));
                    p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1f);
                }
            }, (3 - i) * 20L);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!hosts.containsKey(h)) return;
            for (UUID id : h.members()) {
                Player p = Bukkit.getPlayer(id);
                Snapshot snap = s.saved.get(id);
                if (p == null || snap == null) continue;
                if (snap.mode() == GameMode.SPECTATOR) { p.setGameMode(GameMode.SPECTATOR); p.getInventory().clear(); p.teleportAsync(snap.at()); continue; }   // was respawning: the game carries on with them
                p.getInventory().setContents(snap.contents());
                p.setGameMode(snap.mode());
                p.setAllowFlight(snap.mode() == GameMode.CREATIVE || snap.mode() == GameMode.SPECTATOR || snap.flying());
                p.setHealth(Math.min(snap.health(), p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH) == null ? 20 : p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));
                p.setFoodLevel(snap.food());
                p.setSaturation(snap.saturation());
                p.setLevel(snap.level());
                p.setExp(snap.exp());
                p.setFallDistance(0);
                for (PotionEffect e : snap.effects()) p.addPotionEffect(e);
                p.teleportAsync(snap.at());
                p.showTitle(Title.title(Msg.parse("<green><bold>GO!"), Msg.parse("<gray>The game is back on.")));
            }
            s.saved.clear();
            s.paused = false;
            s.resuming = false;
            h.setFrozen(false);
            tellAll(h, "<green><bold>The game is back on!");
        }, 60L);
    }

    private void second() {
        long now = System.currentTimeMillis();
        for (UUID id : solo.keySet()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) p.sendActionBar(Msg.parse("<yellow><bold>Paused</bold> <dark_gray>| <gray>Sneak or <white>/pause</white> to go on"));
        }
        for (var e : new ArrayList<>(hosts.entrySet())) {
            Host h = e.getKey();
            State s = e.getValue();
            if (!s.votes.isEmpty() && now - s.voteStarted > VOTE_MS && !s.resuming) {
                s.votes.clear();
                tellAll(h, "<gray>Not everyone voted in time, so the game " + (s.paused ? "stays paused." : "goes on."));
            }
            if (s.paused) {
                s.votes.removeIf(id -> !h.members().contains(id));
                if (now - s.pausedAt > KEEP_HOURS * 3_600_000L) {
                    hosts.remove(h);
                    tellAll(h, "<red>The game was paused for over " + KEEP_HOURS + " hours, so it ended.");
                    h.abandon();
                    continue;
                }
                for (Player p : h.world().getPlayers()) p.sendActionBar(Msg.parse("<yellow>Paused <dark_gray>| <gray>Resume votes: <white>" + s.votes.size() + "/" + h.members().size()));
            }
        }
    }

    private void tellAll(Host h, String text) {
        for (UUID id : h.members()) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) Msg.send(p, text);
        }
    }

    // ---------------------------------------------------------------- the menu (/gamecon)

    /** Custom layout: status line, players (row 1), vote button, Leave and Quit. */
    public static com.jace.core.Screen controlsScreen(String title, String status, String vote, String leave, boolean paused) {
        var L = com.jace.core.Screen.Look.NORMAL;
        com.jace.core.Screen sc = com.jace.core.Screen.of(4).header("Game controls");
        int tx = com.jace.core.Screen.x(1) + 1;
        sc.text(tx, com.jace.core.Screen.y(0) - 1, 166 - tx, title, com.jace.core.Screen.LABEL);
        sc.text(tx, com.jace.core.Screen.y(0) + 8, 166 - tx, status, net.kyori.adventure.text.format.TextColor.color(paused ? 0xA65F00 : 0x1E7A2E));
        sc.slots(2, 0, 8, vote, com.jace.core.Screen.Look.ACTIVE);
        sc.slots(3, 0, 3, leave, paused ? L : com.jace.core.Screen.Look.OFF);
        sc.slots(3, 5, 8, "Quit (shift)", L);
        return sc.footer(4, "Kept for " + KEEP_HOURS + " hours");
    }

    static void menu(Player p) {
        Host h = hostOf(p.getUniqueId());
        if (instance == null) return;
        if (h == null) { instance.toggleSolo(p); return; }
        State s = instance.hosts.get(h);
        boolean fancy = Menu.fancy(p);
        boolean mine = s.votes.contains(p.getUniqueId());
        int need = h.members().size(), have = s.votes.size();
        String voteLabel = mine ? "Take back my vote" : (s.paused ? "Vote to resume" : "Vote to pause") + " (" + have + "/" + need + ")";
        boolean inGame = p.getWorld().equals(h.world());
        String leaveLabel = !s.paused ? "Leave" : inGame ? "Leave for now" : "Go back in";
        Menu m = fancy
                ? new Menu(4, controlsScreen(h.title(), s.paused ? "Paused - " + Math.max(0, KEEP_HOURS * 60 - (System.currentTimeMillis() - s.pausedAt) / 60_000) + " min left" : "Playing",
                        voteLabel, leaveLabel, s.paused))
                : new Menu(4, "<dark_gray>Game controls");
        ItemStack status = Menu.item(s.paused ? Material.CLOCK : Material.EMERALD, "<gold><bold>" + h.title(), s.paused ? "<yellow>Paused" : "<green>Playing",
                s.paused ? "<gray>Kept for " + Math.max(0, KEEP_HOURS * 60 - (System.currentTimeMillis() - s.pausedAt) / 60_000) + " more minutes" : "<gray>Everyone must agree to pause.");
        if (fancy) m.area(0, Menu.rect(0, 0, 0, 8), status, null); else m.button(4, status, null);
        int slot = 9;
        for (UUID id : h.members()) {
            if (slot > 17) break;
            Player o = Bukkit.getPlayer(id);
            String name = o != null ? o.getName() : Bukkit.getOfflinePlayer(id).getName();
            boolean here = o != null && o.getWorld().equals(h.world());
            boolean voted = s.votes.contains(id);
            m.button(slot++, Menu.item(voted ? Material.LIME_CONCRETE : Material.GRAY_CONCRETE, "<white>" + name,
                    voted ? "<green>Voted to " + (s.paused ? "resume" : "pause") : "<gray>Hasn't voted", here ? "<gray>In the game" : "<red>Away"), null);
        }
        ItemStack vote = !mine ? Menu.item(s.paused ? Material.LIME_DYE : Material.YELLOW_DYE, s.paused ? "<green><bold>Vote to resume" : "<yellow><bold>Vote to pause",
                "<gray>Everyone in the game must agree.", "", "<yellow>Click to vote") : Menu.item(Material.GRAY_DYE, "<gray><bold>Take back my vote");
        java.util.function.Consumer<org.bukkit.event.inventory.ClickType> voteAction = c -> { p.closeInventory(); if (mine) unvote(p); else vote(p); };
        if (fancy) m.area(-1, Menu.rect(2, 0, 2, 8), vote, voteAction); else m.button(20, vote, voteAction);
        ItemStack leave = null;
        java.util.function.Consumer<org.bukkit.event.inventory.ClickType> leaveAction = null;
        if (s.paused && inGame) {
            leave = Menu.item(Material.RED_BED, "<red><bold>Leave for now", "<gray>Your spot is kept for " + KEEP_HOURS + " hours.", "<gray>Come back with /gamecon or just rejoin.");
            leaveAction = c -> { p.closeInventory(); instance.plugin.toLobby(p); };
        } else if (s.paused) {
            leave = Menu.item(Material.ENDER_PEARL, "<aqua><bold>Go back to the game", "<gray>Back into the paused map.");
            leaveAction = c -> { p.closeInventory(); instance.bringBack(p, h, s); };
        } else if (fancy) {
            leave = Menu.item(Material.GRAY_DYE, "<gray>Leave for now", "<gray>Only while the game is paused.");
        }
        if (leave != null) { if (fancy) m.area(-1, Menu.rect(3, 0, 3, 3), leave, leaveAction); else m.button(22, leave, leaveAction); }
        ItemStack quit = Menu.item(Material.BARRIER, "<red><bold>Quit this game", "<gray>Give up your spot for good.", "", "<yellow>Shift-click to quit");
        java.util.function.Consumer<org.bukkit.event.inventory.ClickType> quitAction = c -> {
                    if (!c.isShiftClick()) return;
                    p.closeInventory();
                    s.votes.remove(p.getUniqueId());
                    s.saved.remove(p.getUniqueId());
                    boolean stillIn = p.getWorld().equals(h.world());
                    h.forfeit(p);
                    if (stillIn && p.getWorld().equals(h.world())) instance.plugin.toLobby(p);
                    Msg.send(p, "<gray>You quit " + h.title() + ".");
                    instance.check(h, s);
                };
        if (fancy) m.area(-1, Menu.rect(3, 5, 3, 8), quit, quitAction); else m.button(24, quit, quitAction);
        m.open(p);
    }

    private void bringBack(Player p, Host h, State s) {
        Snapshot snap = s.saved.get(p.getUniqueId());
        Location to = snap != null ? snap.at() : h.world().getSpawnLocation();
        plugin.send(p, to).thenAccept(ok -> {
            if (!ok) return;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (!p.isOnline() || !p.getWorld().equals(h.world())) return;
                pausedLook(p);
                p.showTitle(Title.title(Msg.parse("<yellow><bold>WELCOME BACK"), Msg.parse("<gray>The game is paused. Click <green>Resume</green> when you're ready.")));
                tellAll(h, "<white>" + p.getName() + " <gray>is back in the game.");
                check(h, s);
            }, 10L);
        });
    }

    // ---------------------------------------------------------------- pausing on your own

    /** Whether this player is paused on their own. */
    public static boolean soloPaused(Player p) { return instance != null && instance.solo.containsKey(p.getUniqueId()); }

    /** The game whose map the player is in, if any. */
    private Game gameAt(Player p) {
        GameMap m = plugin.maps().byWorld(p.getWorld());
        return m == null ? null : plugin.game(m.game());
    }

    void toggleSolo(Player p) {
        if (solo.containsKey(p.getUniqueId())) { resumeSolo(p); return; }
        Long hurt = lastHurt.get(p.getUniqueId());
        if (hurt != null && System.currentTimeMillis() - hurt < HURT_MS) { Msg.error(p, "You can't pause right after getting hurt. Try again in a few seconds."); return; }
        Game g = gameAt(p);
        if (g != null && !g.canPause(p)) { Msg.error(p, "You can't pause right now (a race is on)."); return; }
        solo.put(p.getUniqueId(), new Solo(p.getLocation().clone(), p.getAllowFlight(), p.isFlying(), g));
        p.setVelocity(new org.bukkit.util.Vector());
        p.setFallDistance(0);
        p.setAllowFlight(true);
        p.setFlying(true);   // no falling while paused
        if (g != null) g.paused(p, true);
        p.showTitle(Title.title(Msg.parse("<yellow><bold>PAUSED"), Msg.parse("<gray>Sneak or type <white>/pause</white> to go on."),
                Title.Times.times(java.time.Duration.ofMillis(150), java.time.Duration.ofSeconds(2), java.time.Duration.ofMillis(300))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BASS, 1f, 0.7f);
    }

    private void resumeSolo(Player p) {
        Solo sp = solo.remove(p.getUniqueId());
        if (sp == null) return;
        p.teleport(sp.at());
        p.setVelocity(new org.bukkit.util.Vector());
        p.setFallDistance(0);
        p.setAllowFlight(sp.allowFlight() || p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR);
        p.setFlying(sp.flying() && p.getAllowFlight());
        if (sp.game() != null && sp.game() == gameAt(p)) sp.game().paused(p, false);
        p.showTitle(Title.title(Msg.parse("<green><bold>GO!"), net.kyori.adventure.text.Component.empty(),
                Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(700), java.time.Duration.ofMillis(300))));
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 1f, 1.4f);
    }

    /** Left the world or the server while paused: just forget it (the game has already let them go). */
    private void dropSolo(Player p) {
        Solo sp = solo.remove(p.getUniqueId());
        if (sp == null) return;
        p.setAllowFlight(p.getGameMode() == GameMode.CREATIVE || p.getGameMode() == GameMode.SPECTATOR || sp.allowFlight());
        if (!p.getAllowFlight()) p.setFlying(false);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onSoloMove(PlayerMoveEvent e) {
        if (!solo.containsKey(e.getPlayer().getUniqueId())) return;
        Location f = e.getFrom(), t = e.getTo();
        if (f.getX() != t.getX() || f.getY() != t.getY() || f.getZ() != t.getZ()) e.setCancelled(true);   // looking around is fine
    }

    @EventHandler(ignoreCancelled = true)
    public void onSoloSneak(PlayerToggleSneakEvent e) {
        if (e.isSneaking() && solo.containsKey(e.getPlayer().getUniqueId())) resumeSolo(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player p) lastHurt.put(p.getUniqueId(), System.currentTimeMillis());
    }

    @EventHandler
    public void onSoloWorld(PlayerChangedWorldEvent e) { dropSolo(e.getPlayer()); }

    @EventHandler
    public void onSoloQuit(PlayerQuitEvent e) {
        dropSolo(e.getPlayer());
        lastHurt.remove(e.getPlayer().getUniqueId());
    }

    // ---------------------------------------------------------------- events

    private Host pausedHostIn(World w) {
        for (var e : hosts.entrySet()) if (e.getValue().paused && e.getKey().world().equals(w)) return e.getKey();
        return null;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Host h = hostOf(p.getUniqueId());
        if (h == null) return;
        State s = hosts.get(h);
        if (s == null || !s.paused) return;
        // After the lobby has taken them (JaceWorlds sends everyone there on join), back into the paused map.
        Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && hosts.containsKey(h)) bringBack(p, h, s); }, 40L);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDamage(EntityDamageEvent e) {
        if (pausedHostIn(e.getEntity().getWorld()) != null || solo.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onBreak(BlockBreakEvent e) {
        if (pausedHostIn(e.getBlock().getWorld()) != null || solo.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPlace(BlockPlaceEvent e) {
        if (pausedHostIn(e.getBlock().getWorld()) != null || solo.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onHunger(FoodLevelChangeEvent e) {
        if (pausedHostIn(e.getEntity().getWorld()) != null || solo.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrop(PlayerDropItemEvent e) {
        if (pausedHostIn(e.getPlayer().getWorld()) != null || solo.containsKey(e.getPlayer().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onPickup(EntityPickupItemEvent e) {
        if (pausedHostIn(e.getEntity().getWorld()) != null || solo.containsKey(e.getEntity().getUniqueId())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onSwap(PlayerSwapHandItemsEvent e) {
        if (pausedHostIn(e.getPlayer().getWorld()) != null) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && pausedHostIn(p.getWorld()) != null && !(e.getInventory().getHolder() instanceof Menu)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        if (solo.containsKey(p.getUniqueId())) { e.setCancelled(true); return; }   // nothing happens while paused (plates, items, doors)
        if (pausedHostIn(p.getWorld()) == null) return;
        e.setCancelled(true);
        if (!e.getAction().isRightClick() || e.getItem() == null || !e.getItem().hasItemMeta()) return;
        String id = e.getItem().getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        switch (id) {
            case "resume" -> vote(p);
            case "menu" -> menu(p);
            case "away" -> plugin.toLobby(p);
            default -> { }
        }
    }

    // ---------------------------------------------------------------- helpers

    private ItemStack tagged(ItemStack it, String id) {
        it.editMeta(m -> m.getPersistentDataContainer().set(key, PersistentDataType.STRING, id));
        return it;
    }

    private static ItemStack[] cloneAll(ItemStack[] in) {
        ItemStack[] out = new ItemStack[in.length];
        for (int i = 0; i < in.length; i++) out[i] = in[i] == null ? null : in[i].clone();
        return out;
    }
}
