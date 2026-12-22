package com.jace.core.data;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.logging.Level;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.java.JavaPlugin;

/** Loads and saves player data. Everyone who has ever joined is kept in memory (fine for a small server). */
public final class DataStore {
    private final JavaPlugin plugin;
    private final File dir;
    private final Map<UUID, PlayerData> all = new ConcurrentHashMap<>();

    public DataStore(JavaPlugin plugin) {
        this.plugin = plugin;
        this.dir = new File(plugin.getDataFolder(), "players");
    }

    public void loadAll() {
        dir.mkdirs();
        File[] files = dir.listFiles((d, n) -> n.endsWith(".yml"));
        if (files == null) return;
        for (File f : files) {
            try {
                UUID id = UUID.fromString(f.getName().replace(".yml", ""));
                PlayerData data = new PlayerData(id);
                data.load(YamlConfiguration.loadConfiguration(f));
                all.put(id, data);
            } catch (IllegalArgumentException e) {
                plugin.getLogger().warning("Skipping odd file in players/: " + f.getName());
            }
        }
    }

    public PlayerData get(UUID id) {
        return all.computeIfAbsent(id, PlayerData::new);
    }

    public PlayerData get(Player p) {
        PlayerData d = get(p.getUniqueId());
        d.resolve();
        return d;
    }

    /** Only returns data for players who have joined before. */
    public PlayerData find(UUID id) {
        return all.get(id);
    }

    /** Finds a known player by name (online first, then anyone who has joined before). */
    public PlayerData findByName(String name) {
        Player online = Bukkit.getPlayerExact(name);
        if (online == null) online = Bukkit.getPlayerExact("." + name);
        if (online != null) return get(online);
        for (PlayerData d : all.values()) {
            if (d.name.equalsIgnoreCase(name) || d.name.equalsIgnoreCase("." + name)) return d;
        }
        return null;
    }

    public OfflinePlayer offline(PlayerData d) {
        return Bukkit.getOfflinePlayer(d.id);
    }

    public List<PlayerData> top(int count) {
        List<PlayerData> list = new ArrayList<>(all.values());
        list.sort(Comparator.comparingDouble((PlayerData d) -> d.balance).reversed());
        return list.subList(0, Math.min(count, list.size()));
    }

    /** Everyone who has joined before. */
    public java.util.Collection<PlayerData> all() {
        return all.values();
    }

    public int count() {
        return all.size();
    }

    public void save(PlayerData d) {
        try {   // one player's bad data must never stop everyone else from saving

            dir.mkdirs();
            d.save().save(new File(dir, d.id + ".yml"));
            d.dirty = false;
        } catch (IOException | RuntimeException e) {
            plugin.getLogger().log(Level.WARNING, "Could not save data for " + d.name, e);
        }
    }

    public void saveChanged() {
        for (PlayerData d : all.values()) if (d.dirty) save(d);
    }

    public void saveAll() {
        for (PlayerData d : all.values()) save(d);
    }
}
