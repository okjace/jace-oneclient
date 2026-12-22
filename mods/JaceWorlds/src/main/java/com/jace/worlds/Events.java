package com.jace.worlds;

import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Sound;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;

/**
 * Server events Jace hosts (/event): make one where you stand, everyone gets a clickable Join message, players
 * join and leave, and the host can count down, bring everyone over, message them, kick, lock and end it.
 */
final class Events implements Listener {
    private final JaceWorlds plugin;
    private String name;
    private UUID host;
    private Location spot;
    private boolean locked;
    private final Set<UUID> players = new LinkedHashSet<>();
    private int countdown = -1;

    Events(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    boolean running() { return name != null; }

    String name() { return name; }

    List<Player> players() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players) { Player p = Bukkit.getPlayer(id); if (p != null) out.add(p); }
        return out;
    }

    JCmd command() {
        return JCmd.of("event", "Join the server event, or host one").aliases("events").usage("/event [join|leave|list]").perm(null)
                .run(this::run).complete((s, a) -> {
                    List<String> l = new ArrayList<>(List.of("join", "leave", "list"));
                    if (s.hasPermission("jaceworlds.events")) l.addAll(List.of("create", "start", "bring", "say", "kick", "lock", "unlock", "setspot", "end"));
                    if (a.length == 1) return l;
                    if (a.length == 2 && a[0].equalsIgnoreCase("kick")) return players().stream().map(Player::getName).toList();
                    return List.of();
                });
    }

    private void run(CommandSender s, String[] a) {
        String sub = a.length == 0 ? (running() ? "join" : "help") : a[0].toLowerCase(Locale.ROOT);
        Player p = s instanceof Player pl ? pl : null;
        boolean staff = s.hasPermission("jaceworlds.events");
        switch (sub) {
            case "join" -> {
                if (p == null) return;
                if (!running()) { Msg.error(p, "There's no event right now."); return; }
                if (players.contains(p.getUniqueId())) { goTo(p); return; }
                if (locked && !staff) { Msg.error(p, "The " + name + " event is closed to new players now."); return; }
                players.add(p.getUniqueId());
                goTo(p);
                tell("<white>" + p.getName() + "</white> <gray>joined the event (" + players.size() + " in it).");
            }
            case "leave" -> {
                if (p == null || !players.remove(p.getUniqueId())) { Msg.error(s, "You're not in an event."); return; }
                Msg.send(p, "<gray>You left the <white>" + name + "</white> event.");
                tell("<white>" + p.getName() + "</white> <gray>left the event.");
                plugin.toLobby(p);
            }
            case "list" -> {
                if (!running()) { Msg.send(s, "<gray>There's no event right now."); return; }
                Player h = Bukkit.getPlayer(host);
                Msg.send(s, "<gold><bold>" + name + "</bold> <gray>hosted by <white>" + (h == null ? "staff" : h.getName()) + "</white>" + (locked ? " <red>(closed)" : ""));
                Msg.raw(s, "<gray>In it (" + players.size() + "): <white>" + String.join(", ", players().stream().map(Player::getName).toList()));
            }
            case "help" -> help(s, staff);
            default -> {
                if (!staff) { help(s, false); return; }
                host(s, p, sub, a);
            }
        }
    }

    private void host(CommandSender s, Player p, String sub, String[] a) {
        switch (sub) {
            case "create" -> {
                if (p == null) { Msg.error(s, "Make events in game (they start where you stand)."); return; }
                if (running()) { Msg.error(s, "The " + name + " event is still on. /event end first."); return; }
                String n = a.length > 1 ? String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)).replaceAll("[<>]", "").trim() : "";
                name = n.isEmpty() ? "Jace Server Event" : n;
                host = p.getUniqueId();
                spot = p.getLocation().clone();
                locked = false;
                players.clear();
                players.add(p.getUniqueId());
                Msg.broadcast("<gold><bold>EVENT</bold></gold> <white>" + p.getName() + "</white> <gray>is hosting <gold>" + name + "</gold>! "
                        + "<click:run_command:'/event join'><hover:show_text:'<green>Click to join'><green><bold>[Click to join]</bold></green></hover></click> <gray>or /event join");
                for (Player o : Bukkit.getOnlinePlayers()) o.playSound(o.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.8f, 1.4f);
                Msg.ok(p, "Your event is on. <gray>/event start counts down, /event bring brings everyone to you, /event end ends it.");
            }
            case "setspot" -> {
                if (!running() || p == null) { Msg.error(s, "Make an event first: /event create <name>"); return; }
                spot = p.getLocation().clone();
                Msg.ok(s, "New players now join where you're standing.");
            }
            case "lock", "unlock" -> {
                if (!running()) { Msg.error(s, "There's no event right now."); return; }
                locked = sub.equals("lock");
                Msg.ok(s, locked ? "Nobody new can join now." : "Players can join again.");
                if (!locked) Msg.broadcast("<gold><bold>EVENT</bold></gold> <gray>You can still join <gold>" + name + "</gold>! <click:run_command:'/event join'><green><bold>[Click to join]</bold></green></click>");
            }
            case "start" -> {
                if (!running()) { Msg.error(s, "There's no event right now."); return; }
                int secs = 5;
                try { if (a.length > 1) secs = Math.max(1, Math.min(60, Integer.parseInt(a[1]))); } catch (NumberFormatException ignored) { }
                countdown = secs;
                Bukkit.getScheduler().runTaskTimer(plugin, task -> {
                    if (!running() || countdown < 0) { task.cancel(); return; }
                    for (Player o : players()) {
                        if (countdown == 0) {
                            o.showTitle(Title.title(Msg.parse("<green><bold>GO!"), Msg.parse("<gray>" + name), Title.Times.times(Duration.ZERO, Duration.ofMillis(1200), Duration.ofMillis(300))));
                            o.playSound(o.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
                        } else {
                            o.showTitle(Title.title(Msg.parse("<gold><bold>" + countdown), Msg.parse("<gray>" + name + " starts in..."), Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO)));
                            o.playSound(o.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1f);
                        }
                    }
                    if (countdown-- <= 0) task.cancel();
                }, 0L, 20L);
            }
            case "bring" -> {
                if (!running() || p == null) { Msg.error(s, "There's no event right now."); return; }
                int n = 0;
                for (Player o : players()) if (!o.equals(p)) { plugin.send(o, p.getLocation()); n++; }
                Msg.ok(s, "Brought " + n + " player" + (n == 1 ? "" : "s") + " to you.");
            }
            case "say" -> {
                if (!running() || a.length < 2) { Msg.error(s, "Usage: /event say <message>"); return; }
                String msg = String.join(" ", java.util.Arrays.copyOfRange(a, 1, a.length)).replaceAll("[<>]", "");
                tell("<yellow>" + s.getName() + ":</yellow> <white>" + msg);
                for (Player o : players()) o.showTitle(Title.title(net.kyori.adventure.text.Component.empty(), Msg.parse("<yellow>" + msg)));
            }
            case "kick" -> {
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : null;
                if (t == null || !players.remove(t.getUniqueId())) { Msg.error(s, "They're not in the event."); return; }
                Msg.send(t, "<gray>You were taken out of the <white>" + name + "</white> event.");
                plugin.toLobby(t);
                Msg.ok(s, "Took " + t.getName() + " out of the event.");
            }
            case "end" -> {
                if (!running()) { Msg.error(s, "There's no event right now."); return; }
                boolean lobby = a.length > 1 && a[1].equalsIgnoreCase("lobby");
                Msg.broadcast("<gold><bold>EVENT</bold></gold> <gold>" + name + "</gold> <gray>is over. Thanks for playing!");
                if (lobby) for (Player o : players()) plugin.toLobby(o);
                name = null;
                host = null;
                spot = null;
                countdown = -1;
                players.clear();
            }
            default -> help(s, true);
        }
    }

    private void goTo(Player p) {
        if (spot == null) return;
        plugin.send(p, spot).thenAccept(ok -> {
            if (ok) Msg.send(p, "<gold>Welcome to <white>" + name + "</white>! <gray>/event leave to go back.");
        });
    }

    /** A message to everyone in the event. */
    private void tell(String mm) {
        for (Player o : players()) Msg.send(o, "<gold>[" + name + "]</gold> " + mm);
    }

    private void help(CommandSender s, boolean staff) {
        Msg.send(s, "<gold><bold>Events</bold>");
        List<String> l = new ArrayList<>(List.of("/event join - join the event that's on", "/event leave - leave it", "/event list - who's in it"));
        if (staff) l.addAll(List.of("/event create <name> - start an event where you stand", "/event start [seconds] - count down for everyone",
                "/event bring - bring everyone in the event to you", "/event say <message> - message everyone in it",
                "/event kick <player> - take someone out", "/event lock | unlock - stop or allow new players",
                "/event setspot - new players join where you stand", "/event end [lobby] - end it (lobby: send everyone back)"));
        for (String x : l) Msg.raw(s, "<dark_gray>- <white>" + x.replace(" - ", "</white> <gray>"));
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        if (running() && players.remove(e.getPlayer().getUniqueId())) tell("<white>" + e.getPlayer().getName() + "</white> <gray>left the event.");
    }
}
