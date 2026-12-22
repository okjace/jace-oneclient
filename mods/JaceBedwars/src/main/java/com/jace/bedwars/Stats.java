package com.jace.bedwars;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Bedwars stats per player (stats.yml): wins, games, kills, final kills, beds broken, deaths. */
final class Stats {
    static final List<String> KINDS = List.of("wins", "games", "kills", "finals", "beds", "deaths");
    record Entry(UUID id, String name, int value) { }

    private final File file;
    private final YamlConfiguration y;
    private boolean dirty;

    Stats(File file) {
        this.file = file;
        this.y = YamlConfiguration.loadConfiguration(file);
    }

    void add(Player p, String kind) {
        String base = p.getUniqueId() + ".";
        y.set(base + "name", p.getName());
        y.set(base + kind, y.getInt(base + kind) + 1);
        dirty = true;
    }

    int get(UUID id, String kind) {
        return y.getInt(id + "." + kind);
    }

    UUID find(String name) {
        for (String k : y.getKeys(false)) {
            if (name.equalsIgnoreCase(y.getString(k + ".name"))) {
                try { return UUID.fromString(k); } catch (IllegalArgumentException ignore) { }
            }
        }
        return null;
    }

    String name(UUID id) {
        return y.getString(id + ".name", "?");
    }

    List<Entry> top(String kind, int n) {
        List<Entry> out = new ArrayList<>();
        for (String k : y.getKeys(false)) {
            int v = y.getInt(k + "." + kind);
            if (v <= 0) continue;
            try { out.add(new Entry(UUID.fromString(k), y.getString(k + ".name", "?"), v)); } catch (IllegalArgumentException ignore) { }
        }
        out.sort(Comparator.comparingInt(Entry::value).reversed());
        return out.size() > n ? out.subList(0, n) : out;
    }

    void reset() {
        for (String k : y.getKeys(false)) y.set(k, null);
        dirty = true;
        save();
    }

    /** Saved after each round and when the server stops. */
    void save() {
        if (!dirty) return;
        try {
            y.save(file);
            dirty = false;
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't save stats.yml: " + e.getMessage());
        }
    }
}
