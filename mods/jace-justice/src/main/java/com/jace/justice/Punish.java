package com.jace.justice;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.core.data.PlayerData;
import io.papermc.paper.ban.BanListType;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.Date;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * /ban, /mute, /unban, /unmute and /punish, with menus, an optional time on every punishment and an
 * "are you sure?" before a ban. No time means forever. /unban and /unmute can also take a time (it
 * happens later) and a reason, which the player sees in chat the next time they join.
 */
final class Punish implements Listener {

    private final JaceJustice plugin;
    /** Chat answers we're waiting for (a typed reason, time or name), by player. */
    private final Map<UUID, Consumer<String>> prompts = new ConcurrentHashMap<>();
    /** Who each online player counts as right now, for the chat thread. */
    private final Map<UUID, UUID> identities = new ConcurrentHashMap<>();
    private final Map<UUID, Long> lastMuteNotice = new ConcurrentHashMap<>();
    private int ticks;

    Punish(JaceJustice plugin) {
        this.plugin = plugin;
    }

    private Store store() { return plugin.store(); }
    private Notices notices() { return plugin.notices(); }

    // ---- times --------------------------------------------------------------------------------

    private static final Pattern PART = Pattern.compile("(\\d{1,6})(mo|[smhdwy])");
    private static final Set<String> FOREVER = Set.of("perm", "permanent", "forever", "never");

    /** A time like 30m, 1h, 7d, 2w, 1mo, 1y or 1d12h. 0 means forever, -1 means it isn't a time. */
    static long parseTime(String s) {
        String t = s.toLowerCase(Locale.ROOT);
        if (FOREVER.contains(t)) return 0;
        Matcher m = PART.matcher(t);
        int end = 0;
        long total = 0;
        while (m.find()) {
            if (m.start() != end) return -1;
            end = m.end();
            long n = Long.parseLong(m.group(1));
            long unit = switch (m.group(2)) {
                case "s" -> 1000L;
                case "m" -> 60_000L;
                case "h" -> 3_600_000L;
                case "d" -> 86_400_000L;
                case "w" -> 7 * 86_400_000L;
                case "mo" -> 30 * 86_400_000L;
                default -> 365 * 86_400_000L;
            };
            total += n * unit;
        }
        return end == t.length() && total > 0 ? total : -1;
    }

    static String timeText(long ms) {
        return ms <= 0 ? "forever" : Msg.formatDuration(ms);
    }

    /** Pulls an optional time off args[from]. Returns {time, next index}. */
    private static long[] time(String[] a, int from) {
        if (a.length > from) {
            long t = parseTime(a[from]);
            if (t >= 0) return new long[]{t, from + 1};
        }
        return new long[]{0, from};
    }

    // ---- who is who ---------------------------------------------------------------------------

    /** True when this id is a real Minecraft account, not a nick's made-up id. */
    boolean real(JaceJustice.Target t) {
        if (t.online() != null) return t.online().getUniqueId().equals(t.id());
        if (t.data() != null && t.data().id.equals(t.id())) return true;
        return Bukkit.getOfflinePlayer(t.id()).hasPlayedBefore();
    }

    private JaceJustice.Target of(Player p) {
        return new JaceJustice.Target(JusticeApi.identity(p), p.getName(), p, JaceCore.get().data().get(p));
    }

    private boolean allowed(CommandSender s, JaceJustice.Target t) {
        return plugin.outranks(s, t);
    }

    /** The online player who counts as this id, or the real account if it's online. */
    private Player onlineAny(UUID id) {
        Player p = plugin.online(id);
        return p != null ? p : Bukkit.getPlayer(id);
    }

    void refreshIdentity(Player p) {
        identities.put(p.getUniqueId(), JusticeApi.identity(p));
    }

    // ---- bans ---------------------------------------------------------------------------------

    void ban(CommandSender s, JaceJustice.Target t, long ms, String reason) {
        long now = System.currentTimeMillis();
        Store.Punishment b = new Store.Punishment();
        b.id = t.id(); b.name = t.name(); b.reason = reason == null ? "" : reason; b.by = JaceJustice.by(s);
        b.since = now; b.until = ms > 0 ? now + ms : 0;
        boolean again = store().bans.containsKey(t.id());
        store().bans.put(t.id(), b);
        store().laterUnbans.remove("ban:" + t.id());
        if (real(t)) {
            try {
                ProfileBanList list = Bukkit.getBanList(BanListType.PROFILE);
                list.addBan(Bukkit.createProfile(t.id(), t.name()), b.reason.isEmpty() ? null : b.reason,
                        b.until == 0 ? null : new Date(b.until), b.by);
            } catch (RuntimeException e) {
                plugin.getLogger().warning("Couldn't add " + t.name() + " to the server's ban list: " + e);
            }
        }
        store().save();
        Player p = onlineAny(t.id());
        if (p != null) p.kick(notices().ban(t.id(), p.getName(), b.reason, b.until, false));
        plugin.toStaff("jacejustice.ban", "<white><n></white> was " + (again ? "banned again" : "banned") + " by <white><by></white> "
                + (b.until == 0 ? "<red>forever</red>" : "for <white>" + timeText(ms) + "</white>") + (b.reason.isEmpty() ? "." : ": <gray><r>"),
                Msg.p("n", t.name()), Msg.p("by", b.by), Msg.p("r", b.reason));
    }

    /** Lifts a ban now. Returns false if they weren't banned. note: tell them the reason when they join. */
    boolean unban(UUID id, String name, String by, String reason, boolean note) {
        Store.Punishment b = store().bans.remove(id);
        boolean listed = false;
        try {
            ProfileBanList list = Bukkit.getBanList(BanListType.PROFILE);
            PlayerProfile profile = Bukkit.createProfile(id, name);
            if (list.isBanned(profile)) {
                list.pardon(profile);
                listed = true;
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't unban " + name + ": " + e);
        }
        store().codes.values().removeIf(c -> c.id.equals(id));
        store().laterUnbans.remove("ban:" + id);
        if (b == null && !listed) {
            store().save();
            return false;
        }
        if (note) store().addNote(id, "unban", by, reason);
        store().save();
        return true;
    }

    boolean banned(UUID id) {
        Store.Punishment b = store().bans.get(id);
        if (b != null && b.active()) return true;
        try {
            return Bukkit.getBanList(BanListType.PROFILE).isBanned(Bukkit.createProfile(id, null));
        } catch (RuntimeException e) {
            return false;
        }
    }

    // ---- mutes --------------------------------------------------------------------------------

    void mute(CommandSender s, JaceJustice.Target t, long ms, String reason) {
        long now = System.currentTimeMillis();
        Store.Punishment m = new Store.Punishment();
        m.id = t.id(); m.name = t.name(); m.reason = reason == null ? "" : reason; m.by = JaceJustice.by(s);
        m.since = now; m.until = ms > 0 ? now + ms : 0;
        boolean again = store().mutes.containsKey(t.id());
        store().mutes.put(t.id(), m);
        store().laterUnbans.remove("mute:" + t.id());
        if (real(t)) {
            PlayerData d = JaceCore.get().data().get(t.id());
            if (d.name == null) d.name = t.name();
            d.muteUntil = m.until == 0 ? -1 : m.until;
            d.muteReason = m.reason;
            d.changed();
            JaceCore.get().data().save(d);
        }
        store().save();
        Player p = plugin.online(t.id());
        if (p != null) {
            p.sendMessage(notices().mute(p.getName(), m.reason, m.until));
            lastMuteNotice.put(p.getUniqueId(), now);
        }
        plugin.toStaff("jacejustice.mute", "<white><n></white> was " + (again ? "muted again" : "muted") + " by <white><by></white> "
                + (m.until == 0 ? "<red>forever</red>" : "for <white>" + timeText(ms) + "</white>") + (m.reason.isEmpty() ? "." : ": <gray><r>"),
                Msg.p("n", t.name()), Msg.p("by", m.by), Msg.p("r", m.reason));
    }

    boolean unmute(UUID id, String by, String reason, boolean note) {
        Store.Punishment m = store().mutes.remove(id);
        boolean was = m != null && m.active();
        PlayerData d = JaceCore.get().data().find(id);
        if (d != null && d.muteUntil != 0) {
            was = was || d.muteUntil < 0 || d.muteUntil > System.currentTimeMillis();
            d.muteUntil = 0;
            d.muteReason = null;
            d.changed();
            JaceCore.get().data().save(d);
        }
        store().laterUnbans.remove("mute:" + id);
        if (!was) {
            store().save();
            return false;
        }
        Player p = plugin.online(id);
        if (p != null && note) {
            p.sendMessage(notices().lifted("unmute", p.getName(), by, reason));
        } else if (note) {
            store().addNote(id, "unmute", by, reason);
        }
        store().save();
        return true;
    }

    /** The mute on this id, from Jace Justice or from Jace Core (another mute command). Null if not muted. */
    Store.Punishment muteOf(UUID id, UUID realId) {
        Store.Punishment m = store().mutes.get(id);
        if (m != null && m.active()) return m;
        if (!id.equals(realId)) return null;
        PlayerData d = JaceCore.get().data().find(realId);
        if (d == null || d.muteUntil == 0) return null;
        if (d.muteUntil > 0 && d.muteUntil < System.currentTimeMillis()) return null;
        Store.Punishment fromCore = new Store.Punishment();
        fromCore.id = realId; fromCore.name = d.name; fromCore.reason = d.muteReason == null ? "" : d.muteReason;
        fromCore.until = Math.max(0, d.muteUntil);
        return fromCore;
    }

    Store.Punishment muteOf(Player p) {
        UUID id = identities.getOrDefault(p.getUniqueId(), p.getUniqueId());
        return muteOf(id, p.getUniqueId());
    }

    private void tellMuted(Player p, Store.Punishment m) {
        long now = System.currentTimeMillis();
        Long last = lastMuteNotice.get(p.getUniqueId());
        if (last == null || now - last > 60_000) {
            lastMuteNotice.put(p.getUniqueId(), now);
            p.sendMessage(notices().mute(p.getName(), m.reason, m.until));
        } else {
            Msg.error(p, "You're muted. It ends <e>.", Msg.p("e", notices().expires(m.until)));
        }
    }

    // ---- commands -----------------------------------------------------------------------------

    List<JCmd> commands() {
        List<JCmd> l = new ArrayList<>();
        l.add(JCmd.of("ban", "Ban a player. Add a time like 7d, or leave it out for forever").aliases("tempban")
                .usage("/ban [player] [time] [reason]").perm("jacejustice.ban").run((s, a) -> punishCmd(s, a, "ban")).complete(this::completeTime));
        l.add(JCmd.of("mute", "Mute a player. Add a time like 1h, or leave it out for forever").aliases("tempmute")
                .usage("/mute [player] [time] [reason]").perm("jacejustice.mute").run((s, a) -> punishCmd(s, a, "mute")).complete(this::completeTime));
        l.add(JCmd.of("unban", "Unban a player now or later, with a reason they see when they join").aliases("pardon")
                .usage("/unban [player] [time] [reason]").perm("jacejustice.ban").run((s, a) -> liftCmd(s, a, "unban"))
                .complete((s, a) -> a.length == 1 ? JCmd.filter(names(store().bans), a[0]) : a.length == 2 ? JCmd.filter(List.of("1h", "1d", "7d"), a[1]) : List.of()));
        l.add(JCmd.of("unmute", "Unmute a player now or later").usage("/unmute [player] [time] [reason]").perm("jacejustice.mute")
                .run((s, a) -> liftCmd(s, a, "unmute"))
                .complete((s, a) -> a.length == 1 ? JCmd.filter(names(store().mutes), a[0]) : List.of()));
        l.add(JCmd.of("unjail", "Let a player out of jail now or later, with a reason they see").usage("/unjail [player] [time] [reason]").perm("jacejustice.jail")
                .run((s, a) -> liftCmd(s, a, "unjail"))
                .complete((s, a) -> a.length == 1 ? JCmd.filter(jailedNames(), a[0]) : a.length == 2 ? JCmd.filter(List.of("1h", "1d", "7d"), a[1]) : List.of()));
        l.add(JCmd.of("unwarn", "Take back a warn now or later, with a reason they see").aliases("delwarn").usage("/unwarn [player] [number|all] [time] [reason]")
                .perm("jacejustice.warn").run(this::unwarnCmd)
                .complete((s, a) -> a.length == 1 ? JCmd.filter(warnedNames(), a[0]) : a.length == 2 ? JCmd.filter(warnNumbers(a[0]), a[1]) : List.of()));
        l.add(JCmd.of("punish", "Open the punish menu").aliases("punishments").usage("/punish [player]").perm("jacejustice.staff").players()
                .run((s, a) -> {
                    Player p = (Player) s;
                    if (a.length == 0) { players(p, null, 0); return; }
                    JaceJustice.Target t = plugin.target(s, a[0]);
                    if (t != null) playerMenu(p, t);
                }).complete((s, a) -> a.length == 1 ? JCmd.filter(JCmd.onlineNames(s), a[0]) : List.of()));
        return l;
    }

    private List<String> completeTime(CommandSender s, String[] a) {
        if (a.length == 1) return JCmd.filter(JCmd.onlineNames(s), a[0]);
        if (a.length == 2) return JCmd.filter(List.of("1h", "1d", "3d", "7d", "30d", "perm"), a[1]);
        return List.of();
    }

    private List<String> jailedNames() {
        List<String> l = new ArrayList<>();
        for (Store.Jail j : store().jails.values()) if (j.name != null) l.add(j.name);
        return l;
    }

    private List<String> warnedNames() {
        java.util.Set<String> l = new java.util.LinkedHashSet<>();
        long now = System.currentTimeMillis();
        for (Store.Warn w : store().warns) if (w.name != null && (w.until == 0 || w.until > now)) l.add(w.name);
        return new ArrayList<>(l);
    }

    private List<String> warnNumbers(String name) {
        List<String> l = new ArrayList<>(List.of("all"));
        long now = System.currentTimeMillis();
        for (Store.Warn w : store().warns) if (name.equalsIgnoreCase(w.name) && (w.until == 0 || w.until > now)) l.add(String.valueOf(w.number));
        return l;
    }

    private static List<String> names(Map<UUID, Store.Punishment> map) {
        List<String> l = new ArrayList<>();
        for (Store.Punishment p : map.values()) if (p.name != null && p.active()) l.add(p.name);
        return l;
    }

    /** /ban and /mute. Only a name opens the menu at the time step. Nothing opens the player list. */
    private void punishCmd(CommandSender s, String[] a, String type) {
        if (a.length == 0) {
            if (s instanceof Player p) players(p, type, 0);
            else Msg.error(s, "Usage: /" + type + " <player> [time] [reason]");
            return;
        }
        JaceJustice.Target t = plugin.target(s, a[0]);
        if (t == null || !allowed(s, t)) return;
        if (a.length == 1 && s instanceof Player p) {
            Draft d = new Draft(t, type);
            timeMenu(p, d);
            return;
        }
        long[] tm = time(a, 1);
        String reason = JaceJustice.join(a, (int) tm[1]);
        Draft d = new Draft(t, type);
        d.ms = tm[0];
        d.reason = reason;
        if (type.equals("ban") && s instanceof Player p) confirm(p, d);
        else apply(s, d);
    }

    /** /unban, /unmute and /unjail: [player] [time] [reason]. */
    private void liftCmd(CommandSender s, String[] a, String type) {
        if (a.length == 0) {
            if (s instanceof Player p) liftList(p, type, 0);
            else Msg.error(s, "Usage: /" + type + " <player> [time] [reason]");
            return;
        }
        JaceJustice.Target t = type.equals("unjail") ? jailTarget(s, a[0]) : liftTarget(s, a[0], type.equals("unban") ? store().bans : store().mutes);
        if (t == null || !allowed(s, t)) return;
        if (a.length == 1 && s instanceof Player p) {
            timeMenu(p, new Draft(t, type));
            return;
        }
        long[] tm = time(a, 1);
        Draft d = new Draft(t, type);
        d.ms = tm[0];
        d.reason = JaceJustice.join(a, (int) tm[1]);
        apply(s, d);
    }

    /** /unwarn [player] [number|all] [time] [reason]. A player alone opens their warns. */
    private void unwarnCmd(CommandSender s, String[] a) {
        if (a.length == 0) {
            if (s instanceof Player p) liftList(p, "unwarn", 0);
            else Msg.error(s, "Usage: /unwarn <player> <number|all> [time] [reason]");
            return;
        }
        JaceJustice.Target t = warnTarget(s, a[0]);
        if (t == null || !allowed(s, t)) return;
        if (a.length == 1) {
            if (s instanceof Player p) warnMenu(p, t);
            else Msg.error(s, "Usage: /unwarn <player> <number|all> [time] [reason]");
            return;
        }
        int ref;
        if (a[1].equalsIgnoreCase("all")) ref = 0;
        else {
            try {
                ref = Integer.parseInt(a[1].replace("#", ""));
            } catch (NumberFormatException bad) {
                Msg.error(s, "Which warn? Give its number from /warns <n>, or all.", Msg.p("n", t.name()));
                return;
            }
            Store.Warn w = store().warn(ref);
            if (w == null || !w.id.equals(t.id())) { Msg.error(s, "<n> has no warn " + a[1] + ". See /warns <n>.", Msg.p("n", t.name())); return; }
        }
        Draft d = new Draft(t, "unwarn");
        d.ref = ref;
        if (a.length == 2 && s instanceof Player p) { timeMenu(p, d); return; }
        long[] tm = time(a, 2);
        d.ms = tm[0];
        d.reason = JaceJustice.join(a, (int) tm[1]);
        apply(s, d);
    }

    private JaceJustice.Target jailTarget(CommandSender s, String name) {
        for (Store.Jail j : store().jails.values()) {
            if (name.equalsIgnoreCase(j.name)) {
                Player in = plugin.online(j.id);
                return new JaceJustice.Target(j.id, j.name, in, in != null ? JaceCore.get().data().get(in) : JaceCore.get().data().find(j.holder != null ? j.holder : j.id));
            }
        }
        return plugin.target(s, name);
    }

    private JaceJustice.Target warnTarget(CommandSender s, String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online == null) {
            for (Store.Warn w : store().warns) if (name.equalsIgnoreCase(w.name)) return new JaceJustice.Target(w.id, w.name, null, JaceCore.get().data().find(w.id));
        }
        return plugin.target(s, name);
    }

    private JaceJustice.Target liftTarget(CommandSender s, String name, Map<UUID, Store.Punishment> map) {
        for (Store.Punishment p : map.values()) {
            if (name.equalsIgnoreCase(p.name)) return new JaceJustice.Target(p.id, p.name, null, JaceCore.get().data().find(p.id));
        }
        return plugin.target(s, name);
    }

    // ---- doing it -----------------------------------------------------------------------------

    /** What's being picked in the menus. ms: -1 not picked yet, 0 forever (or now, for lifting). */
    static final class Draft {
        final JaceJustice.Target t;
        final String type;
        long ms = -1;
        java.math.BigInteger coal;
        /** For /unwarn: the warn's number (0 = all). */
        int ref;
        String reason;
        Draft(JaceJustice.Target t, String type) { this.t = t; this.type = type; }
    }

    void apply(CommandSender s, Draft d) {
        if (!allowed(s, d.t)) return;
        String reason = d.reason == null ? "" : d.reason.trim();
        long ms = Math.max(0, d.ms);
        switch (d.type) {
            case "ban" -> ban(s, d.t, ms, reason);
            case "mute" -> mute(s, d.t, ms, reason);
            case "jail" -> plugin.doJail(s, d.t, d.coal != null ? d.coal : plugin.defaultCoal(), ms, reason);
            case "warn" -> plugin.doWarn(s, d.t, ms, reason);
            case "unban", "unmute", "unjail", "unwarn" -> lift(s, d, reason, ms);
            default -> { }
        }
    }

    /** What each lift is called: the LaterUnban type and the words for staff. */
    private static String laterType(String type) {
        return switch (type) {
            case "unban" -> "ban";
            case "unmute" -> "mute";
            case "unjail" -> "jail";
            default -> "warn";
        };
    }

    private static String perm(String laterType) {
        return switch (laterType) {
            case "ban" -> "jacejustice.ban";
            case "mute" -> "jacejustice.mute";
            case "jail" -> "jacejustice.jail";
            default -> "jacejustice.warn";
        };
    }

    private static String done(String laterType, int ref) {
        return switch (laterType) {
            case "ban" -> "unbanned";
            case "mute" -> "unmuted";
            case "jail" -> "let out of jail";
            default -> ref == 0 ? "given back all their warns" : "given back warn #" + ref;
        };
    }

    /** Is there anything to lift? */
    private boolean has(String laterType, UUID id, int ref) {
        return switch (laterType) {
            case "ban" -> banned(id);
            case "mute" -> muteOf(id, id) != null || store().mutes.containsKey(id);
            case "jail" -> store().jails.containsKey(id);
            default -> ref == 0 ? !store().warnsOf(id).isEmpty() : store().warn(ref) != null;
        };
    }

    private void lift(CommandSender s, Draft d, String reason, long later) {
        String lt = laterType(d.type);
        String by = JaceJustice.by(s);
        if (!has(lt, d.t.id(), d.ref)) {
            Msg.error(s, "<n> " + switch (lt) {
                case "ban" -> "isn't banned.";
                case "mute" -> "isn't muted.";
                case "jail" -> "isn't in jail.";
                default -> d.ref == 0 ? "has no warns." : "has no warn #" + d.ref + ".";
            }, Msg.p("n", d.t.name()));
            return;
        }
        if (later > 0) {
            Store.LaterUnban u = new Store.LaterUnban();
            u.type = lt; u.id = d.t.id(); u.name = d.t.name(); u.reason = reason; u.by = by; u.ref = d.ref;
            u.at = System.currentTimeMillis() + later;
            store().laterUnbans.put(u.key(), u);
            store().save();
            plugin.toStaff(perm(lt), "<white><n></white> will be " + done(lt, d.ref) + " in <white>" + timeText(later)
                    + "</white> <gray>(by <by>)</gray>" + (reason.isEmpty() ? "" : ": <gray><r>"), Msg.p("n", d.t.name()), Msg.p("by", by), Msg.p("r", reason));
            return;
        }
        if (!liftNow(lt, d.t.id(), d.t.name(), by, reason, d.ref)) {
            Msg.error(s, "Nothing to lift for <n>.", Msg.p("n", d.t.name()));
            return;
        }
        plugin.toStaff(perm(lt), "<white><n></white> was " + done(lt, d.ref) + " by <white><by></white>"
                + (reason.isEmpty() ? "." : ": <gray><r>"), Msg.p("n", d.t.name()), Msg.p("by", by), Msg.p("r", reason));
    }

    /** Lifts it now and tells them why (in chat now, or when they next join). */
    boolean liftNow(String laterType, UUID id, String name, String by, String reason, int ref) {
        return switch (laterType) {
            case "ban" -> unban(id, name, by, reason, true);
            case "mute" -> unmute(id, by, reason, true);
            case "jail" -> unjail(id, name, by, reason);
            default -> unwarn(id, name, by, reason, ref);
        };
    }

    boolean unjail(UUID id, String name, String by, String reason) {
        Player p = plugin.online(id);
        Component notice = p == null ? null : notices().lifted("unjail", p.getName(), by, reason);
        store().laterUnbans.remove(Store.LaterUnban.key("jail", id, 0));
        if (!plugin.jail().release(id, "let out by " + by, notice)) return false;
        if (p == null) { store().addNote(id, "unjail", by, reason); store().save(); }
        return true;
    }

    boolean unwarn(UUID id, String name, String by, String reason, int ref) {
        int removed = 0;
        for (Store.Warn w : store().warnsOf(id)) {
            if (ref == 0 || w.number == ref) { store().warns.remove(w); removed++; }
        }
        store().laterUnbans.remove(Store.LaterUnban.key("warn", id, ref));
        if (removed == 0) return false;
        Player p = plugin.online(id);
        if (p != null) p.sendMessage(notices().lifted("unwarn", p.getName(), by, reason));
        else store().addNote(id, "unwarn", by, reason);
        store().save();
        return true;
    }

    // ---- menus --------------------------------------------------------------------------------

    static final class Menu implements InventoryHolder {
        final Inventory inv;
        final Map<Integer, Consumer<Player>> clicks = new HashMap<>();
        Menu(int rows, String title) {
            inv = Bukkit.createInventory(this, rows * 9, Msg.MM.deserialize(title));
        }
        Menu put(int slot, ItemStack item, Consumer<Player> click) {
            inv.setItem(slot, item);
            if (click != null) clicks.put(slot, click);
            return this;
        }
        @Override public Inventory getInventory() { return inv; }
    }

    static ItemStack item(Material m, String name, String... lore) {
        return item(new ItemStack(m), name, lore);
    }

    static ItemStack item(ItemStack it, String name, String... lore) {
        ItemMeta meta = it.getItemMeta();
        meta.displayName(Msg.MM.deserialize("<!italic>" + name));
        List<Component> l = new ArrayList<>();
        for (String s : lore) l.add(Msg.MM.deserialize("<!italic><gray>" + s));
        meta.lore(l);
        meta.addItemFlags(ItemFlag.values());
        it.setItemMeta(meta);
        return it;
    }

    /** Names and reasons go in as plain text so they can't add colors. */
    private static String safe(String s) {
        return s == null ? "" : Msg.MM.escapeTags(s);
    }

    private ItemStack head(UUID id, String name, String... lore) {
        ItemStack it = new ItemStack(Material.PLAYER_HEAD);
        if (it.getItemMeta() instanceof SkullMeta sm) {
            sm.setOwningPlayer(Bukkit.getOfflinePlayer(id));
            it.setItemMeta(sm);
        }
        return item(it, "<yellow>" + safe(name), lore);
    }

    private static void open(Player p, Menu m) {
        p.openInventory(m.inv);
    }

    private static final String[] TYPE_NAMES = {"ban", "mute", "jail", "warn"};

    private String title(String type) {
        return switch (type) {
            case "ban" -> "Ban";
            case "mute" -> "Mute";
            case "jail" -> "Jail";
            case "warn" -> "Warn";
            case "unban" -> "Unban";
            case "unmute" -> "Unmute";
            case "unjail" -> "Unjail";
            case "unwarn" -> "Unwarn";
            default -> "Punish";
        };
    }

    private boolean can(Player p, String type) {
        return switch (type) {
            case "ban", "unban" -> p.hasPermission("jacejustice.ban");
            case "mute", "unmute" -> p.hasPermission("jacejustice.mute");
            case "jail", "unjail" -> p.hasPermission("jacejustice.jail");
            case "warn", "unwarn" -> p.hasPermission("jacejustice.warn");
            default -> false;
        };
    }

    /** Pick an online player (or type a name). type null opens their punish menu. */
    void players(Player staff, String type, int page) {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        online.removeIf(o -> o.equals(staff));
        // Only players with a lower rank, the same rule as the commands.
        int mine = com.jace.core.Hooks.weight(staff);
        online.removeIf(o -> com.jace.core.Hooks.ranks.weight(JaceCore.get().data().get(o)) >= mine);
        online.sort(Comparator.comparing(o -> o.getName().toLowerCase(Locale.ROOT)));
        int pages = Math.max(1, (online.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>" + (type == null ? "Punish" : title(type)) + ": pick a player");
        for (int i = 0; i < 45 && pg * 45 + i < online.size(); i++) {
            Player o = online.get(pg * 45 + i);
            JaceJustice.Target t = of(o);
            m.put(i, head(o.getUniqueId(), o.getName(), status(t).toArray(String[]::new)), p -> picked(p, t, type));
        }
        if (pg > 0) m.put(45, item(Material.ARROW, "<white>Back a page"), p -> players(p, type, pg - 1));
        m.put(49, item(Material.NAME_TAG, "<white>Type a name", "For someone who isn't online"), p -> ask(p, "Type the player's name in chat.", name -> {
            JaceJustice.Target t = plugin.target(p, name.trim());
            if (t != null) picked(p, t, type);
        }));
        if (pg < pages - 1) m.put(53, item(Material.ARROW, "<white>Next page"), p -> players(p, type, pg + 1));
        open(staff, m);
    }

    /** Skips the player list: straight to the coal or time step for this player. */
    void playerMenuFor(Player staff, JaceJustice.Target t, String type) {
        picked(staff, t, type);
    }

    private void picked(Player staff, JaceJustice.Target t, String type) {
        if (type == null) { playerMenu(staff, t); return; }
        if (!allowed(staff, t)) { staff.closeInventory(); return; }
        Draft d = new Draft(t, type);
        if (type.equals("jail")) coalMenu(staff, d);
        else timeMenu(staff, d);
    }

    private List<String> status(JaceJustice.Target t) {
        List<String> l = new ArrayList<>();
        Store.Punishment b = store().bans.get(t.id());
        if (b != null && b.active()) l.add("<red>Banned</red> " + (b.until == 0 ? "forever" : "for " + Msg.formatDuration(b.until - System.currentTimeMillis())));
        Store.Punishment mu = muteOf(t.id(), t.online() != null ? t.online().getUniqueId() : t.id());
        if (mu != null) l.add("<red>Muted</red> " + (mu.until == 0 ? "forever" : "for " + Msg.formatDuration(Math.max(1000, mu.until - System.currentTimeMillis()))));
        Store.Jail j = store().jails.get(t.id());
        if (j != null) l.add("<red>Jailed</red>: " + Coal.text(j.mined) + "/" + Coal.text(j.needed) + " coal");
        int warns = store().warnsOf(t.id()).size();
        l.add(warns == 0 ? "No warns" : "<gold>" + warns + " warn" + (warns == 1 ? "" : "s"));
        return l;
    }

    void playerMenu(Player staff, JaceJustice.Target t) {
        if (!allowed(staff, t)) { staff.closeInventory(); return; }
        Menu m = new Menu(4, "<dark_gray>Punish " + safe(t.name()));
        m.put(4, head(t.id(), t.name(), status(t).toArray(String[]::new)), null);
        int[] slots = {10, 12, 14, 16};
        Material[] icons = {Material.BARRIER, Material.PAPER, Material.IRON_BARS, Material.BELL};
        String[] about = {"They can't join until it ends", "They can't chat until it ends", "They mine coal to get out", "A warning they can see"};
        for (int i = 0; i < 4; i++) {
            String type = TYPE_NAMES[i];
            if (!can(staff, type)) continue;
            m.put(slots[i], item(icons[i], "<red>" + title(type), about[i]), p -> picked(p, t, type));
        }
        if (banned(t.id()) && can(staff, "unban")) m.put(20, item(Material.LIME_DYE, "<green>Unban"), p -> timeMenu(p, new Draft(t, "unban")));
        if ((store().mutes.containsKey(t.id()) || muteOf(t.id(), t.id()) != null) && can(staff, "unmute"))
            m.put(22, item(Material.LIME_DYE, "<green>Unmute"), p -> timeMenu(p, new Draft(t, "unmute")));
        if (store().jails.containsKey(t.id()) && can(staff, "unjail"))
            m.put(24, item(Material.LIME_DYE, "<green>Let out of jail"), p -> timeMenu(p, new Draft(t, "unjail")));
        if (!store().warnsOf(t.id()).isEmpty() && can(staff, "unwarn"))
            m.put(33, item(Material.LIME_DYE, "<green>Take back a warn"), p -> warnMenu(p, t));
        if (can(staff, "warn")) m.put(31, item(Material.BOOK, "<white>See warns", "Shows them in chat"), p -> {
            p.closeInventory();
            p.performCommand("warns " + t.name());
        });
        open(staff, m);
    }

    /** Who can be lifted, for /unban, /unmute, /unjail and /unwarn with no name. */
    private void liftList(Player staff, String type, int page) {
        record Row(JaceJustice.Target t, String[] lore) {}
        List<Row> list = new ArrayList<>();
        switch (type) {
            case "unban", "unmute" -> {
                for (Store.Punishment b : (type.equals("unban") ? store().bans : store().mutes).values()) {
                    if (!b.active()) continue;
                    list.add(new Row(new JaceJustice.Target(b.id, b.name, null, JaceCore.get().data().find(b.id)),
                            new String[]{"By " + safe(b.by), "Reason: " + safe(notices().reasonText(b.reason)), b.until == 0 ? "Forever" : "Ends " + safe(notices().expires(b.until))}));
                }
            }
            case "unjail" -> {
                for (Store.Jail j : store().jails.values()) {
                    list.add(new Row(jailTarget(staff, j.name == null ? j.id.toString() : j.name),
                            new String[]{"By " + safe(j.by), "Reason: " + safe(notices().reasonText(j.reason)), "Mined " + Coal.text(j.mined) + " of " + Coal.text(j.needed) + " coal"}));
                }
            }
            default -> {
                java.util.Map<UUID, Integer> counts = new java.util.LinkedHashMap<>();
                java.util.Map<UUID, String> who = new HashMap<>();
                long now = System.currentTimeMillis();
                for (Store.Warn w : store().warns) {
                    if (w.until != 0 && w.until <= now) continue;
                    counts.merge(w.id, 1, Integer::sum);
                    who.put(w.id, w.name);
                }
                for (Map.Entry<UUID, Integer> e : counts.entrySet()) {
                    list.add(new Row(new JaceJustice.Target(e.getKey(), who.get(e.getKey()), null, JaceCore.get().data().find(e.getKey())),
                            new String[]{e.getValue() + " warn" + (e.getValue() == 1 ? "" : "s")}));
                }
            }
        }
        list.removeIf(r -> r.t() == null || r.t().name() == null);
        list.sort(Comparator.comparing(r -> r.t().name().toLowerCase(Locale.ROOT)));
        if (list.isEmpty()) {
            Msg.send(staff, "<green>" + switch (type) {
                case "unban" -> "Nobody is banned with Jace Justice.";
                case "unmute" -> "Nobody is muted with Jace Justice.";
                case "unjail" -> "Nobody is in jail.";
                default -> "Nobody has a warn.";
            } + (type.equals("unban") || type.equals("unmute") ? " <gray>/" + type + " <player> works for others." : ""));
            return;
        }
        int pages = Math.max(1, (list.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>" + title(type) + ": pick a player");
        for (int i = 0; i < 45 && pg * 45 + i < list.size(); i++) {
            Row r = list.get(pg * 45 + i);
            JaceJustice.Target t = r.t();
            m.put(i, head(t.id(), t.name(), r.lore()), p -> {
                if (!allowed(p, t)) { p.closeInventory(); return; }
                if (type.equals("unwarn")) warnMenu(p, t);
                else timeMenu(p, new Draft(t, type));
            });
        }
        if (pg > 0) m.put(45, item(Material.ARROW, "<white>Back a page"), p -> liftList(p, type, pg - 1));
        if (pg < pages - 1) m.put(53, item(Material.ARROW, "<white>Next page"), p -> liftList(p, type, pg + 1));
        open(staff, m);
    }

    /** One player's warns: pick one to take back, or all of them. */
    void warnMenu(Player staff, JaceJustice.Target t) {
        if (!allowed(staff, t)) { staff.closeInventory(); return; }
        List<Store.Warn> warns = store().warnsOf(t.id());
        if (warns.isEmpty()) { staff.closeInventory(); Msg.send(staff, "<green><n> has no warns.", Msg.p("n", t.name())); return; }
        Menu m = new Menu(6, "<dark_gray>Unwarn " + safe(t.name()) + ": which warn?");
        for (int i = 0; i < 45 && i < warns.size(); i++) {
            Store.Warn w = warns.get(i);
            m.put(i, item(Material.PAPER, "<gold>Warn #" + w.number, "Reason: " + safe(notices().reasonText(w.reason)), "By " + safe(w.by),
                    JaceJustice.ago(w.at) + " ago"), p -> {
                Draft d = new Draft(t, "unwarn");
                d.ref = w.number;
                timeMenu(p, d);
            });
        }
        m.put(49, item(Material.LIME_DYE, "<green>All of them", warns.size() + " warn" + (warns.size() == 1 ? "" : "s")), p -> timeMenu(p, new Draft(t, "unwarn")));
        open(staff, m);
    }

    private void coalMenu(Player staff, Draft d) {
        Menu m = new Menu(3, "<dark_gray>Jail " + safe(d.t.name()) + ": how much coal?");
        int[] amounts = {8, 16, 32, 64, 128, 256};
        for (int i = 0; i < amounts.length; i++) {
            int n = amounts[i];
            m.put(10 + i, item(new ItemStack(Material.COAL, Math.min(64, n)), "<white>" + n + " coal"),
                    p -> { d.coal = java.math.BigInteger.valueOf(n); timeMenu(p, d); });
        }
        m.put(16, item(Material.OAK_SIGN, "<white>Type an amount", "Any number, as big as you want"), p -> ask(p, "Type how much coal. Any number works, as big as you want.", text -> {
            java.math.BigInteger n = Coal.parse(text);
            if (n == null) { Msg.error(p, "That isn't a number of 1 or more."); return; }
            d.coal = n;
            timeMenu(p, d);
        }));
        open(staff, m);
    }

    void timeMenu(Player staff, Draft d) {
        boolean lifting = d.type.startsWith("un");
        Menu m = new Menu(3, "<dark_gray>" + title(d.type) + " " + safe(d.t.name()) + ": " + (lifting ? "when?" : "how long?"));
        String[] labels;
        long[] times;
        long h = 3_600_000L, day = 24 * h;
        switch (d.type) {
            case "warn" -> { labels = new String[]{"Never ends", "1 day", "7 days", "30 days"}; times = new long[]{0, day, 7 * day, 30 * day}; }
            case "jail" -> { labels = new String[]{"Until they mine it", "1 hour", "1 day", "3 days", "7 days"}; times = new long[]{0, h, day, 3 * day, 7 * day}; }
            case "unban", "unmute", "unjail", "unwarn" -> { labels = new String[]{"Now", "In 1 hour", "In 1 day", "In 3 days", "In 7 days"}; times = new long[]{0, h, day, 3 * day, 7 * day}; }
            default -> {
                labels = new String[]{"1 hour", "6 hours", "1 day", "3 days", "7 days", "14 days", "30 days", "Forever"};
                times = new long[]{h, 6 * h, day, 3 * day, 7 * day, 14 * day, 30 * day, 0};
            }
        }
        for (int i = 0; i < labels.length; i++) {
            long t = times[i];
            boolean forever = t == 0;
            Material icon = forever ? (lifting ? Material.LIME_DYE : Material.NETHER_STAR) : Material.CLOCK;
            m.put(10 + i, item(icon, (forever && !lifting ? "<red>" : "<white>") + labels[i]), p -> { d.ms = t; reasonMenu(p, d); });
        }
        m.put(22, item(Material.OAK_SIGN, "<white>Type a time", "Like 30m, 2h, 5d, 2w or 1d12h"), p -> ask(p, "Type a time, like 30m, 2h, 5d, 2w or 1d12h.", text -> {
            long t = parseTime(text.trim());
            if (t <= 0) { Msg.error(p, "That isn't a time. Try 30m, 2h, 5d or 2w."); return; }
            d.ms = t;
            reasonMenu(p, d);
        }));
        open(staff, m);
    }

    private void reasonMenu(Player staff, Draft d) {
        Menu m = new Menu(3, "<dark_gray>" + title(d.type) + " " + safe(d.t.name()) + ": why?");
        List<String> reasons = plugin.getConfig().getStringList("punish.reasons." + d.type);
        for (int i = 0; i < reasons.size() && i < 9; i++) {
            String r = reasons.get(i);
            m.put(i, item(Material.PAPER, "<white>" + safe(r)), p -> { d.reason = r; next(p, d); });
        }
        m.put(21, item(Material.OAK_SIGN, "<white>Type a reason"), p -> ask(p, "Type the reason in chat.", text -> { d.reason = text.trim(); next(p, d); }));
        m.put(23, item(Material.GRAY_DYE, "<gray>No reason"), p -> { d.reason = ""; next(p, d); });
        open(staff, m);
    }

    private void next(Player staff, Draft d) {
        if (d.type.equals("ban")) { confirm(staff, d); return; }
        staff.closeInventory();
        apply(staff, d);
    }

    /** "Are you sure?" before a ban. */
    void confirm(Player staff, Draft d) {
        Menu m = new Menu(3, "<dark_red>Are you sure you want to ban " + safe(d.t.name()) + "?");
        String length = d.ms <= 0 ? "Forever" : timeText(d.ms);
        String reason = safe(notices().reasonText(d.reason));
        m.put(4, head(d.t.id(), d.t.name(), "Ban for: <white>" + length, "Reason: <white>" + reason), null);
        m.put(11, item(Material.LIME_CONCRETE, "<green><b>Yes, ban " + safe(d.t.name()), "For " + length.toLowerCase(Locale.ROOT), "Reason: " + reason), p -> {
            p.closeInventory();
            apply(p, d);
        });
        m.put(15, item(Material.RED_CONCRETE, "<red><b>No, don't ban them"), p -> {
            p.closeInventory();
            Msg.send(p, "<gray>Not banned.");
        });
        open(staff, m);
    }

    /** Closes the menu and waits for their next chat message. "cancel" stops it. */
    private void ask(Player p, String question, Consumer<String> answer) {
        p.closeInventory();
        prompts.put(p.getUniqueId(), text -> {
            if (text.trim().equalsIgnoreCase("cancel")) { Msg.send(p, "<gray>Cancelled."); return; }
            answer.accept(text);
        });
        Msg.send(p, "<yellow>" + question + " <gray>(or type <white>cancel</white>)");
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> prompts.remove(id), 20L * 90);
    }

    /** For tests and other plugins: answers a waiting chat question as if typed. */
    boolean answer(Player p, String text) {
        Consumer<String> c = prompts.remove(p.getUniqueId());
        if (c == null) return false;
        c.accept(text);
        return true;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getView().getTopInventory().getHolder() instanceof Menu m)) return;
        e.setCancelled(true);
        if (e.getClickedInventory() == null || e.getClickedInventory() != e.getView().getTopInventory()) return;
        Consumer<Player> click = m.clicks.get(e.getSlot());
        if (click != null && e.getWhoClicked() instanceof Player p) Bukkit.getScheduler().runTask(plugin, () -> click.accept(p));
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getHolder() instanceof Menu) e.setCancelled(true);
    }

    // ---- keeping them out, keeping them quiet -------------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        Store.Punishment b = store().bans.get(e.getUniqueId());
        if (b == null || !b.active()) return;
        Component msg = notices().sync(() -> notices().ban(b.id, e.getName(), b.reason, b.until, true));
        e.disallow(AsyncPlayerPreLoginEvent.Result.KICK_BANNED, msg);
    }

    /** A nick that's banned: kick them as soon as we know it's them. */
    void check(Player p) {
        refreshIdentity(p);
        UUID id = JusticeApi.identity(p);
        if (id.equals(p.getUniqueId())) return;
        Store.Punishment b = store().bans.get(id);
        if (b != null && b.active()) p.kick(notices().ban(id, p.getName(), b.reason, b.until, true));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        refreshIdentity(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline()) return;
            check(p);
            if (!p.isOnline()) return;
            for (UUID id : new java.util.LinkedHashSet<>(List.of(p.getUniqueId(), JusticeApi.identity(p)))) {
                List<String> notes = store().notes.remove(id);
                if (notes == null) continue;
                for (String note : notes) {
                    String[] parts = note.split("\n", 3);
                    String kind = parts[0];
                    String by = parts.length > 1 ? parts[1] : "staff";
                    String reason = parts.length > 2 ? parts[2] : "";
                    p.sendMessage(notices().lifted(kind, p.getName(), by, reason));
                }
                store().save();
            }
        }, 30L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        UUID id = e.getPlayer().getUniqueId();
        prompts.remove(id);
        identities.remove(id);
        lastMuteNotice.remove(id);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        Consumer<String> prompt = prompts.remove(p.getUniqueId());
        if (prompt != null) {
            e.setCancelled(true);
            String text = PlainTextComponentSerializer.plainText().serialize(e.message());
            Bukkit.getScheduler().runTask(plugin, () -> prompt.accept(text));
            return;
        }
        Store.Punishment m = muteOf(p);
        if (m == null) return;
        e.setCancelled(true);
        Bukkit.getScheduler().runTask(plugin, () -> tellMuted(p, m));
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        String msg = e.getMessage();
        if (msg.length() < 2) return;
        String label = msg.substring(1).split(" ", 2)[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        if (!plugin.getConfig().getStringList("punish.muted-blocked-commands").contains(label)) return;
        Store.Punishment m = muteOf(p);
        if (m == null) return;
        e.setCancelled(true);
        tellMuted(p, m);
    }

    /** Every second: who's who for chat, and every 10 seconds, ends what's over. */
    void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) refreshIdentity(p);
        if (++ticks % 10 != 0) return;
        long now = System.currentTimeMillis();
        boolean changed = false;
        for (Store.LaterUnban u : new ArrayList<>(store().laterUnbans.values())) {
            if (u.at > now) continue;
            store().laterUnbans.remove(u.key());
            boolean done = liftNow(u.type, u.id, u.name, u.by, u.reason, u.ref);
            if (done) plugin.toStaff(perm(u.type), "<white><n></white> was " + done(u.type, u.ref)
                    + " as <white><by></white> set up earlier.", Msg.p("n", u.name), Msg.p("by", u.by));
            changed = true;
        }
        changed |= store().bans.values().removeIf(b -> !b.active());
        changed |= store().mutes.values().removeIf(m -> !m.active());
        if (changed) store().save();
    }

    // ---- Jace Skins: /nick off lifts what was given during the nick ------------------------------

    /** Listens for Jace Skins' NickRemovedEvent, if Jace Skins is on the server. */
    @SuppressWarnings("unchecked")
    void hookSkins() {
        org.bukkit.plugin.Plugin skins = Bukkit.getPluginManager().getPlugin("JaceSkins");
        if (skins == null || !skins.isEnabled()) return;
        try {
            Class<? extends org.bukkit.event.Event> cls = (Class<? extends org.bukkit.event.Event>)
                    Class.forName("com.jace.skins.NickRemovedEvent", true, skins.getClass().getClassLoader());
            java.lang.reflect.Method id = cls.getMethod("getPlayerId"), since = cls.getMethod("getSince"),
                    account = cls.getMethod("isSecondAccount"), nick = cls.getMethod("getNick");
            Bukkit.getPluginManager().registerEvent(cls, this, EventPriority.MONITOR, (l, e) -> {
                if (!cls.isInstance(e)) return;
                try {
                    if (!(boolean) account.invoke(e)) return;
                    nickOff((UUID) id.invoke(e), (long) since.invoke(e), String.valueOf(nick.invoke(e)));
                } catch (ReflectiveOperationException ex) {
                    plugin.getLogger().warning("Couldn't read a nick coming off: " + ex);
                }
            }, plugin);
            plugin.getLogger().info("Jace Skins found: /nick off lifts bans, mutes and jails given during a Mod+ nick.");
        } catch (ReflectiveOperationException | RuntimeException e) {
            plugin.getLogger().warning("Jace Skins is here but its nick event couldn't be found: " + e);
        }
    }

    /** A Mod+ nick came off: lift the ban, mute and jail they got while nicked. */
    void nickOff(UUID id, long since, String nick) {
        long from = since - 2000;
        List<String> lifted = new ArrayList<>();
        Store.Punishment b = store().bans.get(id);
        if (b != null && b.since >= from) {
            unban(id, b.name, "nick off", "", false);
            lifted.add("ban");
        }
        Store.Punishment m = store().mutes.get(id);
        if (m != null && m.since >= from) {
            unmute(id, "nick off", "", false);
            lifted.add("mute");
        }
        Store.Jail j = store().jails.get(id);
        if (j != null && j.since >= from) {
            plugin.jail().release(id, "your nick came off");
            lifted.add("jail");
        }
        if (lifted.isEmpty()) return;
        String name = b != null ? b.name : m != null ? m.name : j.name;
        plugin.toStaff("jacejustice.staff", "<white><n></white>'s nick <white><k></white> came off, so the " + String.join(" and ", lifted)
                + " from while they were nicked " + (lifted.size() == 1 ? "was" : "were") + " lifted.", Msg.p("n", name == null ? "?" : name), Msg.p("k", nick));
    }

    /** Ban of another plugin or the vanilla list, laid out the same way. Main thread. */
    Component listedBan(UUID id, String name) {
        try {
            ProfileBanList list = Bukkit.getBanList(BanListType.PROFILE);
            org.bukkit.BanEntry<?> entry = list.getBanEntry(Bukkit.createProfile(id, name));
            if (entry == null) return null;
            Date exp = entry.getExpiration();
            return notices().ban(id, name, entry.getReason(), exp == null ? 0 : exp.getTime(), true);
        } catch (RuntimeException e) {
            return null;
        }
    }

    boolean hasOwnBan(UUID id) {
        Store.Punishment b = store().bans.get(id);
        return b != null && b.active();
    }
}
