package com.jace.worlds;

import java.io.File;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.List;
import java.util.logging.Level;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;

/**
 * Keeps a separate inventory, ender chest, XP, health and hunger for each group of worlds,
 * so things from Survival never end up in the lobby or a minigame (and the other way round).
 * Saved in plugins/JaceWorlds/players/<uuid>.yml.
 */
final class Inventories {
    private final JaceWorlds plugin;

    Inventories(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    private File file(Player p) {
        return new File(plugin.getDataFolder(), "players/" + p.getUniqueId() + ".yml");
    }

    /** Saves what the player has now as their stuff for this group. Returns false if it couldn't be saved. */
    boolean save(Player p, String group, Location last) {
        File f = file(p);
        YamlConfiguration y = read(f);
        if (y == null) {
            plugin.getLogger().severe(p.getName() + "'s inventory file is damaged (" + f.getName() + "); not touching it. Fix or restore it from "
                    + f.getName() + ".bak.");
            return false;
        }
        String b = group + ".";
        y.set(group, null);
        y.set(b + "inventory", list(p.getInventory().getContents()));
        y.set(b + "ender-chest", list(p.getEnderChest().getContents()));
        y.set(b + "level", p.getLevel());
        y.set(b + "exp", (double) p.getExp());
        y.set(b + "health", p.getHealth());
        y.set(b + "food", p.getFoodLevel());
        y.set(b + "saturation", (double) p.getSaturation());
        y.set(b + "effects", new ArrayList<>(p.getActivePotionEffects()));
        y.set(b + "gamemode", p.getGameMode().name());
        y.set(b + "fire", p.getFireTicks());
        if (last != null && last.getWorld() != null) {
            // Plain numbers, not a saved Location: those can't be read back while their world isn't loaded
            // (idle realms unload), which threw errors and lost the spot.
            y.set(b + "location.world", last.getWorld().getName());
            y.set(b + "location.x", last.getX());
            y.set(b + "location.y", last.getY());
            y.set(b + "location.z", last.getZ());
            y.set(b + "location.yaw", (double) last.getYaw());
            y.set(b + "location.pitch", (double) last.getPitch());
        }
        try {
            f.getParentFile().mkdirs();
            // Write a new file first, keep the old one as .bak, then swap: a crash mid-save can't leave a half-written file.
            File tmp = new File(f.getPath() + ".tmp");
            y.save(tmp);
            if (f.isFile()) Files.copy(f.toPath(), new File(f.getPath() + ".bak").toPath(), StandardCopyOption.REPLACE_EXISTING);
            try {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException e) {
                Files.move(tmp.toPath(), f.toPath(), StandardCopyOption.REPLACE_EXISTING);
            }
            return true;
        } catch (IOException e) {
            plugin.getLogger().log(Level.SEVERE, "Couldn't save " + p.getName() + "'s " + group + " inventory", e);
            return false;
        }
    }

    /** The player's file, or null if it exists but can't be read (then nothing must overwrite it). */
    private static YamlConfiguration read(File f) {
        YamlConfiguration y = new YamlConfiguration();
        if (!f.isFile()) return y;
        try {
            y.load(f);
            return y;
        } catch (Exception e) {
            return null;
        }
    }

    private static List<ItemStack> list(ItemStack[] items) {
        List<ItemStack> out = new ArrayList<>();
        for (ItemStack i : items) out.add(i == null ? null : i.clone());
        return out;
    }

    /** Empties the player: no items, full health and food, no effects. */
    static void clear(Player p) {
        p.closeInventory();
        p.getInventory().clear();
        p.getEnderChest().clear();
        p.setItemOnCursor(null);
        p.setLevel(0);
        p.setExp(0);
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(max == null ? 20 : max.getValue());
        p.setFoodLevel(20);
        p.setSaturation(5);
        p.setFireTicks(0);
        p.setFallDistance(0);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
    }

    /** Gives the player their saved stuff for this group. Returns false if they had nothing saved (they start empty). */
    @SuppressWarnings("unchecked")
    boolean load(Player p, String group) {
        YamlConfiguration y = read(file(p));
        if (y == null) throw new IllegalStateException("damaged inventory file");
        clear(p);
        ConfigurationSection s = y.getConfigurationSection(group);
        if (s == null) return false;
        List<ItemStack> inv = (List<ItemStack>) s.getList("inventory", List.of());
        ItemStack[] contents = new ItemStack[p.getInventory().getSize()];
        for (int i = 0; i < Math.min(contents.length, inv.size()); i++) contents[i] = inv.get(i);
        p.getInventory().setContents(contents);
        List<ItemStack> ender = (List<ItemStack>) s.getList("ender-chest", List.of());
        ItemStack[] ec = new ItemStack[p.getEnderChest().getSize()];
        for (int i = 0; i < Math.min(ec.length, ender.size()); i++) ec[i] = ender.get(i);
        p.getEnderChest().setContents(ec);
        p.setLevel(s.getInt("level"));
        p.setExp((float) Math.max(0, Math.min(0.9999, s.getDouble("exp"))));
        var max = p.getAttribute(Attribute.MAX_HEALTH);
        double cap = max == null ? 20 : max.getValue();
        p.setHealth(Math.max(1, Math.min(cap, s.getDouble("health", cap))));
        p.setFoodLevel(s.getInt("food", 20));
        p.setSaturation((float) s.getDouble("saturation", 5));
        p.setFireTicks(s.getInt("fire"));
        for (Object o : s.getList("effects", List.of())) if (o instanceof PotionEffect e) p.addPotionEffect(e);
        try {
            p.setGameMode(GameMode.valueOf(s.getString("gamemode", "SURVIVAL")));
        } catch (IllegalArgumentException ignore) { }
        return true;
    }

    /** Where the player last was in this group (e.g. where they left Survival). */
    Location last(Player p, String group) {
        YamlConfiguration y = read(file(p));
        if (y == null) return null;
        ConfigurationSection s = y.getConfigurationSection(group + ".location");
        if (s != null && s.isString("world")) {
            org.bukkit.World w = org.bukkit.Bukkit.getWorld(s.getString("world"));
            return w == null ? null : new Location(w, s.getDouble("x"), s.getDouble("y"), s.getDouble("z"), (float) s.getDouble("yaw"), (float) s.getDouble("pitch"));
        }
        Location l = y.getLocation(group + ".location");   // older files
        return l != null && l.getWorld() != null ? l : null;
    }
}
