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

import java.math.BigInteger;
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
    private Notices notices;
    private Punish punish;

    public static JaceJustice get() { return instance; }
    Store store() { return store; }
    JailManager jail() { return jail; }
    Appeals appeals() { return appeals; }
    Notices notices() { return notices; }
    Punish punish() { return punish; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        getDataFolder().mkdirs();
        store = new Store(getDataFolder(), getLogger());
        store.load();
        notices = new Notices(this);
        punish = new Punish(this);
        jail = new JailManager(this);
        appeals = new Appeals(this);
        games = new GameCommands(this);
        if (jail.world() == null) getLogger().severe("Couldn't make the jail world " + jail.worldName());
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(jail, this);
        getServer().getPluginManager().registerEvents(appeals, this);
        getServer().getPluginManager().registerEvents(games, this);
        getServer().getPluginManager().registerEvents(punish, this);
        punish.hookSkins();
        appeals.startWebsite();
        List<JCmd> cmds = new ArrayList<>();
        cmds.add(jailCommand());
        cmds.add(JCmd.of("jailworld", "Look around the jail without being jailed. Again to leave").usage("/jailworld").perm("jacejustice.admin").players()
                .run((s, a) -> jail.visit((Player) s)));
        cmds.add(JCmd.of("warn", "Warn a player. Add a time like 7d to make it go away later").usage("/warn [player] [time] [reason]").perm("jacejustice.warn")
                .run(this::warn).complete((s, a) -> a.length == 1 ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        cmds.add(JCmd.of("warns", "See warns").aliases("warnings").usage("/warns [player]").perm(null)
                .run(this::warns).complete((s, a) -> a.length == 1 && s.hasPermission("jacejustice.warn") ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        cmds.add(appeals.appealCommand());
        cmds.add(appeals.appealsCommand());
        cmds.addAll(games.dangerCommands());
        cmds.addAll(punish.commands());
        JaceCore.get().registerCommands(this, cmds);
        Bukkit.getScheduler().runTaskTimer(this, jail::tick, 40L, 20L);
        Bukkit.getScheduler().runTaskTimer(this, punish::tick, 40L, 20L);
        getLogger().info("Jail world " + jail.worldName() + ", " + store.jails.size() + " jailed, " + store.warns.size()
                + " warns, " + store.bans.size() + " bans, " + store.mutes.size() + " mutes, " + store.open().size() + " open appeals");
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

    /** Staff can only punish (or lift) players of a lower rank than their own, and never themselves. The console can do anyone. */
    boolean outranks(CommandSender s, Target t) {
        if (s instanceof Player p && (t.id().equals(p.getUniqueId()) || t.id().equals(JusticeApi.identity(p)) || p.equals(t.online()))) {
            Msg.error(s, "You can't do that to yourself.");
            return false;
        }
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
        return JCmd.of("jail", "Jail a player: they mine coal to get out").usage("/jail [player] [coal] [time] [reason] | /jail list | /jail rebuild").perm(null)
                .run(this::jailCmd).complete((s, a) -> {
                    if (!s.hasPermission("jacejustice.jail")) return List.of();
                    if (a.length == 1) {
                        List<String> l = new ArrayList<>(JCmd.onlineNames(s));
                        l.add("list");
                        return JCmd.filter(l, a[0]);
                    }
                    if (a.length == 2) return List.of("16", "32", "64", "128");
                    if (a.length == 3) return JCmd.filter(List.of("1h", "1d", "7d"), a[2]);
                    return List.of();
                });
    }

    private void jailCmd(CommandSender s, String[] a) {
        if (a.length == 0 || !s.hasPermission("jacejustice.jail")) {
            if (s instanceof Player p && jail.jailed(p)) jail.status(s, jail.of(p));
            else if (s instanceof Player p && s.hasPermission("jacejustice.jail")) punish.players(p, "jail", 0);
            else if (s.hasPermission("jacejustice.jail")) Msg.error(s, "Usage: /jail <player> [coal] [time] [reason], /jail list");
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
        if (a.length == 1 && s instanceof Player p) {
            punish.playerMenuFor(p, t, "jail");
            return;
        }
        BigInteger coal = defaultCoal();
        int i = 1;
        if (a.length > i) {
            BigInteger n = Coal.parse(a[i]);
            if (n != null) { coal = n; i++; }
            else if (a[i].matches("[-+]?[0-9,_]+")) { Msg.error(s, "The coal has to be 1 or more."); return; }
        }
        long ms = 0;
        if (a.length > i) {
            long t2 = Punish.parseTime(a[i]);
            if (t2 >= 0) { ms = t2; i++; }
        }
        doJail(s, t, coal, ms, join(a, i));
    }

    /** ms: let out after this long even without the coal (0 = only by mining). */
    BigInteger defaultCoal() {
        return Coal.parse(getConfig().getString("jail.default-coal", "32"), BigInteger.valueOf(32));
    }

    void doJail(CommandSender s, Target t, BigInteger coal, long ms, String reason) {
        if (coal == null || coal.signum() <= 0) { Msg.error(s, "The coal has to be 1 or more."); return; }
        boolean again = store.jails.containsKey(t.id());
        jail.jail(t.id(), t.name(), coal, reason, by(s), ms > 0 ? System.currentTimeMillis() + ms : 0);
        toStaff("jacejustice.jail", "<white><n></white> " + (again ? "is jailed again" : "was jailed") + " by <white><by></white>: mine <white>" + Coal.text(coal)
                + "</white> coal" + (ms > 0 ? " (or wait " + Punish.timeText(ms) + ")" : "") + (reason.isEmpty() ? "." : ". <gray>(<r>)"),
                Msg.p("n", t.name()), Msg.p("by", by(s)), Msg.p("r", reason));
        if (t.online() == null && online(t.id()) == null) Msg.send(s, "<gray><n> isn't online. They go to jail when they join.", Msg.p("n", t.name()));
    }

    // ---- warns --------------------------------------------------------------------------------

    private void warn(CommandSender s, String[] a) {
        if (a.length == 0) {
            if (s instanceof Player p) punish.players(p, "warn", 0);
            else Msg.error(s, "Usage: /warn <player> [time] <reason>");
            return;
        }
        Target t = target(s, a[0]);
        if (t == null || !outranks(s, t)) return;
        if (a.length == 1) {
            if (s instanceof Player p) punish.playerMenuFor(p, t, "warn");
            else Msg.error(s, "Usage: /warn <player> [time] <reason>");
            return;
        }
        long ms = 0;
        int from = 1;
        long t2 = Punish.parseTime(a[1]);
        if (t2 >= 0 && a.length > 2) { ms = t2; from = 2; }
        doWarn(s, t, ms, join(a, from));
    }

    /** ms: when the warn goes away (0 = never). */
    void doWarn(CommandSender s, Target t, long ms, String reason) {
        Store.Warn w = new Store.Warn();
        w.number = store.nextWarn++;
        w.id = t.id(); w.name = t.name(); w.reason = reason == null ? "" : reason; w.by = by(s); w.at = System.currentTimeMillis();
        w.until = ms > 0 ? w.at + ms : 0;
        store.warns.add(w);
        store.save();
        int count = store.warnsOf(t.id()).size();
        toStaff("jacejustice.warn", "<white><n></white> was warned by <white><by></white> <gray>(warn #" + w.number + ", " + count + " total"
                        + (ms > 0 ? ", goes away in " + Punish.timeText(ms) : "") + ")</gray>: <r>",
                Msg.p("n", t.name()), Msg.p("by", w.by), Msg.p("r", notices.reasonText(w.reason)));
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
        p.sendMessage(notices.warn(w, p.getName()));
        Msg.send(p, "<gray>See your warns with <white>/warns</white>.");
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
            Msg.raw(s, " <gray>#" + w.number + "</gray> <white><r></white> <dark_gray>by <by>, " + ago(w.at) + " ago"
                    + (w.until > 0 ? ", goes away in " + Msg.formatDuration(Math.max(1000, w.until - System.currentTimeMillis())) : ""),
                    Msg.p("r", notices.reasonText(w.reason)), Msg.p("by", w.by));
        }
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
        if (jail.jailed(p)) {
            // No commands at all in jail, unless jail.commands-allowed lists some.
            if (!jail.allowedCommands().contains(label)) {
                e.setCancelled(true);
                Store.Jail j = jail.of(p);
                Msg.error(p, "You can't use commands in jail. Mine " + Coal.text(j.left()) + " more coal to get out" + jail.appealHint() + ".");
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
