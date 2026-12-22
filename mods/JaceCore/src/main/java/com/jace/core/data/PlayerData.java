package com.jace.core.data;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/** Everything Jace Core remembers about one player. */
public final class PlayerData {
    public final UUID id;
    public String name = "";
    /** The rank shown in chat. */
    public String rank = "";
    /** Other ranks the player also has (shown when hovering over their rank in chat). */
    public final List<String> extraRanks = new ArrayList<>();
    /** Extra permissions just for this player, on top of their ranks. */
    public final List<String> permissions = new ArrayList<>();
    /** Permissions taken away from just this player. These beat everything, even "*". */
    public final List<String> removed = new ArrayList<>();
    public double balance;
    public String nick;
    public final Map<String, Location> homes = new LinkedHashMap<>();
    public Location back;
    /** Homes / back spot in worlds that aren't loaded right now: kept as they are so they're never lost. */
    private final Map<String, Map<String, Object>> pendingHomes = new LinkedHashMap<>();
    private Map<String, Object> pendingBack;
    /** 0 = not muted, -1 = muted forever, otherwise when the mute ends (epoch ms). */
    public long muteUntil;
    public String muteReason = "";
    public final Set<UUID> ignored = new HashSet<>();
    public boolean socialSpy;
    public boolean god;
    public boolean opFromRank;
    public final Map<String, Long> kitUsed = new HashMap<>();
    /** Choices from the /settings menu (setting id -> chosen value). Missing = the setting's default. */
    public final Map<String, String> settings = new HashMap<>();
    public long firstJoin;
    public long lastSeen;
    boolean dirty;

    public PlayerData(UUID id) {
        this.id = id;
    }

    public void changed() {
        dirty = true;
    }

    public boolean isMuted() {
        if (muteUntil == 0) return false;
        if (muteUntil > 0 && muteUntil < System.currentTimeMillis()) {
            muteUntil = 0;
            muteReason = "";
            changed();
            return false;
        }
        return true;
    }

    /** Turns saved spots into real locations once their world is loaded (game and lobby worlds load after Jace Core). */
    public void resolve() {
        pendingHomes.entrySet().removeIf(e -> {
            if (homes.containsKey(e.getKey())) return true;
            Location l = read(e.getValue());
            if (l == null) return false;
            homes.put(e.getKey(), l);
            return true;
        });
        if (pendingBack != null) {
            if (back != null) pendingBack = null;
            else {
                Location l = read(pendingBack);
                if (l != null) { back = l; pendingBack = null; }
            }
        }
    }

    private static Map<String, Object> write(Location l) {
        if (l == null || !l.isWorldLoaded()) return null;   // its world is gone (a finished game round): nothing to keep
        Map<String, Object> m = new LinkedHashMap<>();
        m.put("world", l.getWorld().getName());
        m.put("x", l.getX());
        m.put("y", l.getY());
        m.put("z", l.getZ());
        m.put("yaw", (double) l.getYaw());
        m.put("pitch", (double) l.getPitch());
        return m;
    }

    private static Location read(Map<String, Object> m) {
        org.bukkit.World w = org.bukkit.Bukkit.getWorld(String.valueOf(m.get("world")));
        if (w == null) return null;
        return new Location(w, num(m.get("x")), num(m.get("y")), num(m.get("z")), (float) num(m.get("yaw")), (float) num(m.get("pitch")));
    }

    private static double num(Object o) {
        return o instanceof Number n ? n.doubleValue() : 0;
    }

    void load(YamlConfiguration y) {
        name = y.getString("name", "");
        rank = y.getString("rank", "");
        for (String r : y.getStringList("extra-ranks")) if (!extraRanks.contains(r)) extraRanks.add(r);
        for (String node : y.getStringList("permissions")) {
            // Old files wrote removed permissions as "-node".
            if (node.startsWith("-")) removed.add(node.substring(1));
            else permissions.add(node);
        }
        for (String node : y.getStringList("removed-permissions")) if (!removed.contains(node)) removed.add(node);
        balance = y.getDouble("balance", 0);
        nick = y.getString("nick");
        ConfigurationSection h = y.getConfigurationSection("homes");
        if (h != null) {
            for (String key : h.getKeys(false)) {
                ConfigurationSection spot = h.getConfigurationSection(key);
                if (spot != null && spot.isString("world") && !spot.contains("==")) pendingHomes.put(key, spot.getValues(false));
                else {
                    Location loc = h.getLocation(key);   // older files
                    if (loc != null) homes.put(key, loc);
                }
            }
        }
        ConfigurationSection b = y.getConfigurationSection("back");
        if (b != null && b.isString("world") && !b.contains("==")) pendingBack = b.getValues(false);
        else back = y.getLocation("back");
        resolve();
        muteUntil = y.getLong("mute.until", 0);
        muteReason = y.getString("mute.reason", "");
        for (String s : y.getStringList("ignored")) {
            try { ignored.add(UUID.fromString(s)); } catch (IllegalArgumentException ignore) { }
        }
        socialSpy = y.getBoolean("socialspy", false);
        god = y.getBoolean("god", false);
        opFromRank = y.getBoolean("op-from-rank", false);
        ConfigurationSection k = y.getConfigurationSection("kits");
        if (k != null) for (String key : k.getKeys(false)) kitUsed.put(key, k.getLong(key));
        ConfigurationSection st = y.getConfigurationSection("settings");
        if (st != null) for (String key : st.getKeys(false)) settings.put(key, st.getString(key, ""));
        firstJoin = y.getLong("first-join", 0);
        lastSeen = y.getLong("last-seen", 0);
    }

    YamlConfiguration save() {
        YamlConfiguration y = new YamlConfiguration();
        y.set("name", name);
        y.set("rank", rank);
        if (!extraRanks.isEmpty()) y.set("extra-ranks", extraRanks);
        if (!permissions.isEmpty()) y.set("permissions", permissions);
        if (!removed.isEmpty()) y.set("removed-permissions", removed);
        y.set("balance", balance);
        y.set("nick", nick);
        resolve();
        pendingHomes.forEach((k, v) -> { if (!homes.containsKey(k)) y.set("homes." + k, v); });
        homes.forEach((k, v) -> { Map<String, Object> m = write(v); if (m != null) y.set("homes." + k, m); });
        Map<String, Object> bm = back != null ? write(back) : pendingBack;
        if (bm != null) y.set("back", bm);
        y.set("mute.until", muteUntil);
        y.set("mute.reason", muteReason);
        y.set("ignored", ignored.stream().map(UUID::toString).toList());
        y.set("socialspy", socialSpy);
        y.set("god", god);
        y.set("op-from-rank", opFromRank);
        kitUsed.forEach((k, v) -> y.set("kits." + k, v));
        settings.forEach((k, v) -> y.set("settings." + k, v));
        y.set("first-join", firstJoin);
        y.set("last-seen", lastSeen);
        return y;
    }
}
