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
 * /nick. Every rank but the default one: a new name everywhere (chat, tab list, the name above your head, join,
 * leave and death messages, commands like /msg and /tpa, tab completion), and nothing shows it's a nickname. Only
 * /nick itself still uses real names. MVP-Jace+ and up can also show a lower rank than theirs while nicked. Mod and
 * up: the nickname works like a second account, so a ban or mute given while nicked belongs to the nickname, and
 * /nick off (or /nick off <player> from staff or the console) takes the nickname off and lifts them.
 */
final class Nicks implements Listener {
    /** A nickname: the name, the real name, when it started, whether it's a second account, the mute before it. */
    record Nick(String nick, String real, long since, boolean account, long muteBefore, String rank) {}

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
        cmd = JCmd.of("nick", "Change your name (/nick <name> [rank], /nick off)").aliases("nickname").perm("jaceskins.command.nick").run(this::command).complete((s, a) -> {
            boolean mayOthers = !(s instanceof Player p) || others(p);
            if (a.length == 1) {
                List<String> l = new ArrayList<>(List.of("off"));
                if (mayOthers) l.addAll(realNames());
                return JCmd.filter(l, a[0]);
            }
            if (a.length == 2 && a[0].equalsIgnoreCase("off")) return mayOthers ? JCmd.filter(realNames(), a[1]) : List.of();
            Player t = a.length >= 2 && mayOthers ? online(a[0]) : null;
            if (t != null && !t.equals(s) && a.length == 3) return JCmd.filter(Ranks.lowerThan(JaceCore.get().data().get(t)), a[2]);
            if (a.length == 2 && s instanceof Player p && fakeRank(p)) return JCmd.filter(Ranks.lowerThan(JaceCore.get().data().get(p)), a[1]);
            return List.of();
        });
        return cmd;
    }

    int count() { return nicks.size(); }

    /** /nick uses real names: everyone online by real name. */
    private List<String> realNames() {
        List<String> l = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            Nick n = nicks.get(p.getUniqueId());
            l.add(n != null ? n.real() : p.getName());
        }
        return l;
    }

    /** Their real name, for the console log (everyone else only sees the nickname). */
    String realName(Player p) {
        Nick n = nicks.get(p.getUniqueId());
        return n == null ? p.getName() : n.real();
    }

    String nickOf(UUID id) {
        Nick n = nicks.get(id);
        return n == null ? null : n.nick();
    }

    /** The rank shown for someone nicked as a lower rank, or null. */
    String shownRank(UUID id) {
        Nick n = nicks.get(id);
        return n == null ? null : n.rank();
    }

    long since(UUID id) {
        Nick n = nicks.get(id);
        return n == null ? 0 : n.since();
    }

    boolean canNick(Player p) {
        if (p.hasPermission("jaceskins.nick")) return true;
        String r = plugin.getConfig().getString("ranks.nick", "above-default");
        return r.equalsIgnoreCase("above-default") ? Ranks.aboveDefault(p) : Ranks.atLeast(p, r, plugin.getLogger());
    }

    /** May show a lower rank than theirs while nicked. */
    boolean fakeRank(Player p) {
        return p.hasPermission("jaceskins.nick.rank") || Ranks.atLeast(p, plugin.getConfig().getString("ranks.lower-rank"), plugin.getLogger());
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
            Msg.send(s, "<gray>/nick <name>" + (self != null && fakeRank(self) ? " [lower rank]" : "") + " <dark_gray>|</dark_gray> /nick off" + (mayOthers ? " <dark_gray>|</dark_gray> /nick <player> <name> [rank] <dark_gray>|</dark_gray> /nick off <player>" : ""));
            if (n != null) Msg.raw(s, "<gray>You're nicked as <white>" + n.nick() + "</white>" + (n.rank() != null ? " with the rank " + n.rank() : "") + (n.account() ? " (like a second account)" : "") + ".");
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
        // /nick <player> <name> [rank]: someone else (real name), for staff and the console.
        Player other = a.length >= 2 && mayOthers ? online(a[0]) : null;
        if (other != null && !other.equals(self)) {
            set(s, other, a[1], a.length >= 3 ? a[2] : null);
            return;
        }
        if (self == null) { Msg.error(s, a.length >= 2 ? Msg.MM.escapeTags(a[0]) + " isn't online." : "Say who: /nick <player> <name>"); return; }
        if (!canNick(self)) { Msg.error(s, "/nick is for ranked players (any rank above the default one)."); return; }
        if (a.length >= 2 && !fakeRank(self)) { Msg.error(s, "Showing a lower rank is for MVP-Jace+ and higher. /nick <name>"); return; }
        set(s, self, a[0], a.length >= 2 ? a[1] : null);
    }

    /** An online player by name or by nickname. */
    private Player online(String name) {
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            if (en.getValue().real().equalsIgnoreCase(name)) {
                Player p = Bukkit.getPlayer(en.getKey());
                if (p != null) return p;
            }
        }
        for (Player p : Bukkit.getOnlinePlayers()) if (!nicks.containsKey(p.getUniqueId()) && p.getName().equalsIgnoreCase(name)) return p;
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
        return d != null && d.nick != null ? d.id : null;  // a nickname from another plugin
    }

    private boolean taken(String nick, UUID by) {
        for (Player p : Bukkit.getOnlinePlayers()) if (!p.getUniqueId().equals(by) && p.getName().equalsIgnoreCase(nick)) return true;
        for (Map.Entry<UUID, Nick> en : nicks.entrySet()) {
            if (!en.getKey().equals(by) && (en.getValue().nick().equalsIgnoreCase(nick) || en.getValue().real().equalsIgnoreCase(nick))) return true;
        }
        PlayerData d = JaceCore.get().data().findByName(nick);
        return d != null && !d.id.equals(by);
    }

    void set(CommandSender by, Player t, String nick, String rankWanted) {
        if (!NICK.matcher(nick).matches()) {
            Msg.error(by, "A nickname is 3 to 16 letters, numbers or _ (it's shown as your name everywhere).");
            return;
        }
        Nick old = nicks.get(t.getUniqueId());
        String real = old != null ? old.real() : t.getName();
        if (nick.equals(real)) { remove(by, t.getUniqueId()); return; }
        if (taken(nick, t.getUniqueId())) { Msg.error(by, "<white>" + nick + "</white> is someone else's name."); return; }
        PlayerData d = JaceCore.get().data().get(t);
        String rank = null;
        if (rankWanted != null) {
            rank = Ranks.find(rankWanted);
            if (rank == null || !Ranks.lowerThan(d).contains(rank)) {
                Msg.error(by, "Pick a rank lower than " + (by.equals(t) ? "yours" : t.getName() + "'s") + ": " + String.join(", ", Ranks.lowerThan(d)));
                return;
            }
        }
        boolean account = old != null ? old.account() : secondAccount(t);
        Nick n = new Nick(nick, real, old != null ? old.since() : System.currentTimeMillis(), account, old != null ? old.muteBefore() : d.muteUntil, rank);
        nicks.put(t.getUniqueId(), n);
        save();
        if (d.nick != null) {  // Jace Core would show "real name" on hover; the name itself carries the nickname now
            d.nick = null;
            d.changed();
        }
        applyName(t, nick);
        String note = account ? " <gray>(It's like a second account: a ban or mute you get while nicked goes away with /nick off.)" : "";
        String shown = rank != null ? " <gray>Everyone sees the rank <white>" + rank + "</white>.</gray>" : "";
        note = shown + note;
        if (by.equals(t)) Msg.ok(t, "Your name is <white>" + nick + "</white> now. <gray>(/nick off to go back)</gray>" + note);
        else {
            Msg.ok(by, "<white>" + real + "</white> is called <white>" + nick + "</white> now." + shown);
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
            var e = bans.getBanEntry(prof);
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
        String was = p.getName();
        if (!was.equals(name)) {
            PlayerProfile now = p.getPlayerProfile();
            PlayerProfile np = Bukkit.createProfile(p.getUniqueId(), name);
            np.setProperties(now.getProperties());
            p.setPlayerProfile(np);
            if (!p.getName().equals(name)) forceName(p, name);
            renameInServer(p, was, name);
        }
        p.displayName(Component.text(name));
        p.playerListName(null);
        refresh(p);
        justiceRefresh(p);
    }

    // ---------------------------------------------------------------- Jace Justice (bans, mutes, jail, warns)

    private boolean justiceHooked;

    /**
     * For a nick that works like a second account, Jace Justice punishes a made-up id for that nick instead of the
     * real player, so a ban, mute or jail given while nicked comes off with the nick. Uses reflection so Jace Skins
     * still loads without Jace Justice.
     */
    void hookJustice() {
        if (justiceHooked || Bukkit.getPluginManager().getPlugin("JaceJustice") == null) return;
        try {
            Class<?> api = Class.forName("com.jace.justice.JusticeApi", true, Bukkit.getPluginManager().getPlugin("JaceJustice").getClass().getClassLoader());
            java.util.function.Function<Player, UUID> identity = this::nickId;
            api.getMethod("setIdentity", java.util.function.Function.class).invoke(null, identity);
            justiceHooked = true;
            plugin.getLogger().info("Bans, mutes and jail from Jace Justice given while nicked (Mod and up) come off with the nick.");
            for (Player p : Bukkit.getOnlinePlayers()) if (nicks.containsKey(p.getUniqueId())) justiceRefresh(p);
        } catch (Throwable e) {
            plugin.getLogger().warning("Couldn't connect to Jace Justice (" + e + "); punishments given while nicked stay on the real player.");
        }
    }

    /** The id Jace Justice uses for this player: one made up for their second-account nick, or null for their own. */
    UUID nickId(Player p) {
        Nick n = nicks.get(p.getUniqueId());
        if (n == null || !n.account()) return null;
        return UUID.nameUUIDFromBytes(("JaceSkins nick " + p.getUniqueId() + " " + n.since()).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private void justiceRefresh(Player p) {
        if (!justiceHooked) return;
        try {
            Class<?> api = Class.forName("com.jace.justice.JusticeApi", true, Bukkit.getPluginManager().getPlugin("JaceJustice").getClass().getClassLoader());
            api.getMethod("refresh", Player.class).invoke(null, p);
        } catch (Throwable e) {
            plugin.getLogger().warning("Couldn't tell Jace Justice about " + realName(p) + "'s nickname (" + e + ").");
        }
    }

    @EventHandler
    public void onPluginEnable(org.bukkit.event.server.PluginEnableEvent e) {
        if (e.getPlugin().getName().equals("JaceJustice")) hookJustice();
    }

    private boolean forceWarned;

    /**
     * Paper keeps the name a player joined with when the profile changes, so put the new name into the server's own
     * copy of their profile, then show them to everyone again so the nametag and tab list update.
     */
    private void forceName(Player p, String name) {
        try {
            Object handle = p.getClass().getMethod("getHandle").invoke(p);
            java.lang.reflect.Field f = null;
            for (Class<?> c = handle.getClass(); c != null && f == null; c = c.getSuperclass()) {
                for (java.lang.reflect.Field x : c.getDeclaredFields()) {
                    if (x.getType().getName().equals("com.mojang.authlib.GameProfile") && !java.lang.reflect.Modifier.isStatic(x.getModifiers())) { f = x; break; }
                }
            }
            if (f == null) throw new NoSuchFieldException("GameProfile");
            f.setAccessible(true);
            Object old = f.get(handle);
            Class<?> gp = old.getClass();
            Object props = null;
            for (String m : List.of("properties", "getProperties")) {
                try { props = gp.getMethod(m).invoke(old); break; } catch (NoSuchMethodException ignored) { }
            }
            Object fresh = null;
            for (var k : gp.getConstructors()) {
                Class<?>[] t = k.getParameterTypes();
                if (t.length == 3 && t[0] == UUID.class && t[1] == String.class && props != null && t[2].isInstance(props)) fresh = k.newInstance(p.getUniqueId(), name, props);
            }
            if (fresh == null) {
                fresh = gp.getConstructor(UUID.class, String.class).newInstance(p.getUniqueId(), name);
                if (props != null) {
                    Object to = gp.getMethod("getProperties").invoke(fresh);
                    to.getClass().getMethod("putAll", Class.forName("com.google.common.collect.Multimap")).invoke(to, props);
                }
            }
            f.set(handle, fresh);
            for (Player o : Bukkit.getOnlinePlayers()) {
                if (o == p || !o.canSee(p)) continue;
                o.hidePlayer(plugin, p);
                o.showPlayer(plugin, p);
            }
            if (!p.getName().equals(name)) throw new IllegalStateException("the name is still " + p.getName());
        } catch (Throwable e) {
            if (!forceWarned) plugin.getLogger().warning("Couldn't change " + p.getName() + "'s name to " + name + " (" + e + "). The nickname still shows in chat and the tab list.");
            forceWarned = true;
        }
    }

    private boolean renameWarned;

    /**
     * The server finds players by name (commands like /msg, /tp, @p and plugins asking for a player by name) in its
     * own list, which still has the name they joined with. Move them to the new name there, so commands use it.
     */
    private void renameInServer(Player p, String from, String to) {
        try {
            Object server = Bukkit.getServer();
            Object list = server.getClass().getMethod("getHandle").invoke(server);
            java.lang.reflect.Field f = null;
            for (Class<?> c = list.getClass(); c != null && f == null; c = c.getSuperclass()) {
                try { f = c.getDeclaredField("playersByName"); } catch (NoSuchFieldException ignored) { }
            }
            if (f == null) throw new NoSuchFieldException("playersByName");
            f.setAccessible(true);
            @SuppressWarnings("unchecked") Map<String, Object> byName = (Map<String, Object>) f.get(list);
            Object handle = p.getClass().getMethod("getHandle").invoke(p);
            byName.remove(from.toLowerCase(Locale.ROOT), handle);
            byName.put(to.toLowerCase(Locale.ROOT), handle);
        } catch (Exception e) {
            if (!renameWarned) plugin.getLogger().warning("Couldn't move nicknames into the server's player list (" + e + "); the name still shows everywhere, but a few commands may need the real name.");
            renameWarned = true;
        }
    }

    /** Puts the rank mask on the server's ranks (again, if a ranks plugin replaced it). */
    void mask() {
        com.jace.core.Hooks.Ranks r = Hooks.ranks;
        if (r == null || r == Hooks.NO_RANKS || r instanceof RankMask) return;
        Hooks.ranks = new RankMask(r, this::shownRank);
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
            n = new Nick(n.nick(), p.getName(), n.since(), n.account(), n.muteBefore(), n.rank());
            nicks.put(p.getUniqueId(), n);
            save();
        }
        Component msg = e.joinMessage();
        if (msg != null) e.joinMessage(msg.replaceText(TextReplacementConfig.builder().matchLiteral(p.getName()).replacement(n.nick()).build()));
        String nick = n.nick();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline() && nicks.containsKey(p.getUniqueId())) applyName(p, nick);
        }, 1);
    }

    /** If another plugin (like a chat plugin) also has /nick, this one wins, so nicknames work the same everywhere. */
    @EventHandler
    public void onLoad(ServerLoadEvent e) {
        hookJustice();
        mask();
        Bukkit.getScheduler().runTaskTimer(plugin, this::mask, 400, 400);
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
                nicks.put(UUID.fromString(k), new Nick(s.getString("nick"), s.getString("real"), s.getLong("since"), s.getBoolean("second-account"), s.getLong("mute-before"), s.getString("rank")));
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
            y.set(k + ".rank", n.rank());
        }
        try {
            y.save(file);
        } catch (IOException ex) {
            plugin.getLogger().warning("Couldn't save nicks.yml: " + ex.getMessage());
        }
    }

    static String lower(String s) { return s.toLowerCase(Locale.ROOT); }
}
