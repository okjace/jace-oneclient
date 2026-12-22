package com.jace.core;

import com.jace.core.commands.JCmd;
import com.jace.core.data.DataStore;
import com.jace.core.data.PlayerData;
import com.jace.core.web.WebEditor;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Date;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * The base every Jace plugin uses: player data, messages, commands and the web panel.
 * The features themselves live in Jace Ranks, Jace Chat, Jace Teleport, Jace Economy, Jace Kits and Jace Admin.
 */
public final class JaceCore extends JavaPlugin implements Listener {
    private static JaceCore instance;

    private DataStore data;
    private WebEditor webEditor;
    private Stash stash;
    private final Set<UUID> firstJoins = ConcurrentHashMap.newKeySet();

    public static JaceCore get() {
        return instance;
    }

    public DataStore data() { return data; }
    public WebEditor webEditor() { return webEditor; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        data = new DataStore(this);
        data.loadAll();
        webEditor = new WebEditor(this);
        webEditor.start();
        webEditor.home(new com.jace.core.web.Site(this));   // the public website at "/" (the panel is at /panel)
        getServer().getPluginManager().registerEvents(this, this);
        getServer().getPluginManager().registerEvents(new Settings(), this);
        getServer().getPluginManager().registerEvents(new Pack(this), this);
        getServer().getPluginManager().registerEvents(new OldClients(this), this);
        stash = new Stash(this);
        getServer().getPluginManager().registerEvents(stash, this);
        registerCommands(this, List.of(panelCommand(), seenCommand(), mainCommand(), settingsCommand(),
                JCmd.of("rules", "The server rules").perm(null).run((s, a) -> com.jace.core.web.Site.sendRules(s)),
                JCmd.of("resourcepack", "Get the Jace Server resource pack again").aliases("pack", "rp").perm(null).players()
                        .run((s, a) -> { Pack.offer((org.bukkit.entity.Player) s); Msg.send(s, "<gray>Sent the resource pack. If nothing pops up, set <white>Server Resource Packs</white> to <white>Prompt</white> or <white>Enabled</white> for Jace Server in your server list."); }),
                                JCmd.of("website", "The Jace Server website").aliases("site", "web").perm(null).run((s, a) -> com.jace.core.web.Site.sendLink(s))));
        addPermission(getServer().getPluginManager(), "jacecore.staff");
        // Save changed player data every minute.
        Bukkit.getScheduler().runTaskTimer(this, data::saveChanged, 1200L, 1200L);
        // HTTPS for the web panel: get or renew the certificate now and then (twice a day).
        Bukkit.getScheduler().runTaskTimerAsynchronously(this, () -> webEditor.checkHttps(false), 100L, 20L * 60 * 60 * 12);
        Bukkit.getScheduler().runTask(this, () -> getLogger().info("Bots: " + Clients.status()));
        getLogger().info("Jace Core is ready (" + data.count() + " players known).");
    }

    @Override
    public void onDisable() {
        if (stash != null) stash.restoreAll();
        if (webEditor != null) webEditor.stop();
        if (data != null) data.saveAll();
    }

    // ---------------------------------------------------------------- for the other Jace plugins

    /** Registers commands for a Jace plugin so they win over vanilla commands with the same name. */
    public void registerCommands(Plugin owner, List<JCmd> commands) {
        PluginManager pm = getServer().getPluginManager();
        for (JCmd cmd : commands) {
            if (cmd.getPermission() != null) {
                addPermission(pm, cmd.getPermission());
                addPermission(pm, cmd.getPermission() + ".others");
            }
            Bukkit.getCommandMap().getKnownCommands().remove(cmd.getName());
            for (String alias : cmd.getAliases()) Bukkit.getCommandMap().getKnownCommands().remove(alias);
            Bukkit.getCommandMap().register(owner.getName().toLowerCase(), cmd);
        }
    }

    public static void addPermission(PluginManager pm, String node) {
        if (pm.getPermission(node) == null) pm.addPermission(new Permission(node, PermissionDefault.OP));
    }

    /**
     * The first time a split-off plugin starts, it takes its settings and files from the old Jace Core folder,
     * so nothing set up before the split is lost.
     */
    public void moveOver(JavaPlugin target, List<String> configKeys, String... files) {
        File cfg = new File(target.getDataFolder(), "config.yml");
        boolean fresh = !cfg.exists();
        target.getDataFolder().mkdirs();
        if (target.getResource("config.yml") != null) target.saveDefaultConfig();
        FileConfiguration old = getConfig();
        if (fresh && !configKeys.isEmpty()) {
            boolean moved = false;
            for (String key : configKeys) {
                if (old.contains(key, true)) {
                    target.getConfig().set(key, old.get(key));
                    moved = true;
                }
            }
            if (moved) {
                target.saveConfig();
                target.getLogger().info("Copied settings over from Jace Core's config.yml.");
            }
        }
        for (String f : files) {
            File src = new File(getDataFolder(), f);
            File dst = new File(target.getDataFolder(), f);
            if (src.exists() && !dst.exists()) {
                try {
                    Files.copy(src.toPath(), dst.toPath());
                    target.getLogger().info("Copied " + f + " over from Jace Core.");
                } catch (IOException e) {
                    target.getLogger().warning("Couldn't copy " + f + " from Jace Core: " + e.getMessage());
                }
            }
        }
    }

    /** True while a player's very first join is being handled (so plugins can give kits, money, etc.). */
    public boolean isFirstJoin(Player p) {
        return firstJoins.contains(p.getUniqueId());
    }

    /** The web panel link, sent as a clickable message. */
    public void sendPanelLink(CommandSender s) {
        boolean full;
        int weight;
        if (s instanceof Player p) {
            PlayerData d = data.get(p);
            full = Hooks.ranks.full(d) || p.isOp();
            weight = Hooks.ranks.weight(d);
        } else {
            full = true;
            weight = Integer.MAX_VALUE;
        }
        String link = webEditor.newLink(s.getName(), s instanceof Player p ? p.getUniqueId() : null, weight, full,
                s.hasPermission("jacecore.rank.manage"));
        if (link == null) {
            Msg.error(s, "The web panel is off. Set web-editor.port in Jace Core's config.yml, then /jacecore reload.");
            return;
        }
        Msg.send(s, "<gray>Web panel link (works for <m> minutes, don't share it):", Msg.p("m", webEditor.linkMinutes()));
        s.sendMessage(Component.text(link).color(NamedTextColor.AQUA).decorate(TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.openUrl(link))
                .hoverEvent(HoverEvent.showText(Msg.parse("<gray>Click to open in your browser"))));
        Msg.raw(s, "<dark_gray>Changes only happen when you press Save on the page.");
        if (!(s instanceof Player)) {
            Msg.raw(s, "<yellow>When it's opened, the page shows a 4-digit code. Approve it here with <white>panel approve [code]</white>, or an owner online can press <green>[Approve]</green> in game.");
        }
        if (s instanceof Player p && p.hasPermission("jacepanel.admin")) {
            Msg.raw(s, "<yellow>When you open it, you'll get an <green>[Approve]</green> button here in chat. Only approve it if you opened the link.");
        }
        if (s instanceof Player) Msg.raw(s, "<dark_gray>Tip: you can also log in at <a> with just your name (approve it here in game), or set a panel password on the Account tab.",
                Msg.p("a", webEditor.address()));
    }

    // ---------------------------------------------------------------- joins

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        PlayerData d = data.get(p);
        d.name = p.getName();
        d.lastSeen = System.currentTimeMillis();
        if (d.firstJoin == 0) {
            d.firstJoin = d.lastSeen;
            firstJoins.add(p.getUniqueId());
            Bukkit.getScheduler().runTaskLater(this, () -> firstJoins.remove(p.getUniqueId()), 40L);
        }
        d.changed();
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent e) {
        PlayerData d = data.find(e.getPlayer().getUniqueId());
        if (d == null) return;
        d.lastSeen = System.currentTimeMillis();
        d.changed();
        Bukkit.getScheduler().runTaskAsynchronously(this, () -> data.save(d));
    }

    // ---------------------------------------------------------------- commands

    private JCmd panelCommand() {
        return JCmd.of("panel", "Open the Jace web panel").aliases("webpanel").perm(null).run((s, a) -> {
            if (s instanceof Player p && (webEditor == null || !webEditor.canUse(p.getUniqueId()))) {
                Msg.error(s, "You don't have permission to use the web panel.");
                return;
            }
            if (!(s instanceof Player) && a.length == 2 && (a[0].equalsIgnoreCase("approve") || a[0].equalsIgnoreCase("deny"))) {
                if (webEditor == null) return;
                Msg.send(s, "<gray>" + webEditor.answerFromConsole(a[1], a[0].equalsIgnoreCase("approve")));
                return;
            }
            sendPanelLink(s);
        });
    }

    private JCmd settingsCommand() {
        return JCmd.of("settings", "Change your settings").aliases("options", "prefs").perm(null).players().run((s, a) -> {
            Player p = (Player) s;
            if (a.length >= 2) {
                Settings.Option o = Settings.option(a[0].toLowerCase());
                if (o == null || (o.perm() != null && !p.hasPermission(o.perm()))) { Msg.error(p, "No setting called <n>.", Msg.p("n", a[0])); return; }
                if (!o.values().contains(a[1].toLowerCase())) { Msg.error(p, "Pick one of: <v>", Msg.p("v", String.join(", ", o.values()))); return; }
                Settings.set(p, o.id(), a[1].toLowerCase());
                Msg.ok(p, "<white><n></white> is now <v>.", Msg.p("n", o.name()), Msg.p("v", Settings.nice(a[1].toLowerCase())));
                return;
            }
            Settings.open(p, a.length == 1 ? Character.toUpperCase(a[0].charAt(0)) + a[0].substring(1).toLowerCase() : "General");
        });
    }

    private JCmd seenCommand() {
        return JCmd.of("seen", "When a player was last online").usage("/seen <player>").min(1).run((s, a) -> {
            PlayerData d = data.findByName(a[0]);
            if (d == null) {
                Msg.error(s, "Never heard of <n>.", Msg.p("n", a[0]));
                return;
            }
            Player online = Bukkit.getPlayer(d.id);
            SimpleDateFormat fmt = new SimpleDateFormat("MMM d yyyy");
            if (online != null && (!(s instanceof Player v) || v.canSee(online))) {
                Msg.send(s, "<white><n></white> <green>is online now.</green> <gray>First joined <f>.",
                        Msg.p("n", d.name), Msg.p("f", fmt.format(new Date(d.firstJoin))));
            } else {
                Msg.send(s, "<white><n></white> <gray>was last online <ago> ago. First joined <f>.",
                        Msg.p("n", d.name), Msg.p("ago", Msg.formatDuration(System.currentTimeMillis() - d.lastSeen)),
                        Msg.p("f", fmt.format(new Date(d.firstJoin))));
            }
            if (s.hasPermission("jacecore.staff")) {
                Msg.raw(s, " <gray>Rank: <r>  Money: <m>  Muted: <mu>", Msg.p("r", Hooks.ranks.rankName(d)),
                        Msg.p("m", Hooks.money.format(d.balance)), Msg.p("mu", d.isMuted() ? "yes" : "no"));
            }
        });
    }

    private JCmd mainCommand() {
        return JCmd.of("jacecore", "Jace Core info and reload").perm(null).run((s, a) -> {
            if (a.length > 0 && a[0].equalsIgnoreCase("reload") && s.hasPermission("jacecore.reload")) {
                reloadConfig();
                webEditor.start();
                Msg.ok(s, "Jace Core reloaded. (Each Jace plugin has its own reload, e.g. /rank reload.)");
                return;
            }
            if (a.length > 0 && a[0].equalsIgnoreCase("https") && s.hasPermission("jacecore.reload")) {
                Msg.send(s, "<gray>" + webEditor.httpsStatus());
                if (a.length > 1 && a[1].equalsIgnoreCase("renew")) {
                    Msg.send(s, "<gray>Getting a new certificate now. Watch the console; it takes a minute or two.");
                    Bukkit.getScheduler().runTaskAsynchronously(this, () -> webEditor.checkHttps(true));
                } else Msg.raw(s, "<gray>/jacecore https renew <dark_gray>- get a new certificate now");
                return;
            }
            List<String> parts = new ArrayList<>();
            for (Plugin p : Bukkit.getPluginManager().getPlugins()) {
                if (p.getName().startsWith("Jace") && p != this) {
                    parts.add((p.isEnabled() ? "<green>" : "<red>") + p.getName() + " " + p.getPluginMeta().getVersion() + "</" + (p.isEnabled() ? "green" : "red") + ">");
                }
            }
            Msg.send(s, "<gray>Jace Core <white>v<v></white> <dark_gray>- made for Jace Server", Msg.p("v", getPluginMeta().getVersion()));
            if (!parts.isEmpty()) Msg.raw(s, "<gray>Jace plugins: " + String.join("<gray>, ", parts));
        }).complete((s, a) -> s.hasPermission("jacecore.reload") ? List.of("reload") : List.of());
    }
}
