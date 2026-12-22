package com.jace.games;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/** Wins, games, kills... per game, in stats.yml. */
public final class Stats {
    public record Entry(UUID id, String name, int value) { }

    private final File file;
    private final YamlConfiguration y;
    private boolean dirty;

    Stats(File file) {
        this.file = file;
        this.y = YamlConfiguration.loadConfiguration(file);
    }

    public void add(Player p, String game, String kind, int n) {
        String base = game + "." + p.getUniqueId() + ".";
        y.set(base + "name", p.getName());
        y.set(base + kind, y.getInt(base + kind) + n);
        dirty = true;
    }

    public void add(Player p, String game, String kind) { add(p, game, kind, 1); }

    /** Keeps the best (highest) value, e.g. most waves survived. */
    public void best(Player p, String game, String kind, int value) {
        String base = game + "." + p.getUniqueId() + ".";
        if (y.getInt(base + kind) >= value) return;
        y.set(base + "name", p.getName());
        y.set(base + kind, value);
        dirty = true;
    }

    public int get(UUID id, String game, String kind) {
        return y.getInt(game + "." + id + "." + kind);
    }

    public List<Entry> top(String game, String kind, int n) {
        List<Entry> out = new ArrayList<>();
        ConfigurationSection sec = y.getConfigurationSection(game);
        if (sec == null) return out;
        for (String k : sec.getKeys(false)) {
            int v = sec.getInt(k + "." + kind);
            if (v <= 0) continue;
            try { out.add(new Entry(UUID.fromString(k), sec.getString(k + ".name", "?"), v)); } catch (IllegalArgumentException ignore) { }
        }
        out.sort(Comparator.comparingInt(Entry::value).reversed());
        return out.size() > n ? out.subList(0, n) : out;
    }

    public void save() {
        if (!dirty) return;
        try { y.save(file); dirty = false; } catch (IOException ignore) { }
    }
}
