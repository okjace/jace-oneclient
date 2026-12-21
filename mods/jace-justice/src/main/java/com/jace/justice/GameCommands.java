package com.jace.justice;

import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.worlds.Game;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.Listener;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** /restart and /stop (and /spawn) for players, and /dangerrestart and /dangerstop for the whole server. */
final class GameCommands implements Listener {

    private final JaceJustice plugin;
    private final Map<UUID, Long> confirm = new HashMap<>();
    private boolean going;

    GameCommands(JaceJustice plugin) {
        this.plugin = plugin;
    }

    void toLobby(Player p) {
        JaceWorlds jw = JaceWorlds.get();
        if (jw.place(p.getWorld()).equals("lobby")) Msg.send(p, "<gray>Back to the lobby spawn.");
        else Msg.send(p, "<green>Going to the lobby.");
        jw.toLobby(p);
    }

    /** The map of the game this player is in, or null. */
    static GameMap mapOf(World w) {
        JaceWorlds jw = JaceWorlds.get();
        String n = w.getName();
        if (n.startsWith("jgame_")) {
            String[] parts = n.substring("jgame_".length()).split("_");
            if (parts.length >= 2) {
                GameMap m = jw.maps().get(parts[parts.length - 2]);
                if (m != null) return m;
            }
        }
        if (n.startsWith("jmap_") || n.startsWith("jgame_")) return jw.maps().byWorld(w);
        return null;
    }

    void restart(Player p) {
        JaceWorlds jw = JaceWorlds.get();
        String place = jw.place(p.getWorld());
        if (place.equals("lobby")) {
            Msg.error(p, "You're in the lobby. Join a game, then /restart starts it over.");
            return;
        }
        GameMap map = mapOf(p.getWorld());
        if (map != null) {
            Msg.send(p, "<green>Starting <white><m></white> over.", Msg.p("m", map.name()));
            jw.playMap(p, map);
            return;
        }
        Game g = jw.game(place);
        Msg.error(p, (g != null ? g.name() : "This") + " can't be restarted. /stop takes you to the lobby.");
    }

    // ---- danger commands --------------------------------------------------------------------

    List<JCmd> dangerCommands() {
        return List.of(
                JCmd.of("dangerrestart", "Restart the whole server").usage("/dangerrestart").perm("jacejustice.danger")
                        .run((s, a) -> danger(s, a, true)),
                JCmd.of("dangerstop", "Stop the whole server").usage("/dangerstop").perm("jacejustice.danger")
                        .run((s, a) -> danger(s, a, false)),
                JCmd.of("danger", "Restart or stop the whole server").usage("/danger <restart|stop>").perm("jacejustice.danger").min(1)
                        .run((s, a) -> {
                            String[] rest = java.util.Arrays.copyOfRange(a, 1, a.length);
                            if (a[0].equalsIgnoreCase("restart")) danger(s, rest, true);
                            else if (a[0].equalsIgnoreCase("stop")) danger(s, rest, false);
                            else Msg.error(s, "Usage: /danger restart or /danger stop");
                        })
                        .complete((s, a) -> a.length == 1 ? JCmd.filter(List.of("restart", "stop"), a[0]) : List.of()));
    }

    private void danger(CommandSender s, String[] a, boolean restart) {
        if (going) { Msg.error(s, "The server is already " + (restart ? "restarting" : "stopping") + "."); return; }
        String name = restart ? "dangerrestart" : "dangerstop";
        if (s instanceof Player p) {
            long window = plugin.getConfig().getInt("danger.confirm-seconds", 15) * 1000L;
            Long asked = confirm.get(p.getUniqueId());
            boolean confirmed = a.length > 0 && a[0].equalsIgnoreCase("confirm") && asked != null && System.currentTimeMillis() - asked < window;
            if (!confirmed) {
                confirm.put(p.getUniqueId(), System.currentTimeMillis());
                Msg.send(p, "<red><b>This " + (restart ? "restarts" : "stops") + " the whole server</b></red> <gray>and kicks everyone.</gray> "
                        + "<click:run_command:'/" + name + " confirm'><yellow>[Click to confirm]</yellow></click> <gray>or type <white>/" + name
                        + " confirm</white> within " + window / 1000 + " seconds.");
                return;
            }
            confirm.remove(p.getUniqueId());
        }
        going = true;
        int seconds = Math.max(0, plugin.getConfig().getInt("danger.countdown-seconds", 5));
        String who = JaceJustice.by(s);
        plugin.getLogger().warning(who + " used /" + name + ". " + (restart ? "Restarting" : "Stopping") + " the server in " + seconds + " seconds.");
        Msg.broadcast("<red><b>The server " + (restart ? "restarts" : "stops") + " in " + seconds + " seconds.</b>");
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            String msg = plugin.getConfig().getString(restart ? "danger.restart-message" : "danger.stop-message", "");
            for (Player p : List.copyOf(Bukkit.getOnlinePlayers())) p.kick(Msg.MM.deserialize("<yellow>" + msg));
            plugin.store().save();
            if (restart) Bukkit.spigot().restart();
            else Bukkit.shutdown();
        }, seconds * 20L + 1);
    }
}
