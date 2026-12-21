package com.jace.skins;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.core.data.PlayerData;
import io.papermc.paper.ban.BanListType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.TextReplacementConfig;
import org.bukkit.BanEntry;
import org.bukkit.Bukkit;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.server.ServerLoadEvent;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Pattern;

/**
 * /nick. MVP-Jace+ and up: a new name everywhere (chat, tab list, the name above your head, join, leave and death
 * messages, /msg, and anything that uses your name). Mod and up: the nickname works like a second account, so a
 * ban or mute given while nicked belongs to the nickname, and /nick off (or /nick off <player> from staff or the
 * console) takes the nickname off and lifts them.
 */
final class Nicks implements Listener {
    /** A nickname: the name, the real name, when it started, whether it's a second account, the mute before it. */
    record Nick(String nick, String real, long since, boolean account, long muteBefore) {}

    static final Pattern NICK = Pattern.compile("[A-Za-z0-9_]{3,16}");

    private final JaceSkins plugin;
    private final Map<UUID, Nick> nicks = new ConcurrentHashMap<>();
    private final File file;
    private JCmd cmd;

    Nicks(JaceSkins plugin) {
        this.plugin = plugin;
        this.file = new File(plugin.getDataFolder(), "nicks.yml");
        load();
    }

    JCmd command() {
        cmd = JCmd.of("nick", "Change your name (/nick <name>, /nick off)").aliases("nickname").run(this::command).complete((s, a) -> {
            if (a.length == 1) {
                List<String> l = new ArrayList<>(List.of("off"));
                if (s.hasPermission("jaceskins.nick.others") || (s instanceof Player p && others(p))) l.addAll(JCmd.onlineNames(s));
                return JCmd.filter(l, a[0]);
            }
            if (a.length == 2 && a[0].equalsIgnoreCase("off") && (!(s instanceof Player p) || others(p))) {
                List<String> l = new ArrayList<>(JCmd.onlineNames(s));
                for (Nick n : nicks.values()) l.add(n.real());
                return JCmd.filter(l, a[1]);
            }
            return List.of();
        });
        return cmd;
    }

    int count() { return nicks.size(); }

    long since(UUID id) {
        Nick n = nicks.get(id);
        return n == null ? 0 : n.since();
    }

    boolean canNick(Player p) {
        return p.hasPermission("jaceskins.nick") || Ranks.atLeast(p, plugin.getConfig().getString("ranks.nick"), plugin.getLogger());
    }

    boolean secondAccount(Player p) {
        return p.hasPermission("jaceskins.nick.account") || Ranks.atLeast(p, plugin.getConfig().getString("ranks.second-account"), plugin.getLogger());
    }

    /** May take someone else's nickname off (and lift what was on it), or give someone a nickname. */
    boolean others(Player p) {
        return p.hasPermission("jaceskins.nick.others") || Ranks.atLeast(p, plugin.getConfig().getString("ranks.second-account"), plugin.getLogger());
    }

    private static boolean staff(CommandSender s) {
        return s instanceof ConsoleCommandSender || !(s instanceof Player);
    }

    // ---------------------------------------------------------------- /nick

    private void command(CommandSender s, String[] a) {
        Player self = s instanceof Player p ? p : null;
        boolean mayOthers = staff(s) || s.hasPermission("jaceskins.nick.others") || (self != null && others(self));
        if (a.length == 0) {
            Nick n = self == null ? null : nicks.get(self.getUniqueId());
            Msg.send(s, "<gray>/nick <name> <dark_gray>|</dark_gray> /nick off" + (mayOthers ? " <dark_gray>|</dark_gray> /nick <player> <name> <dark_gray>|</dark_gray> /nick off <player>" : ""));
            if (n != null) Msg.raw(s, "<gray>You're nicked as <white>" + n.nick() + "</white>" + (n.account() ? " (like a second account)" : "") + ".");
            return;
        }
        if (a[0].equalsIgnoreCase("off") || a[0].equalsIgnoreCase("reset")) {
            if (a.length >= 2) {
                if (!mayOthers) { Msg.error(s, "You can only take your own nickname off: /nick off"); return; }
                UUID id = find(a[1]);
                if (id == null) { Msg.error(s, "Nobody is nicked as " + Msg.MM.escapeTags(a[1]) + "."); return; }
                remove(s, id);
                return;
            }
            if (self == null) { Msg.error(s, "Say who: /nick off <player>"); return; }
            remove(s, self.getUniqueId());
            return;
        }
        if (a.length >= 2) {
            if (!mayOthers) { Msg.error(s, "You can only change your own nickname: /nick <name>"); return; }
            Player t = online(a[0]);
            if (t == null) { Msg.error(s, Msg.MM.escapeTags(a[0]) + " isn't online."); return; }
            set(s, t, a[1]);
            return;
        }
        if (self == null) { Msg.error(s, "Say who: /nick <player> <name>"); return; }
        if (!canNick(self)) { Msg.error(s, "/nick is for MVP-Jace+ and higher."); return; }
        set(s, self, a[0]);
    }

    /** An online player by name or by nickname. */
    private Player online(String name) {
        Player t = Bukkit.getPlayerExact(name);
        if (t != null) return t;
        for (Player p : Bukkit.getOnlinePlayers()) if (p.getName().equalsIgnoreCase(name)) return p;
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            if (en.getValue().real().equalsIgnoreCase(name)) {
                Player p = Bukkit.getPlayer(en.getKey());
                if (p != null) return p;
            }
        }
        return null;
    }

    /** Someone with a nickname, by their real name or their nickname, online or not. */
    private UUID find(String name) {
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            if (en.getValue().nick().equalsIgnoreCase(name) || en.getValue().real().equalsIgnoreCase(name)) return en.getKey();
        }
        Player p = online(name);
        if (p != null) return p.getUniqueId();
        PlayerData d = JaceCore.get().data().findByName(name);
        return d != null && d.nick != null ? d.id : null;
    }

    private boolean taken(String nick, UUID by) {
        for (Player p : Bukkit.getOnlinePlayers()) if (!p.getUniqueId().equals(by) && p.getName().equalsIgnoreCase(nick)) return true;
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            if (!en.getKey().equals(by) && (en.getValue().nick().equalsIgnoreCase(nick) || en.getValue().real().equalsIgnoreCase(nick))) return true;
        }
        PlayerData d = JaceCore.get().data().findByName(nick);
        return d != null && !d.id.equals(by);
    }

    void set(CommandSender by, Player t, String nick) {
        if (!NICK.matcher(nick).matches()) {
            Msg.error(by, "A nickname is 3 to 16 letters, numbers or _ (it's shown as your name everywhere).");
            return;
        }
        Nick old = nicks.get(t.getUniqueId());
        String real = old != null ? old.real() : t.getName();
        if (nick.equals(real)) { remove(by, t.getUniqueId()); return; }
        if (taken(nick, t.getUniqueId())) { Msg.error(by, "<white>" + nick + "</white> is someone else's name."); return; }
        PlayerData d = JaceCore.get().data().get(t);
        boolean account = old != null ? old.account() : secondAccount(t);
        Nick n = new Nick(nick, real, old != null ? old.since() : System.currentTimeMillis(), account, old != null ? old.muteBefore() : d.muteUntil);
        nicks.put(t.getUniqueId(), n);
        save();
        d.nick = nick;
        d.changed();
        applyName(t, nick);
        String note = account ? " <gray>(It's like a second account: a ban or mute you get while nicked goes away with /nick off.)" : "";
        if (by.equals(t)) Msg.ok(t, "Your name is <white>" + nick + "</white> now. <gray>(/nick off to go back)</gray>" + note);
        else {
            Msg.ok(by, "<white>" + real + "</white> is called <white>" + nick + "</white> now.");
            Msg.ok(t, "Your name is <white>" + nick + "</white> now. <gray>(/nick off to go back)</gray>" + note);
        }
    }

    void remove(CommandSender by, UUID id) {
        Nick n = nicks.remove(id);
        PlayerData d = JaceCore.get().data().find(id);
        if (n == null) {
            if (d != null && d.nick != null) {  // a nickname from somewhere else
                d.nick = null;
                d.changed();
                Player p = Bukkit.getPlayer(id);
                if (p != null) refresh(p);
                Msg.ok(by, "Nickname taken off.");
            } else Msg.send(by, by instanceof Player p && p.getUniqueId().equals(id) ? "<gray>You don't have a nickname." : "<gray>They don't have a nickname.");
            return;
        }
        save();
        List<String> lifted = new ArrayList<>();
        if (d != null) {
            d.nick = null;
            if (n.account() && d.muteUntil != 0 && d.muteUntil != n.muteBefore()) {
                d.muteUntil = 0;
                d.muteReason = null;
                lifted.add("mute");
            }
            d.changed();
        }
        if (n.account() && liftBan(id, n)) lifted.add("ban");
        Bukkit.getPluginManager().callEvent(new NickRemovedEvent(id, n.nick(), n.since(), n.account()));
        Player p = Bukkit.getPlayer(id);
        if (p != null) applyName(p, n.real());
        String liftedText = lifted.isEmpty() ? "" : " Lifted the " + String.join(" and the ", lifted) + " from while they were " + n.nick() + ".";
        if (p != null && p.equals(by)) Msg.ok(p, "You're <white>" + n.real() + "</white> again." + liftedText.replace("they were", "you were"));
        else {
            Msg.ok(by, "Took <white>" + n.real() + "</white>'s nickname (" + n.nick() + ") off." + liftedText);
            if (p != null) Msg.ok(p, "You're <white>" + n.real() + "</white> again." + liftedText.replace("they were", "you were"));
        }
        plugin.getLogger().info((by instanceof Player bp ? bp.getName() : "Console") + " took " + n.real() + "'s nickname " + n.nick() + " off"
                + (lifted.isEmpty() ? "" : " and lifted the " + String.join(" and ", lifted)));
    }

    /** A server ban (vanilla /ban, or a plugin using the server's ban list) given since the nickname started. */
    private boolean liftBan(UUID id, Nick n) {
        try {
            ProfileBanList bans = Bukkit.getBanList(BanListType.PROFILE);
            PlayerProfile prof = Bukkit.createProfile(id, n.real());
            BanEntry<org.bukkit.profile.PlayerProfile> e = bans.getBanEntry(prof);
            if (e == null) return false;
            if (e.getCreated() != null && e.getCreated().getTime() < n.since() - 2000) return false;  // from before the nickname
            bans.pardon(prof);
            return true;
        } catch (Exception ex) {
            plugin.getLogger().warning("Couldn't check the ban list for " + n.real() + ": " + ex);
            return false;
        }
    }

    /** Shows the name everywhere: the name above their head, the tab list, chat and messages that use their name. */
    private void applyName(Player p, String name) {
        if (!p.getName().equals(name)) {
            PlayerProfile now = p.getPlayerProfile();
            PlayerProfile np = Bukkit.createProfile(p.getUniqueId(), name);
            np.setProperties(now.getProperties());
            p.setPlayerProfile(np);
        }
        p.displayName(Component.text(name));
        p.playerListName(null);
        refresh(p);
    }

    private static void refresh(Player p) {
        try {
            if (Hooks.display != null) Hooks.display.refresh(p);
        } catch (Exception ignored) {
            // the display name above stays
        }
    }

    // ---------------------------------------------------------------- joining, and owning /nick

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        Nick n = nicks.get(p.getUniqueId());
        if (n == null) return;
        if (!n.real().equals(p.getName())) {  // they changed their Minecraft name
            n = new Nick(n.nick(), p.getName(), n.since(), n.account(), n.muteBefore());
            nicks.put(p.getUniqueId(), n);
            save();
        }
        Component msg = e.joinMessage();
        if (msg != null) e.joinMessage(msg.replaceText(TextReplacementConfig.builder().matchLiteral(p.getName()).replacement(n.nick()).build()));
        PlayerData d = JaceCore.get().data().get(p);
        if (!n.nick().equals(d.nick)) { d.nick = n.nick(); d.changed(); }
        String nick = n.nick();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && nicks.containsKey(p.getUniqueId())) applyName(p, nick);
        }, 1);
    }

    /** If another plugin (like a chat plugin) also has /nick, this one wins, so nicknames work the same everywhere. */
    @EventHandler
    public void onLoad(ServerLoadEvent e) {
        if (cmd == null || !plugin.getConfig().getBoolean("nick.take-over-command", true)) return;
        Map<String, Command> known = Bukkit.getCommandMap().getKnownCommands();
        for (String label : List.of("nick", "nickname")) {
            Command old = known.get(label);
            if (old == cmd) continue;
            known.put(label, cmd);
            if (old != null) plugin.getLogger().info("/" + label + " now uses Jace Skins (it was " + describe(old) + ").");
        }
        for (Player p : Bukkit.getOnlinePlayers()) p.updateCommands();
    }

    private static String describe(Command c) {
        return c instanceof org.bukkit.command.PluginIdentifiableCommand pc ? pc.getPlugin().getName() + "'s" : c.getClass().getSimpleName();
    }

    // ---------------------------------------------------------------- nicks.yml

    private void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        ConfigurationSection sec = y.getConfigurationSection("nicks");
        if (sec == null) return;
        for (String k : sec.getKeys(false)) {
            ConfigurationSection s = sec.getConfigurationSection(k);
            if (s == null) continue;
            try {
                nicks.put(UUID.fromString(k), new Nick(s.getString("nick"), s.getString("real"), s.getLong("since"), s.getBoolean("second-account"), s.getLong("mute-before")));
            } catch (IllegalArgumentException ignored) {
                // not a player id
            }
        }
    }

    private void save() {
        YamlConfiguration y = new YamlConfiguration();
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            String k = "nicks." + en.getKey();
            Nick n = en.getValue();
            y.set(k + ".nick", n.nick());
            y.set(k + ".real", n.real());
            y.set(k + ".since", n.since());
            y.set(k + ".second-account", n.account());
            y.set(k + ".mute-before", n.muteBefore());
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Couldn't save nicks.yml: " + ex.getMessage());
        }
    }

    static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
}
