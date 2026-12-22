package com.jace.bedwars;

import com.jace.core.Msg;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.Menu;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;

/**
 * Building a Bedwars map: tools in slots 0-7 while editing in the Map Maker.
 * Map data:
 *   teams.<color>.spawn "x,y,z,yaw"   teams.<color>.bed "x,y,z" (one half of the bed)   teams.<color>.gen "x,y,z"
 *   diamond / emerald: ["x,y,z", ...]   shops / upgrades: ["x,y,z,yaw", ...]   team-size: 1-4
 */
final class Setup implements Listener {
    private final JaceBedwars plugin;
    private final Map<UUID, String> editing = new HashMap<>();
    private final Map<UUID, Team> picked = new HashMap<>();

    Setup(JaceBedwars plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- reading a map's setup

    static List<Team> completeTeams(GameMap map) {
        List<Team> out = new ArrayList<>();
        for (Team t : Team.values()) {
            ConfigurationSection s = map.data().getConfigurationSection("teams." + t.key());
            if (s != null && s.contains("spawn") && s.contains("bed") && s.contains("gen")) out.add(t);
        }
        return out;
    }

    static int teamSize(GameMap map) {
        return Math.max(1, Math.min(4, map.data().getInt("team-size", 1)));
    }

    static List<String> problems(GameMap map) {
        List<String> p = new ArrayList<>();
        World w = map.world();
        for (Team t : Team.values()) {
            ConfigurationSection s = map.data().getConfigurationSection("teams." + t.key());
            if (s == null) continue;
            if (w != null && s.contains("bed")) {
                Block b = Loc.blockAt(w, s.getString("bed"));
                if (b == null || !(b.getBlockData() instanceof Bed)) {
                    s.set("bed", null);
                    map.save();
                }
            }
            List<String> missing = new ArrayList<>();
            if (!s.contains("spawn")) missing.add("spawn");
            if (!s.contains("bed")) missing.add("bed");
            if (!s.contains("gen")) missing.add("generator");
            if (!missing.isEmpty()) p.add(t.display + " team needs: " + String.join(", ", missing) + ".");
        }
        if (completeTeams(map).size() < 2) p.add("Set up at least 2 teams (spawn, bed and generator each).");
        if (map.data().getStringList("shops").isEmpty()) p.add("Place at least one Item Shop.");
        return p;
    }

    // ---------------------------------------------------------------- tools

    void startEditing(Player p, GameMap map) {
        editing.put(p.getUniqueId(), map.id());
        picked.putIfAbsent(p.getUniqueId(), Team.RED);
        giveTools(p);
        Msg.send(p, "<gray>Bedwars tools: pick a team with the <white>wool</white>, then set its spawn, bed and generator. "
                + "Add diamond/emerald generators and shops. <white>Sneak + right-click</white> removes. <white>/bw setup</white> shows what's done, "
                + "<white>/bw teamsize <n></white> sets players per team.");
    }

    void stopEditing(Player p) {
        editing.remove(p.getUniqueId());
        var inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            String id = plugin.itemId(inv.getItem(i));
            if (id != null && id.startsWith("setup-")) inv.setItem(i, null);
        }
    }

    private void giveTools(Player p) {
        Team t = picked.getOrDefault(p.getUniqueId(), Team.RED);
        var inv = p.getInventory();
        inv.setItem(0, plugin.tag(Menu.item(t.wool, "<bold>Team: " + t.tag() + "</bold> <gray>(right-click to change)",
                "<gray>The other tools set things", "<gray>for this team. Sneak = go back."), "setup-team"));
        inv.setItem(1, plugin.tag(Menu.item(Material.ARMOR_STAND, "<bold>" + t.tag() + " spawn <gray>(right-click)",
                "<gray>Sets where " + t.display + " spawns:", "<gray>right where you stand.", "<gray>Sneak + right-click: remove the whole team."), "setup-spawn"));
        inv.setItem(2, plugin.tag(Menu.item(t.bed, "<bold>" + t.tag() + " bed <gray>(place it)", "<gray>Breaking it removes it again."), "setup-bed"));
        inv.setItem(3, plugin.tag(Menu.item(Material.IRON_BLOCK, "<bold>" + t.tag() + " generator <gray>(right-click a block)",
                "<gray>Iron and gold drop on top of it.", "<gray>Sneak + right-click: remove."), "setup-gen"));
        inv.setItem(4, plugin.tag(Menu.item(Material.DIAMOND_BLOCK, "<aqua><bold>Diamond generator <gray>(right-click a block)",
                "<gray>Add as many as you like.", "<gray>Sneak + right-click: remove the nearest."), "setup-diamond"));
        inv.setItem(5, plugin.tag(Menu.item(Material.EMERALD_BLOCK, "<green><bold>Emerald generator <gray>(right-click a block)",
                "<gray>Usually in the middle.", "<gray>Sneak + right-click: remove the nearest."), "setup-emerald"));
        inv.setItem(6, plugin.tag(Menu.item(Material.VILLAGER_SPAWN_EGG, "<gold><bold>Item Shop <gray>(right-click a block)",
                "<gray>A shopkeeper stands here,", "<gray>facing you. One per base is normal.", "<gray>Sneak + right-click: remove the nearest."), "setup-shop"));
        inv.setItem(7, plugin.tag(Menu.item(Material.WANDERING_TRADER_SPAWN_EGG, "<light_purple><bold>Team Upgrades <gray>(right-click a block)",
                "<gray>Upgrades shopkeeper (paid in diamonds).", "<gray>Sneak + right-click: remove the nearest."), "setup-upgrades"));
    }

    GameMap editingMap(Player p) {
        String id = editing.get(p.getUniqueId());
        GameMap m = id == null ? null : JaceWorlds.get().maps().get(id);
        return m != null && p.getWorld().getName().equals(m.worldName()) ? m : null;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL) return;
        String id = plugin.itemId(e.getItem());
        if (id == null || !id.startsWith("setup-") || id.equals("setup-bed")) return;
        e.setCancelled(true);
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        GameMap map = editingMap(p);
        if (map == null) return;
        Team t = picked.getOrDefault(p.getUniqueId(), Team.RED);
        Block clicked = e.getClickedBlock();
        boolean sneak = p.isSneaking();
        var d = map.data();
        String base = "teams." + t.key() + ".";
        switch (id) {
            case "setup-team" -> {
                Team[] all = Team.values();
                picked.put(p.getUniqueId(), all[(t.ordinal() + (sneak ? all.length - 1 : 1)) % all.length]);
                giveTools(p);
                return;
            }
            case "setup-spawn" -> {
                if (sneak) {
                    removeBed(map, p.getWorld(), t);
                    d.set("teams." + t.key(), null);
                    Msg.ok(p, "Removed the " + t.display + " team.");
                } else {
                    d.set(base + "spawn", Loc.spot(p.getLocation()));
                    Msg.ok(p, t.display + " spawn set here.");
                }
            }
            case "setup-gen" -> {
                if (sneak) {
                    d.set(base + "gen", null);
                    Msg.ok(p, "Removed the " + t.display + " generator.");
                } else {
                    if (clicked == null) { Msg.error(p, "Right-click a block."); return; }
                    d.set(base + "gen", Loc.block(clicked));
                    Msg.ok(p, t.display + " generator set on top of that block.");
                }
            }
            case "setup-diamond", "setup-emerald", "setup-shop", "setup-upgrades" -> {
                String list = id.substring(6).equals("shop") ? "shops" : id.substring(6);
                List<String> spots = new ArrayList<>(d.getStringList(list));
                String what = switch (list) {
                    case "diamond" -> "Diamond generator";
                    case "emerald" -> "Emerald generator";
                    case "shops" -> "Item Shop";
                    default -> "Team Upgrades";
                };
                if (sneak) {
                    String near = nearest(p.getWorld(), spots, p.getLocation(), 5);
                    if (near == null) { Msg.error(p, "No " + what + " within 5 blocks."); return; }
                    spots.remove(near);
                    Msg.ok(p, "Removed that " + what + ".");
                } else {
                    if (clicked == null) { Msg.error(p, "Right-click a block."); return; }
                    if (list.equals("shops") || list.equals("upgrades")) {
                        Location at = Loc.top(clicked);
                        at.setYaw(p.getLocation().getYaw() + 180);
                        spots.add(Loc.spot(at));
                    } else {
                        spots.add(Loc.block(clicked));
                    }
                    Msg.ok(p, what + " added (" + spots.size() + " now).");
                }
                d.set(list, spots);
            }
            default -> { return; }
        }
        map.save();
    }

    /** The stored spot closest to a location (within max blocks), or null. */
    private static String nearest(World w, List<String> spots, Location from, double max) {
        String best = null;
        double bestD = max * max;
        for (String s : spots) {
            Location l = Loc.parse(w, s);
            if (l == null) continue;
            double dd = l.distanceSquared(from);
            if (dd <= bestD) { bestD = dd; best = s; }
        }
        return best;
    }

    private static void removeBed(GameMap map, World w, Team t) {
        Block b = Loc.blockAt(w, map.data().getString("teams." + t.key() + ".bed"));
        if (b != null && b.getBlockData() instanceof Bed) {
            Block other = otherHalf(b);
            b.setType(Material.AIR, false);
            if (other != null) other.setType(Material.AIR, false);
        }
    }

    static Block otherHalf(Block b) {
        if (!(b.getBlockData() instanceof Bed bed)) return null;
        return bed.getPart() == Bed.Part.FOOT ? b.getRelative(bed.getFacing()) : b.getRelative(bed.getFacing().getOppositeFace());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedPlace(BlockPlaceEvent e) {
        if (!"setup-bed".equals(plugin.itemId(e.getItemInHand()))) return;
        Player p = e.getPlayer();
        GameMap map = editingMap(p);
        if (map == null) return;
        Team t = picked.getOrDefault(p.getUniqueId(), Team.RED);
        String key = "teams." + t.key() + ".bed";
        String old = map.data().getString(key);
        if (old != null && !old.equals(Loc.block(e.getBlockPlaced()))) removeBed(map, p.getWorld(), t);
        map.data().set(key, Loc.block(e.getBlockPlaced()));
        map.save();
        Msg.ok(p, t.display + " bed placed." + (old != null ? " (The old one was removed.)" : ""));
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBedBreak(BlockBreakEvent e) {
        if (!(e.getBlock().getBlockData() instanceof Bed)) return;
        GameMap map = JaceWorlds.get().maps().byWorld(e.getBlock().getWorld());
        if (map == null || !map.game().equals("bedwars")) return;
        Block b = e.getBlock(), other = otherHalf(b);
        for (Team t : Team.values()) {
            String pos = map.data().getString("teams." + t.key() + ".bed");
            if (pos != null && (pos.equals(Loc.block(b)) || (other != null && pos.equals(Loc.block(other))))) {
                map.data().set("teams." + t.key() + ".bed", null);
                map.save();
                Msg.send(e.getPlayer(), "<yellow>Removed the " + t.tag() + " <yellow>bed from the map.");
            }
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        String id = plugin.itemId(e.getItemDrop().getItemStack());
        if (id != null && id.startsWith("setup-")) e.setCancelled(true);
    }

    /** Shows where everything is to players building a Bedwars map. Runs twice a second. */
    void particles() {
        for (Map.Entry<UUID, String> en : editing.entrySet()) {
            Player p = Bukkit.getPlayer(en.getKey());
            if (p == null) continue;
            GameMap map = editingMap(p);
            if (map == null) continue;
            World w = p.getWorld();
            var d = map.data();
            for (Team t : Team.values()) {
                Particle.DustOptions dust = new Particle.DustOptions(t.leather, 1.6f);
                Location s = Loc.parse(w, d.getString("teams." + t.key() + ".spawn"));
                if (s != null) p.spawnParticle(Particle.DUST, s.clone().add(0, 1, 0), 6, 0.2, 0.5, 0.2, dust);
                Block g = Loc.blockAt(w, d.getString("teams." + t.key() + ".gen"));
                if (g != null) p.spawnParticle(Particle.DUST, Loc.top(g), 4, 0.3, 0.1, 0.3, dust);
            }
            dots(p, w, d.getStringList("diamond"), Color.AQUA, true);
            dots(p, w, d.getStringList("emerald"), Color.LIME, true);
            dots(p, w, d.getStringList("shops"), Color.ORANGE, false);
            dots(p, w, d.getStringList("upgrades"), Color.PURPLE, false);
        }
    }

    private static void dots(Player p, World w, List<String> spots, Color c, boolean blocks) {
        Particle.DustOptions dust = new Particle.DustOptions(c, 1.6f);
        for (String s : spots) {
            Location l = blocks ? Loc.top(Loc.blockAt(w, s)) : Loc.parse(w, s);
            if (l != null) p.spawnParticle(Particle.DUST, l.clone().add(0, blocks ? 0 : 1, 0), 5, 0.2, 0.4, 0.2, dust);
        }
    }

    /** /bw setup: what's done on the map being built. */
    void info(Player p) {
        GameMap map = editingMap(p);
        if (map == null) { Msg.error(p, "Go into a Bedwars map you're building first (/map edit <id>)."); return; }
        var d = map.data();
        Msg.send(p, "<yellow><bold>Bedwars setup</bold> <gray>for <white><n></white> · " + teamSize(map) + " per team", Msg.p("n", map.name()));
        for (Team t : Team.values()) {
            ConfigurationSection s = d.getConfigurationSection("teams." + t.key());
            if (s == null) continue;
            Msg.raw(p, "<gray>• " + t.tag() + "<gray>: spawn " + mark(s.contains("spawn")) + " bed " + mark(s.contains("bed")) + " generator " + mark(s.contains("gen")));
        }
        Msg.raw(p, "<gray>• Diamond generators: <white>" + d.getStringList("diamond").size() + "<gray>, emerald: <white>" + d.getStringList("emerald").size());
        Msg.raw(p, "<gray>• Item Shops: <white>" + d.getStringList("shops").size() + "<gray>, Team Upgrades: <white>" + d.getStringList("upgrades").size());
        List<String> problems = problems(map);
        Msg.raw(p, problems.isEmpty() ? "<green>Ready to publish!" : "<red>To do: <gray>" + String.join(" ", problems));
    }

    private static String mark(boolean ok) {
        return ok ? "<green>✔</green>" : "<red>✘</red>";
    }

    void teamSize(Player p, int n) {
        GameMap map = editingMap(p);
        if (map == null) { Msg.error(p, "Go into a Bedwars map you're building first (/map edit <id>)."); return; }
        map.data().set("team-size", Math.max(1, Math.min(4, n)));
        map.save();
        Msg.ok(p, "Players per team: " + teamSize(map) + ".");
    }
}
