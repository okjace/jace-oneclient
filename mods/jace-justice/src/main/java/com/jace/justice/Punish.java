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
        if (note) store().notes.put(id, "unban\n" + by + "\n" + (reason == null ? "" : reason));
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
            store().notes.put(id, "unmute\n" + by + "\n" + (reason == null ? "" : reason));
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

    /** /unban and /unmute: [player] [time] [reason]. */
    private void liftCmd(CommandSender s, String[] a, String type) {
        boolean ban = type.equals("unban");
        if (a.length == 0) {
            if (s instanceof Player p) liftList(p, type, 0);
            else Msg.error(s, "Usage: /" + type + " <player> [time] [reason]");
            return;
        }
        JaceJustice.Target t = liftTarget(s, a[0], ban ? store().bans : store().mutes);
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
        int coal;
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
            case "jail" -> plugin.doJail(s, d.t, d.coal > 0 ? d.coal : plugin.getConfig().getInt("jail.default-coal", 32), ms, reason);
            case "warn" -> plugin.doWarn(s, d.t, ms, reason);
            case "unban", "unmute" -> lift(s, d, reason, ms);
            default -> { }
        }
    }

    private void lift(CommandSender s, Draft d, String reason, long later) {
        boolean ban = d.type.equals("unban");
        String what = ban ? "unbanned" : "unmuted";
        if (later > 0) {
            if (ban ? !banned(d.t.id()) : muteOf(d.t.id(), d.t.id()) == null && !store().mutes.containsKey(d.t.id())) {
                Msg.error(s, "<n> isn't " + (ban ? "banned." : "muted."), Msg.p("n", d.t.name()));
                return;
            }
            Store.LaterUnban u = new Store.LaterUnban();
            u.type = ban ? "ban" : "mute"; u.id = d.t.id(); u.name = d.t.name(); u.reason = reason; u.by = JaceJustice.by(s);
            u.at = System.currentTimeMillis() + later;
            store().laterUnbans.put(u.key(), u);
            store().save();
            plugin.toStaff(ban ? "jacejustice.ban" : "jacejustice.mute", "<white><n></white> will be " + what + " in <white>" + timeText(later)
                    + "</white> <gray>(by <by>)</gray>" + (reason.isEmpty() ? "" : ": <gray><r>"), Msg.p("n", d.t.name()), Msg.p("by", u.by), Msg.p("r", reason));
            return;
        }
        boolean done = ban ? unban(d.t.id(), d.t.name(), JaceJustice.by(s), reason, true) : unmute(d.t.id(), JaceJustice.by(s), reason, true);
        if (!done) {
            Msg.error(s, "<n> isn't " + (ban ? "banned." : "muted."), Msg.p("n", d.t.name()));
            return;
        }
        plugin.toStaff(ban ? "jacejustice.ban" : "jacejustice.mute", "<white><n></white> was " + what + " by <white><by></white>"
                + (reason.isEmpty() ? "." : ": <gray><r>"), Msg.p("n", d.t.name()), Msg.p("by", JaceJustice.by(s)), Msg.p("r", reason));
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
            default -> "Punish";
        };
    }

    private boolean can(Player p, String type) {
        return switch (type) {
            case "ban", "unban" -> p.hasPermission("jacejustice.ban");
            case "mute", "unmute" -> p.hasPermission("jacejustice.mute");
            case "jail" -> p.hasPermission("jacejustice.jail");
            case "warn" -> p.hasPermission("jacejustice.warn");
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
        if (j != null) l.add("<red>Jailed</red>: " + j.mined + "/" + j.needed + " coal");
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
        if (store().jails.containsKey(t.id()) && can(staff, "jail")) m.put(24, item(Material.LIME_DYE, "<green>Let out of jail"), p -> {
            p.closeInventory();
            plugin.jail().release(t.id(), "let out by " + p.getName());
            plugin.toStaff("jacejustice.jail", "<white><n></white> was let out of jail by <white><by></white>.", Msg.p("n", t.name()), Msg.p("by", p.getName()));
        });
        if (can(staff, "warn")) m.put(31, item(Material.BOOK, "<white>See warns", "Shows them in chat"), p -> {
            p.closeInventory();
            p.performCommand("warns " + t.name());
        });
        open(staff, m);
    }

    /** Banned or muted players, for /unban and /unmute with no name. */
    private void liftList(Player staff, String type, int page) {
        boolean ban = type.equals("unban");
        List<Store.Punishment> list = new ArrayList<>();
        for (Store.Punishment p : (ban ? store().bans : store().mutes).values()) if (p.active()) list.add(p);
        list.sort(Comparator.comparing(p -> p.name == null ? "" : p.name.toLowerCase(Locale.ROOT)));
        if (list.isEmpty()) { Msg.send(staff, "<green>Nobody is " + (ban ? "banned" : "muted") + " with Jace Justice. <gray>/" + type + " <player> works for others."); return; }
        int pages = Math.max(1, (list.size() + 44) / 45);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>" + title(type) + ": pick a player");
        for (int i = 0; i < 45 && pg * 45 + i < list.size(); i++) {
            Store.Punishment b = list.get(pg * 45 + i);
            JaceJustice.Target t = new JaceJustice.Target(b.id, b.name, null, JaceCore.get().data().find(b.id));
            m.put(i, head(b.id, b.name, "By " + safe(b.by), "Reason: " + safe(notices().reasonText(b.reason)),
                    b.until == 0 ? "Forever" : "Ends " + safe(notices().expires(b.until))), p -> {
                if (allowed(p, t)) timeMenu(p, new Draft(t, type));
                else p.closeInventory();
            });
        }
        if (pg > 0) m.put(45, item(Material.ARROW, "<white>Back a page"), p -> liftList(p, type, pg - 1));
        if (pg < pages - 1) m.put(53, item(Material.ARROW, "<white>Next page"), p -> liftList(p, type, pg + 1));
        open(staff, m);
    }

    private void coalMenu(Player staff, Draft d) {
        Menu m = new Menu(3, "<dark_gray>Jail " + safe(d.t.name()) + ": how much coal?");
        int[] amounts = {8, 16, 32, 64, 128, 256};
        int max = plugin.getConfig().getInt("jail.max-coal", 1000);
        for (int i = 0; i < amounts.length; i++) {
            int n = amounts[i];
            if (n > max) continue;
            m.put(10 + i, item(new ItemStack(Material.COAL, Math.min(64, n)), "<white>" + n + " coal"), p -> { d.coal = n; timeMenu(p, d); });
        }
        m.put(16, item(Material.OAK_SIGN, "<white>Type an amount", "1 to " + max), p -> ask(p, "Type how much coal (1 to " + max + ").", text -> {
            try {
                int n = Integer.parseInt(text.trim());
                if (n < 1 || n > max) throw new NumberFormatException();
                d.coal = n;
                timeMenu(p, d);
            } catch (NumberFormatException bad) {
                Msg.error(p, "That isn't a number from 1 to " + max + ".");
            }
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
            case "unban", "unmute" -> { labels = new String[]{"Now", "In 1 hour", "In 1 day", "In 3 days", "In 7 days"}; times = new long[]{0, h, day, 3 * day, 7 * day}; }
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
                String note = store().notes.remove(id);
                if (note == null) continue;
                String[] parts = note.split("\n", 3);
                String kind = parts[0];
                String by = parts.length > 1 ? parts[1] : "staff";
                String reason = parts.length > 2 ? parts[2] : "";
                p.sendMessage(notices().lifted(kind, p.getName(), by, reason));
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
            boolean ban = u.type.equals("ban");
            boolean done = ban ? unban(u.id, u.name, u.by, u.reason, true) : unmute(u.id, u.by, u.reason, true);
            if (done) plugin.toStaff(ban ? "jacejustice.ban" : "jacejustice.mute", "<white><n></white> was " + (ban ? "unbanned" : "unmuted")
                    + " as <white><by></white> set up earlier.", Msg.p("n", u.name), Msg.p("by", u.by));
            changed = true;
        }
        changed |= store().bans.values().removeIf(b -> !b.active());
        changed |= store().mutes.values().removeIf(m -> !m.active());
        if (changed) store().save();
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
