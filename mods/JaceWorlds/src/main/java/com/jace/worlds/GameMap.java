package com.jace.worlds;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.MemoryConfiguration;
import org.bukkit.entity.Player;

/** One map made with the Map Maker: its own world plus who made it and whether it's published / Jace Verified. */
public final class GameMap {
    public final String id;
    final String game;
    String name;
    final UUID author;
    String authorName;
    final Set<UUID> builders = new LinkedHashSet<>();
    final String worldName;
    boolean published;
    boolean verified;
    /** Who can play it once published: "public" (Community maps), "friends" (invited players) or "private" (only the makers). */
    String visibility = "public";
    final Set<UUID> invited = new LinkedHashSet<>();
    /** The makers beat the map since it was last changed (needed to publish). */
    boolean cleared;
    /** Who can join in building: "off" (only builders), "friends" (the maker's friends) or "anyone". */
    String collab = "off";
    final long created;
    int plays;
    double[] spawn = {0.5, 65, 0.5, 0, 0};
    /** The game's own settings for this map (Parkour checkpoints, Bedwars team spawns, ...). */
    final ConfigurationSection data;

    GameMap(String id, String game, String name, UUID author, String authorName, String worldName, long created, ConfigurationSection data) {
        this.id = id;
        this.game = game;
        this.name = name;
        this.author = author;
        this.authorName = authorName;
        this.worldName = worldName;
        this.created = created;
        this.data = data != null ? data : new MemoryConfiguration();
    }

    public String id() { return id; }
    public String game() { return game; }
    public String name() { return name; }
    public UUID author() { return author; }
    public String authorName() { return authorName; }
    public boolean published() { return published; }
    public boolean verified() { return verified; }
    public int plays() { return plays; }
    public String worldName() { return worldName; }
    public Set<UUID> builders() { return Set.copyOf(builders); }
    public String visibility() { return visibility; }
    public Set<UUID> invited() { return Set.copyOf(invited); }
    public boolean cleared() { return cleared; }
    public String collab() { return collab; }

    /** True if this player can join in building because the maker opened the map (not a builder by name). */
    public boolean openTo(Player p) {
        return switch (collab) {
            case "anyone" -> true;
            case "friends" -> com.jace.core.Hooks.friends.friends(author, p.getUniqueId());
            default -> false;
        };
    }

    /** True if this player may play the map: its makers, or anyone it's published for. */
    public boolean canPlay(Player p) {
        if (canEdit(p)) return true;
        if (!published) return false;
        return switch (visibility) {
            case "friends" -> invited.contains(p.getUniqueId());
            case "private" -> false;
            default -> true;
        };
    }

    /** A maker beat the map (finished it / won on it): now it can be published. Games call this. */
    public void beaten(Player p) {
        if (cleared || !canEdit(p)) return;
        cleared = true;
        save();
        com.jace.core.Msg.send(p, "<green><bold>You beat your map!</bold> <gray>Now you can publish it: <white>/publish</white> or the <aqua>Map Settings</aqua> star.");
    }

    /** The map was changed while building: it has to be beaten again before (re)publishing. */
    public void changed() {
        if (!cleared) return;
        cleared = false;
        save();
    }

    /** The game's settings for this map. Call {@link #save()} after changing them. */
    public ConfigurationSection data() { return data; }

    public void save() {
        JaceWorlds.get().maps().save();
    }

    /** True if this player may build the map (the maker, their builders, or staff). */
    public boolean canEdit(Player p) {
        return p.getUniqueId().equals(author) || builders.contains(p.getUniqueId()) || openTo(p) || p.hasPermission("jaceworlds.admin");
    }

    /** The map's world, loaded if needed. */
    public World world() {
        World w = Bukkit.getWorld(worldName);
        if (w != null) return w;
        w = new WorldCreator(worldName).generator(new VoidGen()).generateStructures(false).createWorld();
        if (w != null) Maps.quietWorld(w);
        return w;
    }

    public Location spawn() {
        return new Location(world(), spawn[0], spawn[1], spawn[2], (float) spawn[3], (float) spawn[4]);
    }

    public void setSpawn(Location l) {
        spawn = new double[] {l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch()};
        save();
    }

    /** Renames the map (1-32 characters, no tags). */
    public void rename(String newName) {
        String clean = newName.replaceAll("[<>]", "").trim();
        if (clean.isEmpty() || clean.length() > 32) return;
        name = clean;
        save();
    }

    /** Publishes (or hides) the map. Hiding also takes Jace Verified off. */
    public void setPublished(boolean on) {
        published = on;
        if (!on) verified = false;
        save();
    }

    /** Jace Verified maps show in the game's main map menu. Only published maps can be verified. */
    public void setVerified(boolean on) {
        verified = on && published;
        save();
    }

    /** Counts a play (shown in the map menus). */
    public void played() {
        plays++;
        save();
    }
}
