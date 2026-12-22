package com.jace.bedwars;

import com.google.gson.JsonObject;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.core.web.PanelForm;
import com.jace.core.web.PanelSection;
import com.jace.core.web.WebEditor;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;

/** Jace Bedwars: Bedwars for Jace Worlds, on player-made maps. */
public final class JaceBedwars extends JavaPlugin {
    private static JaceBedwars instance;
    private NamespacedKey key;
    private Stats stats;
    private Setup setup;
    private BedwarsGame game;
    private Gadgets gadgets;

    Gadgets gadgets() { return gadgets; }

    static JaceBedwars get() { return instance; }
    NamespacedKey key() { return key; }
    Stats stats() { return stats; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        key = new NamespacedKey(this, "item");
        stats = new Stats(new File(getDataFolder(), "stats.yml"));
        setup = new Setup(this);
        game = new BedwarsGame(this, setup);
        JaceWorlds.get().register(game);
        Bukkit.getPluginManager().registerEvents(setup, this);
        Bukkit.getPluginManager().registerEvents(game, this);
        gadgets = new Gadgets(this, game);
        Bukkit.getPluginManager().registerEvents(gadgets, this);
        Bukkit.getScheduler().runTaskTimer(this, setup::particles, 10L, 10L);
        Bukkit.getScheduler().runTaskTimer(this, game::syncBots, 1L, 1L);
        JaceCore.get().registerCommands(this, List.of(
                JCmd.of("bedwars", "Bedwars: stats, top players, leave, map setup").aliases("bw").perm(null)
                        .usage("/bw [stats [player]|top [wins|kills|finals|beds]|leave|setup|teamsize <1-4>|start|stop]").run(this::command)
                        .complete((s, a) -> a.length == 1 ? List.of("stats", "top", "leave", "setup", "shop", "teamsize", "start", "stop", "makemap", "botmatch")
                                : a.length == 2 && a[0].equalsIgnoreCase("top") ? Stats.KINDS : List.of())));
        JaceCore.get().webEditor().register(new Panel());
        tidyMapNames();
        getLogger().info("Jace Bedwars is ready.");
    }

    /** Server-made maps used to be called "... Solo" / "... Doubles". The mode is picked in the menu now, so drop that. */
    private void tidyMapNames() {
        for (GameMap m : JaceWorlds.get().maps().all()) {
            if (!m.game().equals("bedwars") || !m.authorName().equals("Jace Server")) continue;
            String n = m.name().replaceAll("\\s+(Solo|Doubles|Threes|Trios|Fours)$", "");
            if (!n.equals(m.name())) {
                n = freeName(n);
                getLogger().info("Renamed map " + m.id() + ": " + m.name() + " -> " + n);
                m.rename(n);
            }
        }
    }

    /** The name, or "name 2", "name 3"... if another Bedwars map already uses it. */
    static String freeName(String base) {
        java.util.Set<String> used = new java.util.HashSet<>();
        for (GameMap m : JaceWorlds.get().maps().all()) if (m.game().equals("bedwars")) used.add(m.name().toLowerCase(Locale.ROOT));
        if (!used.contains(base.toLowerCase(Locale.ROOT))) return base;
        for (int i = 2; ; i++) if (!used.contains((base + " " + i).toLowerCase(Locale.ROOT))) return base + " " + i;
    }

    @Override
    public void onDisable() {
        if (game != null) game.closeAll();
        if (setup != null) setup.clearVisuals();
        if (stats != null) stats.save();
        JaceWorlds w = JaceWorlds.get();
        if (w != null) w.unregister("bedwars");
        JaceCore.get().webEditor().unregister("bedwars");
    }

    // ---------------------------------------------------------------- tagged items

    ItemStack tag(ItemStack it, String id) {
        it.editMeta(m -> m.getPersistentDataContainer().set(key, PersistentDataType.STRING, id));
        return it;
    }

    String itemId(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
    }

    // ---------------------------------------------------------------- /bw

    private void command(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        Player p = s instanceof Player pl ? pl : null;
        switch (sub) {
            case "stats" -> {
                UUID id = a.length > 1 ? stats.find(a[1]) : p != null ? p.getUniqueId() : null;
                if (id == null) { Msg.error(s, a.length > 1 ? "No Bedwars stats for " + a[1] + "." : "Usage: /bw stats <player>"); return; }
                Msg.send(s, "<gold><bold>Bedwars stats</bold> <gray>for <white><n>", Msg.p("n", a.length > 1 ? stats.name(id) : s.getName()));
                int wins = stats.get(id, "wins"), games = stats.get(id, "games"), deaths = stats.get(id, "deaths");
                int kills = stats.get(id, "kills"), finals = stats.get(id, "finals");
                Msg.raw(s, "<gray>Wins: <white>" + wins + "</white> of " + games + " games · Beds broken: <white>" + stats.get(id, "beds"));
                Msg.raw(s, "<gray>Kills: <white>" + kills + "</white> · Final kills: <white>" + finals + "</white> · Deaths: <white>" + deaths
                        + "</white> · K/D: <white>" + String.format("%.2f", (kills + finals) / (double) Math.max(1, deaths)));
            }
            case "top" -> {
                String kind = a.length > 1 && Stats.KINDS.contains(a[1].toLowerCase(Locale.ROOT)) ? a[1].toLowerCase(Locale.ROOT) : "wins";
                Msg.send(s, "<gold><bold>Top Bedwars players</bold> <gray>by " + kind);
                List<Stats.Entry> top = stats.top(kind, 10);
                if (top.isEmpty()) Msg.raw(s, "<gray>Nobody yet - go play!");
                for (int i = 0; i < top.size(); i++) {
                    Msg.raw(s, "<gray>" + (i + 1) + ". <white><n></white> <yellow>" + top.get(i).value(), Msg.p("n", top.get(i).name()));
                }
            }
            case "leave" -> {
                if (p != null) JaceWorlds.get().toLobby(p);
            }
            case "setup" -> {
                if (p != null) setup.info(p);
            }
            case "shop" -> {
                if (p == null) return;
                GameMap map = setup.editingMap(p);
                if (map == null) { Msg.error(s, "Go into the Bedwars map you're building first, then use /bw shop to pick what its shop sells."); return; }
                Shop.editor(p, map);
            }
            case "teamsize" -> {
                if (p == null) return;
                try {
                    setup.teamSize(p, Integer.parseInt(a.length > 1 ? a[1] : ""));
                } catch (NumberFormatException e) {
                    Msg.error(s, "Usage: /bw teamsize <1-4>  (1 = solo, 2 = doubles...)");
                }
            }
            case "makemap" -> {
                if (!s.hasPermission("jacebedwars.admin")) { Msg.error(s, "You can't do that."); return; }
                // /bw makemap [teams 2-8] [team size 1-4] [theme] [name...]
                int teams = 4, size = 1, at = 1;
                try { if (a.length > at) { teams = Integer.parseInt(a[at]); at++; } } catch (NumberFormatException ignore) { }
                try { if (a.length > at) { size = Integer.parseInt(a[at]); at++; } } catch (NumberFormatException ignore) { }
                MapGen.Theme theme = a.length > at ? MapGen.Theme.parse(a[at]) : null;
                if (theme != null) at++;
                else theme = MapGen.Theme.values()[java.util.concurrent.ThreadLocalRandom.current().nextInt(MapGen.Theme.values().length)];
                teams = Math.max(2, Math.min(8, teams));
                size = Math.max(1, Math.min(4, size));
                String name = a.length > at ? String.join(" ", java.util.Arrays.copyOfRange(a, at, a.length))
                        : freeName("Jace " + theme.nice);
                if (name.length() > 32) name = name.substring(0, 32);
                Msg.send(s, "<gray>Building a " + teams + "-team Bedwars map... (this can lag for a second)");
                GameMap m = MapGen.make(game, name, teams, size, theme, p != null ? p.getUniqueId() : new UUID(0, 0), p != null ? p.getName() : "Jace Server");
                List<String> problems = game.problems(m);
                if (!problems.isEmpty()) { Msg.error(s, "Built " + m.id() + " but it isn't ready: " + String.join(" ", problems)); return; }
                m.setPublished(true);
                boolean verify = p == null || p.hasPermission("jaceworlds.verify");
                if (verify) m.setVerified(true);
                Msg.ok(s, "Made <white>" + m.name() + "</white> (" + m.id() + "): " + teams + " teams of " + size + ", published"
                        + (verify ? " and Jace Verified" : "") + ". Change it with /map edit " + m.id() + ".");
            }
            case "botmatch" -> {
                if (!s.hasPermission("jacebedwars.admin")) { Msg.error(s, "You can't do that."); return; }
                GameMap m = a.length > 1 ? JaceWorlds.get().maps().get(a[1]) : null;
                if (m == null || !m.game().equals("bedwars") || Setup.completeTeams(m).size() < 2) {
                    Msg.error(s, "Usage: /bw botmatch <bedwars map id> [easy|normal|hard, or one per team like hard,easy] [1v1|2v2|3v3|4v4|solo|doubles]");
                    return;
                }
                List<Bot.Level> levels = new ArrayList<>();
                if (a.length > 2) for (String one : a[2].split(",")) try { levels.add(Bot.Level.valueOf(one.trim().toUpperCase(Locale.ROOT))); } catch (IllegalArgumentException ignore) { }
                if (levels.isEmpty()) levels.add(Bot.Level.NORMAL);
                Bot.Level lv = levels.get(0);
                Mode mode = null;
                if (a.length > 3) for (Mode x : Mode.values()) if (x.nice.equalsIgnoreCase(a[3]) || x.name().equalsIgnoreCase(a[3])) mode = x;
                Arena ar = game.newArena(m, mode);
                if (ar == null) { Msg.error(s, "Couldn't copy that map."); return; }
                if (levels.size() > 1) ar.startWithBots(levels); else ar.startWithBots(lv);
                Msg.ok(s, "Bots-only match (" + String.join(" vs ", levels.stream().map(Bot.Level::nice).toList()) + ") on " + m.name() + " in world " + ar.world.getName() + ". Watch with /jw tp " + ar.world.getName() + " (spectator mode recommended).");
            }
            case "botinfo" -> {
                if (!s.hasPermission("jacebedwars.admin")) { Msg.error(s, "You can't do that."); return; }
                for (Arena ar : game.arenas()) for (Bot b : ar.bots()) s.sendMessage(ar.world.getName() + " " + b.debug());
            }
            case "start", "stop" -> {
                if (!s.hasPermission("jacebedwars.admin")) { Msg.error(s, "You can't do that."); return; }
                Arena ar = p != null ? game.arenaFor(p, p.getLocation()) : null;
                if (ar == null) { Msg.error(s, "Use it in a Bedwars round (or stop one on the web panel)."); return; }
                if (sub.equals("start")) ar.forceStart(); else ar.close();
                Msg.ok(s, sub.equals("start") ? "Starting the round." : "Stopped the round.");
            }
            default -> Msg.send(s, "<gray>Play Bedwars from <white>/games</white>. <white>/bw stats</white> · <white>/bw top</white> · <white>/bw leave</white>"
                    + " · building a map: <white>/bw setup</white>, <white>/bw teamsize <n></white>");
        }
    }

    // ---------------------------------------------------------------- web panel

    /** "Bedwars" tab: settings, running rounds and the top players. */
    private final class Panel implements PanelSection {
        @Override public String id() { return "bedwars"; }
        @Override public String title() { return "Bedwars"; }
        @Override public String permission() { return "jacebedwars.admin"; }

        @Override
        public JsonObject describe() {
            PanelForm f = new PanelForm("Bedwars", "Bedwars maps are built in the Map Maker (/map in game). Verify them on the Maps tab.");
            f.group("Rounds", null);
            f.number("min-players", "Players needed to start", null, getConfig().getInt("min-players", 2), 1, 32);
            f.number("countdown", "Countdown (seconds)", "Drops to 5 when the map is full.", getConfig().getInt("countdown", 20), 5, 120);
            f.number("respawn-seconds", "Respawn time (seconds)", "While the bed is standing.", getConfig().getInt("respawn-seconds", 5), 1, 30);
            f.number("diamond-seconds", "Diamond generator (seconds)", "Gets faster at 6 and 12 minutes.", getConfig().getInt("diamond-seconds", 30), 5, 300);
            f.number("emerald-seconds", "Emerald generator (seconds)", null, getConfig().getInt("emerald-seconds", 60), 5, 600);

            List<JsonObject> rounds = new ArrayList<>();
            for (Arena ar : game.arenas()) {
                JsonObject r = PanelForm.row(ar.map.name(), ar.phase().name().toLowerCase(Locale.ROOT) + " · " + ar.size() + "/" + ar.max() + " players · world " + ar.world.getName());
                PanelForm.button(r, "stop", ar.world.getName(), "Stop", "danger", "Stop this round and send everyone to the lobby?");
                rounds.add(r);
            }
            f.actions("Running rounds", null, rounds, "No rounds right now.");

            List<JsonObject> maps = new ArrayList<>();
            for (GameMap m : JaceWorlds.get().maps().of("bedwars")) {
                maps.add(PanelForm.row(m.name() + (m.verified() ? "  ✔" : ""), "By " + m.authorName() + " · " + Setup.completeTeams(m).size()
                        + " teams of " + Setup.teamSize(m) + " · played " + m.plays() + " times · id " + m.id()));
            }
            f.actions("Bedwars maps", null, maps, "No Bedwars maps yet. Make one in game: /map → New map → Bedwars.");

            List<JsonObject> top = new ArrayList<>();
            for (Stats.Entry e : stats.top("wins", 10)) {
                top.add(PanelForm.row(e.name(), e.value() + " wins · " + stats.get(e.id(), "finals") + " final kills · " + stats.get(e.id(), "beds") + " beds"));
            }
            JsonObject reset = PanelForm.row("Reset all stats", "Clears every player's wins, kills and beds.");
            PanelForm.button(reset, "reset-stats", "", "Reset", "danger", "Clear ALL Bedwars stats? This can't be undone.");
            top.add(reset);
            f.actions("Top players", null, top, null);
            return f.build();
        }

        @Override
        public String save(JsonObject v) {
            getConfig().set("min-players", (int) PanelForm.num(v, "min-players", 2, 1, 32));
            getConfig().set("countdown", (int) PanelForm.num(v, "countdown", 20, 5, 120));
            getConfig().set("respawn-seconds", (int) PanelForm.num(v, "respawn-seconds", 5, 1, 30));
            getConfig().set("diamond-seconds", (int) PanelForm.num(v, "diamond-seconds", 30, 5, 300));
            getConfig().set("emerald-seconds", (int) PanelForm.num(v, "emerald-seconds", 60, 5, 600));
            saveConfig();
            return null;
        }

        @Override
        public JsonObject action(WebEditor.Session s, String action, String arg) {
            switch (action) {
                case "stop" -> {
                    Arena ar = game.arenaIn(Bukkit.getWorld(arg));
                    if (ar == null) return WebEditor.error("That round already ended.");
                    ar.close();
                    getLogger().info(s.who() + " stopped a Bedwars round on " + ar.map.name() + " from the web panel.");
                }
                case "reset-stats" -> {
                    stats.reset();
                    getLogger().info(s.who() + " reset all Bedwars stats from the web panel.");
                }
                default -> {
                    return WebEditor.error("Unknown button.");
                }
            }
            return null;
        }
    }
}
