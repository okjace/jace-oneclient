package com.jace.worlds;

import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.WorldType;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** /lobby, /games, /survival, /map and /jw. */
final class Commands {
    private final JaceWorlds plugin;

    Commands(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    List<JCmd> all() {
        List<JCmd> c = new ArrayList<>();
        c.add(JCmd.of("lobby", "Go to the lobby").aliases("hub", "l").perm(null).players().run((s, a) -> plugin.toLobby((Player) s)));
        c.add(JCmd.of("spectate", "Invite friends to watch you play").aliases("spec", "watch").usage("/spectate [invite|accept|deny|stop|kick|list] [player]")
                .perm(null).players().run((s, a) -> plugin.watchers().command((Player) s, a))
                .complete((s, a) -> a.length == 1 ? java.util.List.of("invite", "accept", "deny", "stop", "kick", "list") : null));
        c.add(JCmd.of("gamecon", "Pause: on your own anywhere, or vote to pause your team game").aliases("pausegame", "pause").perm(null).players()
                .run((s, a) -> GamePause.menu((Player) s)));
        c.add(JCmd.of("leaderboard", "Top players across all games").aliases("lb", "leaderboards").usage("/leaderboard [game|place|remove]").perm(null).players().run((s, a) -> {
            Player p = (Player) s;
            if (a.length > 0 && (a[0].equalsIgnoreCase("place") || a[0].equalsIgnoreCase("remove"))) {
                if (!p.hasPermission("jaceworlds.admin")) { com.jace.core.Msg.error(p, "Only staff can put up the leaderboard."); return; }
                if (a[0].equalsIgnoreCase("place")) plugin.leaderboards().place(p); else plugin.leaderboards().remove(p);
                return;
            }
            Game g = a.length > 0 ? plugin.game(a[0].toLowerCase(java.util.Locale.ROOT)) : null;
            plugin.leaderboards().open(p, g);
        }));
        c.add(JCmd.of("welcome", "The welcome menu: what you can do here").aliases("guide").usage("/welcome [reset <player>]").perm(null).run((s, a) -> {
            if (a.length >= 1 && a[0].equalsIgnoreCase("reset")) {
                if (!s.hasPermission("jaceworlds.admin")) { Msg.error(s, "Only staff can reset the welcome menu."); return; }
                if (a.length < 2) { Msg.error(s, "Usage: /welcome reset <player> [more players...] (or: all)"); return; }
                if (a[1].equalsIgnoreCase("all") || a[1].equals("*")) { Welcome.resetAll(s); return; }
                for (int i = 1; i < a.length; i++) Welcome.reset(s, a[i]);
                return;
            }
            if (!(s instanceof Player p)) { Msg.error(s, "Usage: /welcome reset <player>"); return; }
            Welcome.open(p);
        }).complete((s, a) -> a.length == 1 && s.hasPermission("jaceworlds.admin") ? List.of("reset") : a.length == 2 ? java.util.stream.Stream.concat(java.util.stream.Stream.of("all"), Bukkit.getOnlinePlayers().stream().map(Player::getName)).toList() : a.length > 2 ? Bukkit.getOnlinePlayers().stream().map(Player::getName).toList() : List.of()));
        c.add(JCmd.of("games", "Open the game selector").aliases("play", "game").perm(null).players().run((s, a) -> Menus.selector((Player) s)));
        c.add(JCmd.of("quickplay", "Jump straight into a game").aliases("qp").usage("/qp <game>").perm(null).players().run((s, a) -> {
            Player p = (Player) s;
            Game g = a.length == 0 ? null : plugin.game(a[0].toLowerCase(Locale.ROOT));
            if (g == null) {
                Msg.error(p, "Usage: /qp <" + String.join("|", plugin.games().stream().map(Game::id).toList()) + ">");
                return;
            }
            plugin.quickPlay(p, g);
        }).complete((s, a) -> a.length == 1 ? plugin.games().stream().map(Game::id).toList() : List.of()));
        c.add(JCmd.of("survival", "Go to Survival").aliases("smp").perm(null).players().run((s, a) -> plugin.game("survival").join((Player) s)));
        c.add(JCmd.of("map", "Map Maker: build and publish maps").usage("/map [edit|play|test|publish|invite|uninvite|spawn|leave|verify|unverify] ...").perm(null).players()
                .run(this::map).complete((s, a) -> a.length == 1 ? List.of("edit", "play", "test", "publish", "unpublish", "invite", "uninvite", "spawn", "leave", "list", "export", "verify", "unverify")
                        : a.length == 2 && (a[0].equalsIgnoreCase("invite") || a[0].equalsIgnoreCase("uninvite")) ? Bukkit.getOnlinePlayers().stream().map(Player::getName).toList() : List.of()));
        c.add(plugin.events().command());
        c.add(JCmd.of("follow", "Join the game your party is in").perm(null).players().run((s, a) -> plugin.maker().follow((Player) s)));
        c.add(JCmd.of("tryout", "Try out the map you're building, then come back to building").perm(null).players().run((s, a) -> {
            Player p = (Player) s;
            GameMap m = plugin.maker().editing(p);
            if (m == null) { Msg.error(p, "Go into your map first (/map edit <id>), then /tryout."); return; }
            plugin.maker().test(p, m);
        }));
        c.add(JCmd.of("publish", "Publish the map you're building").perm(null).players().run((s, a) -> {
            Player p = (Player) s;
            GameMap m = plugin.maker().editing(p);
            if (m == null) { m = plugin.maps().byWorld(p.getWorld()); if (m != null && !m.canEdit(p)) m = null; }
            if (m == null) { Msg.error(p, "Go into your map first (/map edit <id>), then /publish."); return; }
            Menus.publish(p, m);
        }));
        c.add(JCmd.of("jw", "Jace Worlds admin tools").aliases("jaceworlds").perm("jaceworlds.admin")
                .usage("/jw [list|tp|create|load|unload|setlobby|set|reload]").run(this::admin)
                .complete((s, a) -> a.length == 1 ? List.of("list", "tp", "create", "load", "unload", "setlobby", "rebuildlobby", "lobbyundo", "set", "reload")
                        : a.length == 2 && (a[0].equals("tp") || a[0].equals("unload") || a[0].equals("set")) ? Bukkit.getWorlds().stream().map(World::getName).toList()
                        : List.of()));
        return c;
    }

    private void map(CommandSender s, String[] a) {
        Player p = (Player) s;
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        GameMap editing = plugin.maker().editing(p);
        switch (sub) {
            case "" -> Menus.maker(p);
            case "list" -> {
                Msg.send(p, "<gray>Your maps:");
                for (GameMap m : plugin.maps().madeBy(p.getUniqueId())) {
                    Msg.raw(p, "<gray>• <white><n></white> <dark_gray>(<id>, <g>)</dark_gray> " + (m.verified ? "<aqua>✔ Verified" : m.published ? "<green>Published" : "<yellow>Not published"),
                            Msg.p("n", m.name), Msg.p("id", m.id), Msg.p("g", m.game));
                }
            }
            case "edit", "play" -> {
                GameMap m = a.length > 1 ? plugin.maps().get(a[1]) : editing;
                if (m == null) { Msg.error(p, "Usage: /map " + sub + " <map id> (see /map list)"); return; }
                if (sub.equals("edit")) plugin.maker().edit(p, m); else plugin.maker().play(p, m);
            }
            case "publish", "unpublish" -> {
                if (editing == null) { Msg.error(p, "Go into the map first (/map edit <id>)."); return; }
                Menus.publish(p, editing);
            }
            case "back" -> {
                if (!plugin.maker().tryingOut(p)) { Msg.error(p, "You aren't trying out a map."); return; }
                plugin.toLobby(p);   // leaves the round; toLobby puts them back to building
            }
            case "test", "tryout" -> {
                GameMap m = a.length > 1 ? plugin.maps().get(a[1]) : editing;
                if (m == null || !m.canEdit(p)) { Msg.error(p, "Usage: /map test [map id] (one of your maps)"); return; }
                plugin.maker().test(p, m);
            }
            case "invite", "uninvite" -> {
                if (editing == null) { Msg.error(p, "Go into the map first (/map edit <id>)."); return; }
                if (!editing.author().equals(p.getUniqueId()) && !p.hasPermission("jaceworlds.admin")) { Msg.error(p, "Only " + editing.authorName() + " can change invites."); return; }
                if (a.length < 2) { Msg.error(p, "Usage: /map " + sub + " <player>"); return; }
                for (int i = 1; i < a.length; i++) Menus.invite(p, editing, a[i], sub.equals("invite"));
            }
            case "export" -> {
                GameMap m = a.length > 1 ? plugin.maps().get(a[1]) : editing;
                if (m == null) m = plugin.maps().byWorld(p.getWorld());
                if (m == null) { Msg.error(p, "Usage: /map export [map id] (or go into the map first)"); return; }
                MapExport.export(plugin, p, m);
            }
            case "spawn" -> {
                if (editing == null) { Msg.error(p, "Go into the map first (/map edit <id>)."); return; }
                editing.setSpawn(p.getLocation());
                Msg.ok(p, "Map spawn set.");
            }
            case "leave" -> plugin.toLobby(p);
            case "verify", "unverify" -> {
                if (!p.hasPermission("jaceworlds.verify")) { Msg.error(p, "You don't have permission to verify maps."); return; }
                GameMap m = a.length > 1 ? plugin.maps().get(a[1]) : editing != null ? editing : plugin.maps().byWorld(p.getWorld());
                if (m == null) { Msg.error(p, "Usage: /map " + sub + " <map id>"); return; }
                Menus.setVerified(p, m, sub.equals("verify"));
            }
            default -> Msg.error(p, "Unknown. Try /map (opens the Map Maker).");
        }
    }

    private void admin(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "list" : a[0].toLowerCase(Locale.ROOT);
        switch (sub) {
            case "list" -> {
                Msg.send(s, "<gray>Loaded worlds:");
                for (World w : Bukkit.getWorlds()) {
                    Msg.raw(s, "<gray>• <white><n></white> <dark_gray>group <g>, <c> players", Msg.p("n", w.getName()), Msg.p("g", plugin.group(w)),
                            Msg.p("c", w.getPlayers().size()));
                }
            }
            case "tp" -> {
                if (!(s instanceof Player p) || a.length < 2) { Msg.error(s, "Usage: /jw tp <world>"); return; }
                World w = Bukkit.getWorld(a[1]);
                if (w == null) { Msg.error(s, "No loaded world called " + a[1] + ". Try /jw load " + a[1]); return; }
                GameMap m = plugin.maps().byWorld(w);
                plugin.send(p, m != null ? m.spawn() : w.getSpawnLocation().add(0.5, 0, 0.5));
            }
            case "create" -> {
                if (a.length < 2) { Msg.error(s, "Usage: /jw create <name> [normal|flat|void]"); return; }
                String name = a[1];
                if (!name.matches("[A-Za-z0-9_-]{1,32}") || name.startsWith(Maps.PREFIX) || name.startsWith(Maps.COPY_PREFIX)) {
                    Msg.error(s, "Use letters, numbers, _ and - (and not jmap_ / jgame_).");
                    return;
                }
                if (Bukkit.getWorld(name) != null) { Msg.error(s, "That world already exists."); return; }
                String type = a.length > 2 ? a[2].toLowerCase(Locale.ROOT) : "normal";
                WorldCreator wc = new WorldCreator(name);
                if (type.equals("flat")) wc.type(WorldType.FLAT);
                else if (type.equals("void")) wc.generator(new VoidGen());
                Msg.send(s, "<gray>Making <white><n></white>... (this can lag for a moment)", Msg.p("n", name));
                World w = wc.createWorld();
                if (w == null) { Msg.error(s, "Couldn't make it."); return; }
                if (type.equals("void")) { w.getBlockAt(0, 63, 0).setType(org.bukkit.Material.STONE); w.setSpawnLocation(0, 64, 0); }
                List<String> load = plugin.getConfig().getStringList("load-on-start");
                if (!load.contains(name)) load.add(name);
                plugin.getConfig().set("load-on-start", load);
                plugin.getConfig().set("worlds." + name + ".generator", type);
                plugin.saveConfig();
                Msg.ok(s, "Made <white><n></white>. Go there with /jw tp <n>. It has its own inventory (group <n>).", Msg.p("n", name));
            }
            case "load" -> {
                if (a.length < 2) { Msg.error(s, "Usage: /jw load <world folder>"); return; }
                World w = plugin.loadWorld(a[1]);
                if (w == null) Msg.error(s, "There's no world folder called " + a[1] + ".");
                else Msg.ok(s, "Loaded <white><n></white>.", Msg.p("n", w.getName()));
            }
            case "unload" -> {
                if (a.length < 2) { Msg.error(s, "Usage: /jw unload <world>"); return; }
                World w = Bukkit.getWorld(a[1]);
                if (w == null || w.equals(Bukkit.getWorlds().get(0)) || w.getName().equals(plugin.lobby().worldName())) {
                    Msg.error(s, "Can't unload that world.");
                    return;
                }
                for (Player p : w.getPlayers()) plugin.toLobby(p);
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    boolean ok = Bukkit.unloadWorld(w, true);
                    List<String> load = plugin.getConfig().getStringList("load-on-start");
                    load.remove(w.getName());
                    plugin.getConfig().set("load-on-start", load);
                    plugin.saveConfig();
                    if (ok) Msg.ok(s, "Unloaded (the world folder is kept)."); else Msg.error(s, "Couldn't unload it.");
                }, 20L);
            }
            case "setlobby" -> {
                if (!(s instanceof Player p) || !plugin.lobby().in(p)) { Msg.error(s, "Stand in the lobby world first."); return; }
                plugin.lobby().setSpawn(p.getLocation());
                Msg.ok(s, "Lobby spawn set.");
            }
            case "rebuildlobby" -> {
                String style = a.length > 1 ? a[1].toLowerCase(Locale.ROOT) : "modern";
                if (!style.equals("modern") && !style.equals("classic")) { Msg.error(s, "Usage: /jw rebuildlobby <modern|classic> confirm"); return; }
                if (a.length < 3 || !a[2].equalsIgnoreCase("confirm")) {
                    Msg.send(s, "<red><bold>Careful!</bold></red> <gray>This replaces <white>everything</white> within 36 blocks of the lobby center"
                            + " (including anything built there by hand). A backup is saved first; <white>/jw lobbyundo</white> puts it back.");
                    Msg.send(s, "<gray>To go ahead, type <yellow>/jw rebuildlobby " + style + " confirm");
                    return;
                }
                String saved = plugin.lobby().rebuild(style);
                if (saved == null) { Msg.error(s, "Couldn't back up the lobby, so nothing was changed. Check the console."); return; }
                Msg.ok(s, "Built the " + style + " lobby. Backup: <white>" + saved + "</white> (/jw lobbyundo to go back).");
            }
            case "lobbyundo" -> {
                String f = plugin.lobby().undo();
                if (f == null) Msg.error(s, "No lobby backup to put back.");
                else Msg.ok(s, "Put back the lobby from <white>" + f + "</white>.");
            }
            case "set" -> {
                if (a.length < 4) { Msg.error(s, "Usage: /jw set <world> <group|gamemode> <value>"); return; }
                String key = a[2].toLowerCase(Locale.ROOT);
                if (!key.equals("group") && !key.equals("gamemode")) { Msg.error(s, "You can set group or gamemode."); return; }
                if (key.equals("gamemode")) {
                    try { GameMode.valueOf(a[3].toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { Msg.error(s, "survival, creative, adventure or spectator."); return; }
                }
                plugin.getConfig().set("worlds." + a[1] + "." + key, a[3].toLowerCase(Locale.ROOT));
                plugin.saveConfig();
                Msg.ok(s, "Set <k> of <w> to <v>.", Msg.p("k", key), Msg.p("w", a[1]), Msg.p("v", a[3]));
            }
            case "reload" -> {
                plugin.reloadConfig();
                plugin.maps().load();
                Msg.ok(s, "Jace Worlds reloaded.");
            }
            default -> Msg.error(s, "Unknown. Try /jw list, tp, create, load, unload, setlobby, rebuildlobby, lobbyundo, set, reload.");
        }
    }
}
