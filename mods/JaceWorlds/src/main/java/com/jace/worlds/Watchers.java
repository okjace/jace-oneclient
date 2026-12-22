package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * /spectate: invite friends to watch you play. They see through your eyes in spectator mode, see the menus you open
 * (read-only copies), and follow you everywhere (lobby, games, other worlds) until they use /spectate stop, you kick
 * them, or you leave the server. While you're in a game, they can jump in with /spectate join.
 */
final class Watchers implements Listener {
    private final JaceWorlds plugin;
    /** watcher -> the player they watch */
    private final Map<UUID, UUID> watching = new HashMap<>();
    /** invited player -> (who invited them, when) */
    private final Map<UUID, UUID> invites = new HashMap<>();
    private final Map<UUID, Long> invitedAt = new HashMap<>();

    Watchers(JaceWorlds plugin) { this.plugin = plugin; }

    boolean isWatching(Player p) { return watching.containsKey(p.getUniqueId()); }

    void command(Player p, String[] a) {
        String sub = a.length == 0 ? "help" : a[0].toLowerCase(java.util.Locale.ROOT);
        switch (sub) {
            case "invite" -> {
                if (a.length < 2) { Msg.error(p, "Usage: /spectate invite <player>"); return; }
                Player t = Bukkit.getPlayer(a[1]);
                if (t == null || !p.canSee(t)) { Msg.error(p, a[1] + " isn't online."); return; }
                if (t.equals(p)) { Msg.error(p, "You can't watch yourself."); return; }
                invites.put(t.getUniqueId(), p.getUniqueId());
                invitedAt.put(t.getUniqueId(), System.currentTimeMillis());
                Msg.ok(p, "Invited <white>" + t.getName() + "</white> to watch you.");
                Msg.raw(t, "<aqua>" + p.getName() + " <gray>invited you to watch them play. "
                        + "<green><bold><click:run_command:'/spectate accept'><hover:show_text:'Watch in spectator mode'>[Watch]</hover></click></bold> "
                        + "<red><click:run_command:'/spectate deny'>[No thanks]</click>");
            }
            case "accept", "yes" -> {
                UUID from = invites.remove(p.getUniqueId());
                Long at = invitedAt.remove(p.getUniqueId());
                Player host = from == null ? null : Bukkit.getPlayer(from);
                if (host == null || at == null || System.currentTimeMillis() - at > 120_000) { Msg.error(p, "You have no invite to watch (they last 2 minutes)."); return; }
                start(p, host);
            }
            case "deny", "no" -> {
                UUID from = invites.remove(p.getUniqueId());
                invitedAt.remove(p.getUniqueId());
                Player host = from == null ? null : Bukkit.getPlayer(from);
                if (host != null) Msg.send(host, "<gray>" + p.getName() + " won't watch right now.");
                Msg.send(p, "<gray>Okay.");
            }
            case "join", "play" -> {
                UUID hostId = watching.get(p.getUniqueId());
                Player host = hostId == null ? null : Bukkit.getPlayer(hostId);
                if (host == null) { Msg.error(p, "You're not watching anyone."); return; }
                Game g = plugin.game(plugin.place(host.getWorld()));
                if (g == null) { Msg.error(p, host.getName() + " isn't in a game right now."); return; }
                watching.remove(p.getUniqueId());
                closeCopy(p);
                p.setSpectatorTarget(null);
                if (!g.joinWith(p, host)) {
                    watching.put(p.getUniqueId(), hostId);
                    Msg.error(p, "Couldn't join their game (it's full or already started). You're still watching.");
                    follow(p, host);
                    return;
                }
                Msg.send(host, "<aqua>" + p.getName() + " <gray>stopped watching and joined your game!");
            }
            case "stop", "leave" -> {
                if (!isWatching(p)) { Msg.error(p, "You're not watching anyone."); return; }
                stop(p, "<gray>You stopped watching.");
            }
            case "kick" -> {
                if (a.length < 2) { Msg.error(p, "Usage: /spectate kick <player>"); return; }
                Player w = Bukkit.getPlayer(a[1]);
                if (w == null || !p.getUniqueId().equals(watching.get(w.getUniqueId()))) { Msg.error(p, a[1] + " isn't watching you."); return; }
                stop(w, "<gray>" + p.getName() + " stopped you watching.");
                Msg.ok(p, w.getName() + " isn't watching you anymore.");
            }
            case "list" -> {
                List<String> names = new ArrayList<>();
                for (var e : watching.entrySet()) if (e.getValue().equals(p.getUniqueId())) { Player w = Bukkit.getPlayer(e.getKey()); if (w != null) names.add(w.getName()); }
                Msg.send(p, names.isEmpty() ? "<gray>Nobody is watching you." : "<gray>Watching you: <white>" + String.join(", ", names));
            }
            default -> {
                Msg.send(p, "<gold><bold>Spectate</bold> <gray>- let friends watch you play");
                Msg.raw(p, "<white>/spectate invite <player> <gray>- invite someone to watch you");
                Msg.raw(p, "<white>/spectate accept <gray>/ <white>deny <gray>- answer an invite");
                Msg.raw(p, "<white>/spectate join <gray>- join the game the player you watch is in");
                Msg.raw(p, "<white>/spectate stop <gray>- stop watching");
                Msg.raw(p, "<white>/spectate kick <player> <gray>/ <white>list <gray>- who watches you");
            }
        }
    }

    private void start(Player w, Player host) {
        watching.put(w.getUniqueId(), host.getUniqueId());
        Msg.send(host, "<aqua>" + w.getName() + " <gray>is now watching you. <white>/spectate kick " + w.getName() + "</white> to stop it.");
        follow(w, host);
    }

    /** Puts the watcher next to the player, in spectator mode. */
    private void follow(Player w, Player host) {
        plugin.send(w, host.getLocation().clone().add(0, 1.5, 0)).thenAccept(ok -> Bukkit.getScheduler().runTask(plugin, () -> {
            if (!w.isOnline() || !isWatching(w)) return;
            if (!ok) { stop(w, "<red>Couldn't follow them there."); return; }
            w.getInventory().clear();
            w.setGameMode(GameMode.SPECTATOR);
            attach(w, host);
            w.sendActionBar(Msg.parse("<aqua>Watching <white>" + host.getName() + "</white> <gray>- /spectate stop to leave"));
            offerJoin(w, host);
            Inventory open = host.getOpenInventory().getTopInventory();
            if (open.getHolder() != null || open.getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) showCopy(w, host);
        }));
    }

    /** See through the host's eyes (a tick later, so the teleport has settled). */
    private void attach(Player w, Player host) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (w.isOnline() && host.isOnline() && isWatching(w) && w.getWorld().equals(host.getWorld()) && w.getGameMode() == GameMode.SPECTATOR)
                w.setSpectatorTarget(host);
        }, 2L);
    }

    /** The host is in a game: the watcher may jump in. */
    private void offerJoin(Player w, Player host) {
        Game g = plugin.game(plugin.place(host.getWorld()));
        if (g == null) return;
        Msg.raw(w, "<aqua>" + host.getName() + " <gray>is playing <white>" + g.name() + "</white>. "
                + "<green><bold><click:run_command:'/spectate join'><hover:show_text:'Stop watching and play with them'>[Join their game]</hover></click></bold> "
                + "<gray><click:run_command:'/spectate stop'>[Stop watching]</click>");
    }

    // ---------------------------------------------------------------- the host's menus, shown to watchers

    /** Holds a watcher's read-only copy of the menu the host has open. Keeps the custom layout look (Styled). */
    private static final class Copy implements InventoryHolder, com.jace.core.Screen.Styled {
        final UUID host;
        final Inventory source;
        Inventory inv;
        Copy(UUID host, Inventory source) { this.host = host; this.source = source; }
        @Override public Inventory getInventory() { return inv; }
        @Override public boolean styled() { return true; }
    }

    private void showCopy(Player w, Player host) {
        var view = host.getOpenInventory();
        Inventory src = view.getTopInventory();
        if (src.getType() == org.bukkit.event.inventory.InventoryType.CRAFTING) return;   // just their own inventory
        Copy c = new Copy(host.getUniqueId(), src);
        int size = src.getType() == org.bukkit.event.inventory.InventoryType.CHEST ? src.getSize() : -1;
        c.inv = size > 0 ? Bukkit.createInventory(c, size, view.title()) : Bukkit.createInventory(c, src.getType(), view.title());
        c.inv.setContents(src.getContents());
        w.openInventory(c.inv);
    }

    private void closeCopy(Player w) {
        if (w.getOpenInventory().getTopInventory().getHolder() instanceof Copy) w.closeInventory();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onOpen(InventoryOpenEvent e) {
        if (!(e.getPlayer() instanceof Player host) || e.getInventory().getHolder() instanceof Copy) return;
        for (Player w : watchersOf(host)) Bukkit.getScheduler().runTask(plugin, () -> { if (w.isOnline() && isWatching(w)) showCopy(w, host); });
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player host) || e.getInventory().getHolder() instanceof Copy) return;
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (host.getOpenInventory().getTopInventory().getType() != org.bukkit.event.inventory.InventoryType.CRAFTING) return;   // opened another one
            for (Player w : watchersOf(host)) {
                closeCopy(w);
                attach(w, host);
            }
        });
    }

    /** Watchers only look: no clicks or drags in the copy. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onClick(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Copy || isWatching((Player) e.getWhoClicked())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Copy) e.setCancelled(true);
    }

    private List<Player> watchersOf(Player host) {
        List<Player> out = new ArrayList<>();
        for (var en : watching.entrySet()) if (en.getValue().equals(host.getUniqueId())) { Player w = Bukkit.getPlayer(en.getKey()); if (w != null) out.add(w); }
        return out;
    }

    private void stop(Player w, String why) {
        watching.remove(w.getUniqueId());
        if (!w.isOnline()) return;
        closeCopy(w);
        w.setSpectatorTarget(null);
        Msg.send(w, why);
        plugin.toLobby(w);
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onWorld(PlayerChangedWorldEvent e) {
        Player p = e.getPlayer();
        // The watched player went somewhere else: their watchers follow.
        for (var en : new ArrayList<>(watching.entrySet())) {
            if (!en.getValue().equals(p.getUniqueId())) continue;
            Player w = Bukkit.getPlayer(en.getKey());
            if (w != null) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (w.isOnline() && isWatching(w) && p.isOnline()) follow(w, p); }, 20L);
        }
    }

    /** The host teleported inside the same world: the camera comes off on a teleport, so put it back. */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (e.getTo().getWorld() != e.getFrom().getWorld()) return;   // onWorld handles that
        for (Player w : watchersOf(p)) Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!w.isOnline() || !isWatching(w) || !p.isOnline()) return;
            if (w.getLocation().distanceSquared(p.getLocation()) > 64 * 64) w.teleportAsync(p.getLocation().clone().add(0, 1.5, 0));
            attach(w, p);
        }, 3L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        watching.remove(id);
        invites.remove(id);
        invitedAt.remove(id);
        for (var en : new ArrayList<>(watching.entrySet())) {
            if (!en.getValue().equals(id)) continue;
            Player w = Bukkit.getPlayer(en.getKey());
            if (w != null) stop(w, "<gray>" + e.getPlayer().getName() + " left, so you stopped watching.");
        }
    }

    /** Every few seconds: keep watchers close (spectators can wander off) and show who they watch. */
    void tick() {
        for (var en : new ArrayList<>(watching.entrySet())) {
            Player w = Bukkit.getPlayer(en.getKey()), host = Bukkit.getPlayer(en.getValue());
            if (w == null || host == null) continue;
            if (w.getGameMode() != GameMode.SPECTATOR) w.setGameMode(GameMode.SPECTATOR);   // something reset it: you stay in spectate until /spectate stop
            if (!w.getWorld().equals(host.getWorld())) { follow(w, host); continue; }
            w.sendActionBar(Msg.parse("<aqua>Watching <white>" + host.getName() + "</white> <gray>- /spectate stop to leave"));
            if (w.getWorld().equals(host.getWorld()) && w.getLocation().distanceSquared(host.getLocation()) > 96 * 96)
                w.teleportAsync(host.getLocation().clone().add(0, 1.5, 0));
        }
    }
}
