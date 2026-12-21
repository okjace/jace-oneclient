package com.jace.justice;

import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.core.data.PlayerData;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/** Jace Justice: jail (mine coal to get out), warns, appeals, /restart and /stop for games, danger commands. */
public final class JaceJustice extends JavaPlugin implements Listener {

    private static JaceJustice instance;
    private Store store;
    private JailManager jail;
    private Appeals appeals;
    private GameCommands games;

    public static JaceJustice get() { return instance; }
    Store store() { return store; }
    JailManager jail() { return jail; }
    Appeals appeals() { return appeals; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        getDataFolder().mkdirs();
        store = new Store(getDataFolder(), getLogger());
        store.load();
        jail = new JailManager(this);
        appeals = new Appeals(this);
        games = new GameCommands(this);
        if (jail.world() == null) getLogger().severe("Couldn't make the jail world " + jail.worldName());
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(jail, this);
        getServer().getPluginManager().registerEvents(appeals, this);
        getServer().getPluginManager().registerEvents(games, this);
        appeals.startWebsite();
        List<JCmd> cmds = new ArrayList<>();
        cmds.add(jailCommand());
        cmds.add(JCmd.of("unjail", "Let a player out of jail").usage("/unjail <player>").perm("jacejustice.jail").min(1)
                .run(this::unjail).complete((s, a) -> a.length == 1 ? jailedNames(a[0]) : List.of()));
        cmds.add(JCmd.of("warn", "Warn a player").usage("/warn <player> <reason>").perm("jacejustice.warn").min(2)
                .run(this::warn).complete((s, a) -> a.length == 1 ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        cmds.add(JCmd.of("warns", "See warns").aliases("warnings").usage("/warns [player]").perm(null)
                .run(this::warns).complete((s, a) -> a.length == 1 && s.hasPermission("jacejustice.warn") ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        cmds.add(JCmd.of("unwarn", "Take back a warn").aliases("delwarn").usage("/unwarn <player> <number|all>").perm("jacejustice.warn").min(2)
                .run(this::unwarn).complete((s, a) -> a.length == 1 ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        cmds.add(appeals.appealCommand());
        cmds.add(appeals.appealsCommand());
        cmds.addAll(games.dangerCommands());
        JaceCore.get().registerCommands(this, cmds);
        Bukkit.getScheduler().runTaskTimer(this, jail::tick, 40L, 20L);
        getLogger().info("Jail world " + jail.worldName() + ", " + store.jails.size() + " jailed, " + store.warns.size()
                + " warns, " + store.open().size() + " open appeals");
    }

    @Override
    public void onDisable() {
        if (appeals != null) appeals.stopWebsite();
        if (store != null) store.save();
    }

    // ---- finding players ----------------------------------------------------------------------

    /** Who a command means: an online player (by name or nick) or someone who has played here. */
    record Target(UUID id, String name, Player online, PlayerData data) {}

    Target target(CommandSender s, String arg) {
        Player p = Bukkit.getPlayerExact(arg);
        if (p == null) {
            for (Player o : Bukkit.getOnlinePlayers()) {
                String shown = PlainTextComponentSerializer.plainText().serialize(o.displayName());
                if (shown.equalsIgnoreCase(arg) || shown.toLowerCase(Locale.ROOT).endsWith(" " + arg.toLowerCase(Locale.ROOT))) { p = o; break; }
            }
        }
        if (p != null) return new Target(JusticeApi.identity(p), p.getName(), p, JaceCore.get().data().get(p));
        PlayerData d = JaceCore.get().data().findByName(arg);
        if (d != null) return new Target(d.id, d.name, null, d);
        for (Store.Jail j : store.jails.values()) if (j.name != null && j.name.equalsIgnoreCase(arg)) return new Target(j.id, j.name, null, null);
        Msg.error(s, "No player called <n> has played here.", Msg.p("n", arg));
        return null;
    }

    boolean outranks(CommandSender s, Target t) {
        if (t.online() != null) return Hooks.outranks(s, t.online());
        if (t.data() != null) return Hooks.outranks(s, t.data());
        return true;
    }

    /** The online player whose identity is this id, if any. */
    Player online(UUID id) {
        for (Player p : Bukkit.getOnlinePlayers()) if (JusticeApi.identity(p).equals(id)) return p;
        return null;
    }

    static String by(CommandSender s) {
        return s instanceof ConsoleCommandSender ? "Console" : s.getName();
    }

    static String join(String[] a, int from) {
        return String.join(" ", Arrays.copyOfRange(a, Math.min(from, a.length), a.length)).trim();
    }

    void toStaff(String perm, String text, net.kyori.adventure.text.minimessage.tag.resolver.TagResolver... tags) {
        for (Player p : Bukkit.getOnlinePlayers()) if (p.hasPermission(perm)) Msg.send(p, text, tags);
        Msg.send(Bukkit.getConsoleSender(), text, tags);
    }

    // ---- jail ---------------------------------------------------------------------------------

    private JCmd jailCommand() {
        return JCmd.of("jail", "Jail a player: they mine coal to get out").usage("/jail <player> [coal] [reason] | /jail list | /jail rebuild").perm(null)
                .run(this::jailCmd).complete((s, a) -> {
                    if (!s.hasPermission("jacejustice.jail")) return List.of();
                    if (a.length == 1) {
                        List<String> l = new ArrayList<>(JCmd.onlineNames(s));
                        l.add("list");
                        return JCmd.filter(l, a[0]);
                    }
                    if (a.length == 2) return List.of("16", "32", "64", "128");
                    return List.of();
                });
    }

    private void jailCmd(CommandSender s, String[] a) {
        if (a.length == 0 || !s.hasPermission("jacejustice.jail")) {
            if (s instanceof Player p && jail.jailed(p)) jail.status(s, jail.of(p));
            else if (s.hasPermission("jacejustice.jail")) Msg.error(s, "Usage: /jail <player> [coal] [reason], /jail list");
            else Msg.send(s, "<gray>You're not in jail.");
            return;
        }
        if (a[0].equalsIgnoreCase("list")) {
            if (store.jails.isEmpty()) { Msg.send(s, "<gray>Nobody is in jail."); return; }
            Msg.send(s, "<gold>In jail (" + store.jails.size() + "):");
            for (Store.Jail j : store.jails.values()) jail.status(s, j);
            return;
        }
        if (a[0].equalsIgnoreCase("rebuild") && s.hasPermission("jacejustice.admin")) {
            if (jail.world() != null) { jail.build(jail.world()); Msg.ok(s, "Rebuilt the jail."); }
            return;
        }
        Target t = target(s, a[0]);
        if (t == null || !outranks(s, t)) return;
        int def = getConfig().getInt("jail.default-coal", 32), max = getConfig().getInt("jail.max-coal", 1000);
        int coal = def;
        int reasonFrom = 1;
        if (a.length >= 2) {
            try {
                coal = Integer.parseInt(a[1]);
                reasonFrom = 2;
            } catch (NumberFormatException notANumber) {
                // no amount given, the rest is the reason
            }
        }
        if (coal < 1 || coal > max) { Msg.error(s, "Pick between 1 and " + max + " coal."); return; }
        boolean again = store.jails.containsKey(t.id());
        String reason = join(a, reasonFrom);
        jail.jail(t.id(), t.name(), coal, reason, by(s));
        toStaff("jacejustice.jail", "<white><n></white> " + (again ? "is jailed again" : "was jailed") + " by <white><by></white>: mine <white>" + coal
                + "</white> coal" + (reason.isEmpty() ? "." : ". <gray>(<r>)"), Msg.p("n", t.name()), Msg.p("by", by(s)), Msg.p("r", reason));
        if (t.online() == null) Msg.send(s, "<gray><n> isn't online. They go to jail when they join.", Msg.p("n", t.name()));
    }

    private void unjail(CommandSender s, String[] a) {
        Store.Jail found = null;
        for (Store.Jail j : store.jails.values()) if (a[0].equalsIgnoreCase(j.name)) found = j;
        if (found == null) {
            Target t = target(s, a[0]);
            if (t == null) return;
            found = store.jails.get(t.id());
        }
        if (found == null) { Msg.error(s, "<n> isn't in jail.", Msg.p("n", a[0])); return; }
        jail.release(found.id, "let out by " + by(s));
        toStaff("jacejustice.jail", "<white><n></white> was let out of jail by <white><by></white>.", Msg.p("n", found.name), Msg.p("by", by(s)));
    }

    private List<String> jailedNames(String start) {
        List<String> l = new ArrayList<>();
        for (Store.Jail j : store.jails.values()) if (j.name != null) l.add(j.name);
        return JCmd.filter(l, start);
    }

    // ---- warns --------------------------------------------------------------------------------

    private void warn(CommandSender s, String[] a) {
        Target t = target(s, a[0]);
        if (t == null || !outranks(s, t)) return;
        if (s instanceof Player p && t.id().equals(p.getUniqueId())) { Msg.error(s, "You can't warn yourself."); return; }
        Store.Warn w = new Store.Warn();
        w.number = store.nextWarn++;
        w.id = t.id(); w.name = t.name(); w.reason = join(a, 1); w.by = by(s); w.at = System.currentTimeMillis();
        store.warns.add(w);
        store.save();
        int count = store.warnsOf(t.id()).size();
        toStaff("jacejustice.warn", "<white><n></white> was warned by <white><by></white> <gray>(warn #" + w.number + ", " + count + " total)</gray>: <r>",
                Msg.p("n", t.name()), Msg.p("by", w.by), Msg.p("r", w.reason));
        Player p = online(t.id());
        if (p != null) tell(p, w);
        ConfigurationSection actions = getConfig().getConfigurationSection("warns.actions");
        if (actions != null) {
            String cmd = actions.getString(String.valueOf(count));
            if (cmd != null && !cmd.isBlank()) {
                String run = cmd.replace("{player}", t.name());
                getLogger().info(t.name() + " reached " + count + " warns: " + run);
                Bukkit.dispatchCommand(Bukkit.getConsoleSender(), run);
            }
        }
    }

    private void tell(Player p, Store.Warn w) {
        p.showTitle(Title.title(Msg.MM.deserialize("<gold>Warning"), Msg.MM.deserialize("<white><r>", Msg.p("r", w.reason)),
                Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(800))));
        Msg.send(p, "<gold>You were warned by <white><by></white>: <white><r></white> <gray>(warn #" + w.number + ")",
                Msg.p("by", w.by), Msg.p("r", w.reason));
        Msg.send(p, "<gray>See your warns with <white>/warns</white>. Think it's unfair? <white>/appeal warn " + w.number + " <why></white>");
    }

    private void warns(CommandSender s, String[] a) {
        Target t;
        if (a.length >= 1 && s.hasPermission("jacejustice.warn")) {
            t = target(s, a[0]);
            if (t == null) return;
        } else if (s instanceof Player p) {
            t = new Target(JusticeApi.identity(p), p.getName(), p, null);
        } else {
            Msg.error(s, "Usage: /warns <player>");
            return;
        }
        List<Store.Warn> list = store.warnsOf(t.id());
        if (list.isEmpty()) { Msg.send(s, "<green><n> has no warns.", Msg.p("n", t.name())); return; }
        Msg.send(s, "<gold><n> has " + list.size() + " warn" + (list.size() == 1 ? "" : "s") + ":", Msg.p("n", t.name()));
        for (Store.Warn w : list) {
            Msg.raw(s, " <gray>#" + w.number + "</gray> <white><r></white> <dark_gray>by <by>, " + ago(w.at) + " ago",
                    Msg.p("r", w.reason), Msg.p("by", w.by));
        }
    }

    private void unwarn(CommandSender s, String[] a) {
        Target t = target(s, a[0]);
        if (t == null) return;
        List<Store.Warn> list = store.warnsOf(t.id());
        int removed = 0;
        for (Store.Warn w : list) {
            if (a[1].equalsIgnoreCase("all") || a[1].replace("#", "").equals(String.valueOf(w.number))) {
                store.warns.remove(w);
                removed++;
            }
        }
        if (removed == 0) { Msg.error(s, "<n> has no warn " + a[1] + ". See /warns <n>.", Msg.p("n", t.name())); return; }
        store.save();
        Msg.ok(s, "Took back " + removed + " warn" + (removed == 1 ? "" : "s") + " from <n>.", Msg.p("n", t.name()));
    }

    static String ago(long at) {
        return Msg.formatDuration(Math.max(1000, System.currentTimeMillis() - at));
    }

    // ---- /stop, /spawn and /restart for players -----------------------------------------------

    @EventHandler(priority = EventPriority.LOWEST)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String msg = e.getMessage();
        if (msg.length() < 2) return;
        String label = msg.substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        if (jail.jailed(p) && jail.isJail(p.getWorld())) {
            if (!getConfig().getStringList("jail.allowed-commands").contains(label)) {
                e.setCancelled(true);
                Store.Jail j = jail.of(p);
                Msg.error(p, "You're in jail. Mine " + Math.max(0, j.needed - j.mined) + " more coal to get out, or /appeal.");
            }
            return;
        }
        if (getConfig().getStringList("commands.to-lobby").contains(label)) {
            e.setCancelled(true);
            games.toLobby(p);
        } else if (getConfig().getStringList("commands.restart-game").contains(label)) {
            e.setCancelled(true);
            games.restart(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) return;
            appeals.joined(p);
        }, 40L);
    }

    static Component text(String s) {
        return Component.text(s);
    }
}
