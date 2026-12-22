package com.jace.justice;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Logger;

/** Everything Jace Justice remembers, in plugins/JaceJustice/data.yml. Main thread only. */
final class Store {

    static final class Jail {
        UUID id; String name; String reason; String by; long since;
        /** Coal to mine. Any size: staff can ask for as much as they like. */
        java.math.BigInteger needed = java.math.BigInteger.ONE;
        long mined;
        java.math.BigInteger left() { return needed.subtract(java.math.BigInteger.valueOf(mined)).max(java.math.BigInteger.ZERO); }
        boolean done() { return left().signum() == 0; }
        /** When they're let out even without the coal (0 = only by mining). */
        long until;
        /** What jail took away, given back when they're let out. holder: the account it came from. */
        boolean stripped; UUID holder; String oldRank = ""; List<String> oldExtra = new ArrayList<>(), oldPerms = new ArrayList<>();
        boolean oldOp, oldOpFromRank;
    }

    /** A ban or mute given with Jace Justice. Bans of real accounts are also in the server's ban list. */
    static final class Punishment {
        UUID id; String name; String reason; String by; long since;
        /** When it ends (0 = never). */
        long until;
        boolean active() { return until == 0 || until > System.currentTimeMillis(); }
    }

    /** An unban that happens later. */
    static final class LaterUnban {
        /** "ban", "mute", "jail" or "warn". */
        String type;
        UUID id; String name; String reason; String by; long at;
        /** For a warn: its number (0 = all their warns). */
        int ref;
        String key() { return key(type, id, ref); }
        static String key(String type, UUID id, int ref) { return type + ":" + id + (type.equals("warn") ? ":" + ref : ""); }
    }

    static final class Warn {
        int number; UUID id; String name; String reason; String by; long at;
        /** When it stops counting (0 = never). */
        long until;
    }

    static final class Appeal {
        int number; UUID id; String name; String type; int ref; String message; long at;
        String status = "open"; String reviewer; String note; long decided; boolean told;
        String what() {
            return switch (type) {
                case "warn" -> "warn #" + ref;
                default -> type;
            };
        }
    }

    /** A banned player's appeal code, shown on their kick screen. */
    static final class BanCode {
        String code; UUID id; String name; String reason;
    }

    final Map<UUID, Jail> jails = new LinkedHashMap<>();
    final List<Warn> warns = new ArrayList<>();
    final List<Appeal> appeals = new ArrayList<>();
    final Map<String, BanCode> codes = new LinkedHashMap<>();
    final Map<UUID, Punishment> bans = new java.util.concurrent.ConcurrentHashMap<>();
    final Map<UUID, Punishment> mutes = new LinkedHashMap<>();
    final Map<String, LaterUnban> laterUnbans = new LinkedHashMap<>();
    /** Shown in chat the next time they join (like an unban reason): "kind\nby\nreason" each. */
    final Map<UUID, List<String>> notes = new LinkedHashMap<>();
    /** Let out of jail while offline: sent back to the lobby when they join. */
    final java.util.Set<UUID> freed = new java.util.LinkedHashSet<>();

    void addNote(UUID id, String kind, String by, String reason) {
        notes.computeIfAbsent(id, k -> new ArrayList<>()).add(kind + "\n" + by + "\n" + (reason == null ? "" : reason));
    }
    int nextWarn = 1, nextAppeal = 1;

    private final File file;
    private final Logger log;

    Store(File folder, Logger log) {
        this.file = new File(folder, "data.yml");
        this.log = log;
    }

    void load() {
        if (!file.exists()) return;
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        nextWarn = y.getInt("next-warn", 1);
        nextAppeal = y.getInt("next-appeal", 1);
        ConfigurationSection s = y.getConfigurationSection("jails");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            Jail r = new Jail();
            r.id = UUID.fromString(k); r.name = j.getString("name"); r.needed = Coal.parse(j.getString("needed", "1"), java.math.BigInteger.ONE); r.mined = j.getLong("mined");
            r.reason = j.getString("reason", ""); r.by = j.getString("by", ""); r.since = j.getLong("since"); r.until = j.getLong("until");
            r.stripped = j.getBoolean("stripped");
            String h = j.getString("holder");
            r.holder = h == null ? null : UUID.fromString(h);
            r.oldRank = j.getString("old-rank", ""); r.oldExtra = new ArrayList<>(j.getStringList("old-extra-ranks"));
            r.oldPerms = new ArrayList<>(j.getStringList("old-permissions")); r.oldOp = j.getBoolean("old-op"); r.oldOpFromRank = j.getBoolean("old-op-from-rank");
            jails.put(r.id, r);
        }
        s = y.getConfigurationSection("warns");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            Warn w = new Warn();
            w.number = Integer.parseInt(k); w.id = UUID.fromString(j.getString("id")); w.name = j.getString("name");
            w.reason = j.getString("reason", ""); w.by = j.getString("by", ""); w.at = j.getLong("at"); w.until = j.getLong("until");
            warns.add(w);
        }
        s = y.getConfigurationSection("appeals");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            Appeal a = new Appeal();
            a.number = Integer.parseInt(k); a.id = UUID.fromString(j.getString("id")); a.name = j.getString("name");
            a.type = j.getString("type"); a.ref = j.getInt("ref"); a.message = j.getString("message", ""); a.at = j.getLong("at");
            a.status = j.getString("status", "open"); a.reviewer = j.getString("reviewer"); a.note = j.getString("note");
            a.decided = j.getLong("decided"); a.told = j.getBoolean("told");
            appeals.add(a);
        }
        s = y.getConfigurationSection("ban-codes");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            BanCode c = new BanCode();
            c.code = k; c.id = UUID.fromString(j.getString("id")); c.name = j.getString("name"); c.reason = j.getString("reason", "");
            codes.put(k, c);
        }
        loadPunishments(y.getConfigurationSection("bans"), bans);
        loadPunishments(y.getConfigurationSection("mutes"), mutes);
        s = y.getConfigurationSection("later-unbans");
        if (s != null) for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            LaterUnban u = new LaterUnban();
            u.type = j.getString("type", "ban"); u.id = UUID.fromString(j.getString("id")); u.name = j.getString("name"); u.reason = j.getString("reason", ""); u.by = j.getString("by", ""); u.at = j.getLong("at");
            u.ref = j.getInt("ref");
            laterUnbans.put(u.key(), u);
        }
        s = y.getConfigurationSection("notes");
        if (s != null) for (String k : s.getKeys(false)) {
            List<String> l = s.isList(k) ? new ArrayList<>(s.getStringList(k)) : new ArrayList<>(List.of(s.getString(k, "")));
            if (!l.isEmpty()) notes.put(UUID.fromString(k), l);
        }
        for (String f : y.getStringList("freed")) freed.add(UUID.fromString(f));
    }

    private static void loadPunishments(ConfigurationSection s, Map<UUID, Punishment> into) {
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            ConfigurationSection j = s.getConfigurationSection(k);
            Punishment b = new Punishment();
            b.id = UUID.fromString(k); b.name = j.getString("name"); b.reason = j.getString("reason", ""); b.by = j.getString("by", "");
            b.since = j.getLong("since"); b.until = j.getLong("until");
            into.put(b.id, b);
        }
    }

    private static void savePunishments(YamlConfiguration y, String key, Map<UUID, Punishment> from) {
        for (Punishment b : from.values()) {
            String p = key + "." + b.id + ".";
            y.set(p + "name", b.name); y.set(p + "reason", b.reason); y.set(p + "by", b.by); y.set(p + "since", b.since); y.set(p + "until", b.until);
        }
    }

    void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("next-warn", nextWarn);
        y.set("next-appeal", nextAppeal);
        for (Jail r : jails.values()) {
            String p = "jails." + r.id + ".";
            y.set(p + "name", r.name); y.set(p + "needed", r.needed.toString()); y.set(p + "mined", r.mined);
            y.set(p + "reason", r.reason); y.set(p + "by", r.by); y.set(p + "since", r.since); y.set(p + "until", r.until);
            if (r.stripped) {
                y.set(p + "stripped", true); y.set(p + "holder", r.holder == null ? null : r.holder.toString());
                y.set(p + "old-rank", r.oldRank); y.set(p + "old-extra-ranks", r.oldExtra); y.set(p + "old-permissions", r.oldPerms);
                y.set(p + "old-op", r.oldOp); y.set(p + "old-op-from-rank", r.oldOpFromRank);
            }
        }
        for (Warn w : warns) {
            String p = "warns." + w.number + ".";
            y.set(p + "id", w.id.toString()); y.set(p + "name", w.name); y.set(p + "reason", w.reason);
            y.set(p + "by", w.by); y.set(p + "at", w.at); y.set(p + "until", w.until);
        }
        for (Appeal a : appeals) {
            String p = "appeals." + a.number + ".";
            y.set(p + "id", a.id.toString()); y.set(p + "name", a.name); y.set(p + "type", a.type); y.set(p + "ref", a.ref);
            y.set(p + "message", a.message); y.set(p + "at", a.at); y.set(p + "status", a.status);
            y.set(p + "reviewer", a.reviewer); y.set(p + "note", a.note); y.set(p + "decided", a.decided); y.set(p + "told", a.told);
        }
        for (BanCode c : codes.values()) {
            String p = "ban-codes." + c.code + ".";
            y.set(p + "id", c.id.toString()); y.set(p + "name", c.name); y.set(p + "reason", c.reason);
        }
        savePunishments(y, "bans", bans);
        savePunishments(y, "mutes", mutes);
        for (LaterUnban u : laterUnbans.values()) {
            String p = "later-unbans." + u.key().replace(":", "_") + ".";
            y.set(p + "type", u.type); y.set(p + "id", u.id.toString()); y.set(p + "name", u.name); y.set(p + "reason", u.reason); y.set(p + "by", u.by); y.set(p + "at", u.at);
            if (u.ref != 0) y.set(p + "ref", u.ref);
        }
        for (Map.Entry<UUID, List<String>> n : notes.entrySet()) if (!n.getValue().isEmpty()) y.set("notes." + n.getKey(), n.getValue());
        if (!freed.isEmpty()) y.set("freed", freed.stream().map(UUID::toString).toList());
        try {
            File tmp = new File(file.getParentFile(), "data.yml.tmp");
            y.save(tmp);
            if (!tmp.renameTo(file)) {
                file.delete();
                if (!tmp.renameTo(file)) throw new IOException("couldn't replace data.yml");
            }
        } catch (IOException e) {
            log.severe("Couldn't save data.yml: " + e.getMessage());
        }
    }

    List<Warn> warnsOf(UUID id) {
        List<Warn> out = new ArrayList<>();
        long now = System.currentTimeMillis();
        for (Warn w : warns) if (w.id.equals(id) && (w.until == 0 || w.until > now)) out.add(w);
        return out;
    }

    Warn warn(int number) {
        for (Warn w : warns) if (w.number == number) return w;
        return null;
    }

    Appeal appeal(int number) {
        for (Appeal a : appeals) if (a.number == number) return a;
        return null;
    }

    Appeal latest(UUID id, String type, int ref) {
        Appeal found = null;
        for (Appeal a : appeals) if (a.id.equals(id) && a.type.equals(type) && a.ref == ref) found = a;
        return found;
    }

    List<Appeal> open() {
        List<Appeal> out = new ArrayList<>();
        for (Appeal a : appeals) if (a.status.equals("open")) out.add(a);
        return out;
    }
}
