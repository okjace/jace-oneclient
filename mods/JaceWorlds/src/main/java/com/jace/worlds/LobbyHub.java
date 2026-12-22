package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.Bisected;
import org.bukkit.block.data.type.Leaves;
import org.bukkit.block.data.type.Stairs;
import org.bukkit.entity.Display;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Interaction;
import org.bukkit.entity.ItemDisplay;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.Transformation;
import org.joml.AxisAngle4f;
import org.joml.Vector3f;

/**
 * The lobby hub: a plaza with a fountain and a floating title, a ring of game stands (spinning icon, live player
 * count, click to play), leaderboards and a Map Maker stand. Blocks are built once (lobby.hub-version); the
 * floating text and click areas are made fresh every start and kept up to date.
 */
final class LobbyHub implements Listener {
    static final int VERSION = 2;
    private static final int Y = 64;           // floor level (players stand at 65)
    private static final int RADIUS = 34;
    private static final double RING = 20;     // where the game stands go

    private final JaceWorlds plugin;
    private final NamespacedKey key;
    private final List<Entity> spawned = new ArrayList<>();
    private final Map<String, TextDisplay> standText = new HashMap<>();
    private final Map<String, ItemDisplay> standIcon = new HashMap<>();
    private final List<TextDisplay> boards = new ArrayList<>();
    private TextDisplay title;
    private String layout = "";
    private int ticks;

    LobbyHub(JaceWorlds plugin) {
        this.plugin = plugin;
        this.key = new NamespacedKey(plugin, "hub");
    }

    // ---------------------------------------------------------------- building (blocks)

    /** Builds the hub if this lobby has an older one (or none). */
    void buildIfNeeded(World w) {
        if (plugin.getConfig().getInt("lobby.hub-version", 0) >= VERSION) return;
        String style = style();
        build(w, style);
        plugin.getConfig().set("lobby.style", style);
        plugin.getConfig().set("lobby.hub-version", VERSION);
        plugin.getConfig().set("lobby.built", true);
        if (plugin.getConfig().getDoubleList("lobby.spawn").size() != 5)
            plugin.getConfig().set("lobby.spawn", List.of(0.5, (double) Y + 1, 9.5, 180.0, 0.0));
        plugin.saveConfig();
        plugin.getLogger().info("Built the lobby hub (version " + VERSION + ").");
    }

    /** "modern" (clean white, glass and light) or "classic" (stone, lanterns and wood). */
    String style() {
        // Lobbies built before styles existed are classic; brand new ones are modern.
        return plugin.getConfig().getString("lobby.style", plugin.getConfig().getInt("lobby.hub-version", 0) > 0 ? "classic" : "modern");
    }

    void build(World w, String style) {
        if (style.equals("modern")) { buildModern(w); return; }
        Random r = new Random(7);
        // Clear the old lobby.
        for (int x = -RADIUS - 2; x <= RADIUS + 2; x++) for (int z = -RADIUS - 2; z <= RADIUS + 2; z++)
            for (int y = Y - 12; y <= Y + 14; y++) w.getBlockAt(x, y, z).setType(Material.AIR, false);

        // The island: floor patterns, rounded underside.
        for (int x = -RADIUS; x <= RADIUS; x++) for (int z = -RADIUS; z <= RADIUS; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > RADIUS + 0.4) continue;
            w.getBlockAt(x, Y, z).setType(floor(x, z, d, r), false);
            int depth = (int) Math.max(1, Math.round(10 * (1 - Math.pow(d / (RADIUS + 1), 2)) + r.nextInt(2)));
            for (int i = 1; i <= depth; i++) {
                Material m = i == 1 ? Material.STONE_BRICKS : i < 4 ? Material.STONE : (r.nextInt(6) == 0 ? Material.MOSSY_COBBLESTONE : Material.DEEPSLATE);
                w.getBlockAt(x, Y - i, z).setType(m, false);
            }
        }
        // Low wall around the edge with lanterns.
        for (int i = 0; i < 360; i++) {
            double a = Math.toRadians(i);
            int x = (int) Math.round(Math.cos(a) * RADIUS), z = (int) Math.round(Math.sin(a) * RADIUS);
            w.getBlockAt(x, Y + 1, z).setType(Material.POLISHED_BLACKSTONE_BRICK_WALL, true);
        }
        for (int i = 0; i < 16; i++) {
            double a = 2 * Math.PI * i / 16;
            int x = (int) Math.round(Math.cos(a) * (RADIUS - 1)), z = (int) Math.round(Math.sin(a) * (RADIUS - 1));
            post(w, x, z);
        }
        fountain(w);
        // Flower beds and trees between the plaza and the game ring, and on the outside.
        for (int i = 0; i < 8; i++) {
            double a = 2 * Math.PI * i / 8 + Math.PI / 8;
            bed(w, (int) Math.round(Math.cos(a) * 13.5), (int) Math.round(Math.sin(a) * 13.5), r);
        }
        for (int i = 0; i < 10; i++) {
            double a = 2 * Math.PI * i / 10 + 0.3;
            tree(w, (int) Math.round(Math.cos(a) * 28), (int) Math.round(Math.sin(a) * 28), r, i % 2 == 0);
        }
        // Benches facing the fountain.
        for (int i = 0; i < 4; i++) bench(w, i);
        w.setSpawnLocation(0, Y + 1, 9);
    }

    private static Material floor(int x, int z, double d, Random r) {
        if (d <= 4.5) return Material.CHISELED_QUARTZ_BLOCK;
        if (d <= 5.5) return Material.SMOOTH_QUARTZ;
        if (d <= 11.5) {
            boolean path = Math.abs(x) <= 1 || Math.abs(z) <= 1;
            if (path) return Material.QUARTZ_BRICKS;
            if (Math.abs(d - 8.5) < 0.5) return Material.SEA_LANTERN;
            return (x + z & 1) == 0 ? Material.POLISHED_ANDESITE : Material.POLISHED_DIORITE;
        }
        if (d <= 12.5) return Material.POLISHED_DEEPSLATE;
        if (Math.abs(d - RING) <= 3.5) return Math.abs(d - RING) <= 2.5 ? Material.POLISHED_BLACKSTONE_BRICKS : Material.GILDED_BLACKSTONE;
        boolean path = Math.abs(x) <= 1 || Math.abs(z) <= 1;
        if (path) return Material.MUD_BRICKS;
        return switch (r.nextInt(10)) {
            case 0 -> Material.MOSS_BLOCK;
            case 1, 2 -> Material.ROOTED_DIRT;
            default -> Material.GRASS_BLOCK;
        };
    }

    private static void post(World w, int x, int z) {
        w.getBlockAt(x, Y + 1, z).setType(Material.POLISHED_BLACKSTONE_BRICKS, false);
        w.getBlockAt(x, Y + 2, z).setType(Material.DARK_OAK_FENCE, true);
        w.getBlockAt(x, Y + 3, z).setType(Material.DARK_OAK_FENCE, true);
        w.getBlockAt(x, Y + 4, z).setType(Material.LANTERN, false);
    }

    private static void fountain(World w) {
        for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > 4.4) continue;
            if (d > 3.4) w.getBlockAt(x, Y + 1, z).setType(Material.QUARTZ_BRICKS, false);
            else w.getBlockAt(x, Y, z).setType(Material.WATER, false);
            if (d <= 3.4) w.getBlockAt(x, Y - 1, z).setType(Material.PRISMARINE_BRICKS, false);
        }
        for (int y = Y; y <= Y + 3; y++) w.getBlockAt(0, y, 0).setType(y == Y + 3 ? Material.SEA_LANTERN : Material.QUARTZ_PILLAR, false);
        w.getBlockAt(0, Y + 4, 0).setType(Material.WATER, true);
    }

    private static void bed(World w, int cx, int cz, Random r) {
        Material[] flowers = {Material.PINK_TULIP, Material.ALLIUM, Material.CORNFLOWER, Material.OXEYE_DAISY, Material.LILY_OF_THE_VALLEY, Material.POPPY};
        for (int x = -1; x <= 1; x++) for (int z = -1; z <= 1; z++) {
            w.getBlockAt(cx + x, Y, cz + z).setType(Material.GRASS_BLOCK, false);
            w.getBlockAt(cx + x, Y + 1, cz + z).setType(flowers[r.nextInt(flowers.length)], false);
        }
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            if (Math.abs(x) == 2 || Math.abs(z) == 2) w.getBlockAt(cx + x, Y + 1, cz + z).setType(Material.SPRUCE_TRAPDOOR, false);
        }
    }

    private static void tree(World w, int cx, int cz, Random r, boolean cherry) {
        Material log = cherry ? Material.CHERRY_LOG : Material.BIRCH_LOG;
        Material leaves = cherry ? Material.CHERRY_LEAVES : Material.AZALEA_LEAVES;
        int h = 5 + r.nextInt(2);
        w.getBlockAt(cx, Y, cz).setType(Material.GRASS_BLOCK, false);
        for (int y = 1; y <= h; y++) w.getBlockAt(cx, Y + y, cz).setType(log, false);
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) for (int y = h - 2; y <= h + 2; y++) {
            double d = Math.sqrt(x * x + z * z + Math.pow((y - h) * 1.3, 2));
            if (d > 3.2 || (x == 0 && z == 0 && y <= h)) continue;
            if (d > 2.6 && r.nextInt(3) == 0) continue;
            Block b = w.getBlockAt(cx + x, Y + y, cz + z);
            if (!b.isEmpty()) continue;
            b.setType(leaves, false);
            if (b.getBlockData() instanceof Leaves l) { l.setPersistent(true); b.setBlockData(l, false); }
        }
    }

    private static void bench(World w, int i) {
        BlockFace[] faces = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
        BlockFace f = faces[i];
        // A bench at distance 7 on the diagonal-free sides, facing the fountain.
        int bx = -f.getModX() * 7, bz = -f.getModZ() * 7;
        BlockFace along = f == BlockFace.NORTH || f == BlockFace.SOUTH ? BlockFace.EAST : BlockFace.SOUTH;
        for (int k : new int[] {-3, -2, 3, 2}) {
            Block b = w.getBlockAt(bx + along.getModX() * k, Y + 1, bz + along.getModZ() * k);
            b.setType(Material.SPRUCE_STAIRS, false);
            if (b.getBlockData() instanceof Stairs s) {
                s.setFacing(f.getOppositeFace());
                s.setHalf(Bisected.Half.BOTTOM);
                b.setBlockData(s, false);
            }
        }
    }

    // ---------------------------------------------------------------- the modern hub

    /** Clean white plaza, glass rails, light strips, a glowing pool, planters and arches over the paths. */
    private void buildModern(World w) {
        Random r = new Random(11);
        for (int x = -RADIUS - 2; x <= RADIUS + 2; x++) for (int z = -RADIUS - 2; z <= RADIUS + 2; z++)
            for (int y = Y - 14; y <= Y + 14; y++) w.getBlockAt(x, y, z).setType(Material.AIR, false);
        // The island: a flat slab with a stepped, clean underside.
        for (int x = -RADIUS; x <= RADIUS; x++) for (int z = -RADIUS; z <= RADIUS; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > RADIUS + 0.4) continue;
            w.getBlockAt(x, Y, z).setType(modernFloor(x, z, d, r), false);
            int depth = 2 + (int) Math.round(9 * Math.pow(Math.max(0, 1 - d / (RADIUS + 1)), 0.8));
            for (int i = 1; i <= depth; i++) {
                Material m = i == 1 ? Material.SMOOTH_STONE : i == depth ? Material.LIGHT_GRAY_CONCRETE
                        : (i % 3 == 0 ? Material.POLISHED_DEEPSLATE : Material.STONE_BRICKS);
                if (i == 1 && d > RADIUS - 1.2) m = Material.QUARTZ_BRICKS;
                w.getBlockAt(x, Y - i, z).setType(m, false);
            }
            // A light strip around the underside.
            if (d > RADIUS - 0.6) w.getBlockAt(x, Y - 2, z).setType(Material.SEA_LANTERN, false);
        }
        // Glass rail around the edge, with slim light posts.
        for (int i = 0; i < 360; i++) {
            double a = Math.toRadians(i);
            int x = (int) Math.round(Math.cos(a) * RADIUS), z = (int) Math.round(Math.sin(a) * RADIUS);
            w.getBlockAt(x, Y + 1, z).setType(Material.WHITE_STAINED_GLASS_PANE, true);
        }
        for (int i = 0; i < 20; i++) {
            double a = 2 * Math.PI * i / 20;
            int x = (int) Math.round(Math.cos(a) * RADIUS), z = (int) Math.round(Math.sin(a) * RADIUS);
            if (Math.abs(x) <= 2 || Math.abs(z) <= 2) continue;
            w.getBlockAt(x, Y + 1, z).setType(Material.SMOOTH_QUARTZ, false);
            w.getBlockAt(x, Y + 2, z).setType(Material.QUARTZ_PILLAR, false);
            w.getBlockAt(x, Y + 3, z).setType(Material.END_ROD, false);
        }
        pool(w);
        // Planters between the plaza and the game ring, trees in planters on the outside.
        for (int i = 0; i < 8; i++) {
            double a = 2 * Math.PI * i / 8 + Math.PI / 8;
            planter(w, (int) Math.round(Math.cos(a) * 13.5), (int) Math.round(Math.sin(a) * 13.5), r);
        }
        for (int i = 0; i < 10; i++) {
            double a = 2 * Math.PI * i / 10 + 0.3;
            int x = (int) Math.round(Math.cos(a) * 28), z = (int) Math.round(Math.sin(a) * 28);
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                boolean rim = Math.abs(dx) == 2 || Math.abs(dz) == 2;
                w.getBlockAt(x + dx, Y, z + dz).setType(rim ? Material.SMOOTH_QUARTZ : Material.MOSS_BLOCK, false);
                if (rim) w.getBlockAt(x + dx, Y + 1, z + dz).setType(Material.SMOOTH_QUARTZ_SLAB, false);
            }
            tree(w, x, z, r, i % 2 == 0);
            w.getBlockAt(x, Y, z).setType(Material.GRASS_BLOCK, false);
        }
        for (int i = 0; i < 4; i++) modernBench(w, i);
        // Arches where the 4 paths leave the plaza.
        for (BlockFace f : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST}) arch(w, f, 16);
        w.setSpawnLocation(0, Y + 1, 9);
    }

    private static Material modernFloor(int x, int z, double d, Random r) {
        if (d <= 5.5) return Material.SMOOTH_QUARTZ;
        if (d <= 12.5) {
            if (Math.abs(d - 8.5) < 0.5) return Material.SEA_LANTERN;
            if (Math.abs(x) <= 1 || Math.abs(z) <= 1) return Material.WHITE_CONCRETE;
            return Math.floorMod(x, 5) == 0 || Math.floorMod(z, 5) == 0 ? Material.LIGHT_GRAY_CONCRETE : Material.SMOOTH_QUARTZ;
        }
        if (d <= 13.5) return Material.LIGHT_BLUE_CONCRETE;
        double ring = Math.abs(d - RING);
        if (ring <= 3.5) return ring > 2.6 ? Material.WHITE_CONCRETE : Material.GRAY_CONCRETE;
        if (Math.abs(x) <= 1 || Math.abs(z) <= 1) return Material.WHITE_CONCRETE;
        if (d > RADIUS - 1.5) return Material.SMOOTH_QUARTZ;
        return r.nextInt(14) == 0 ? Material.MOSS_BLOCK : Material.GRASS_BLOCK;
    }

    /** A shallow pool lit from below, with a glass column and a little water spout. */
    private static void pool(World w) {
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > 5.4) continue;
            if (d > 4.4) { w.getBlockAt(x, Y + 1, z).setType(Material.SMOOTH_QUARTZ_SLAB, false); continue; }
            w.getBlockAt(x, Y, z).setType(Material.WATER, false);
            w.getBlockAt(x, Y - 1, z).setType((x + z & 1) == 0 ? Material.LIGHT_BLUE_STAINED_GLASS : Material.WHITE_STAINED_GLASS, false);
            w.getBlockAt(x, Y - 2, z).setType(Material.SEA_LANTERN, false);
        }
        for (int y = Y; y <= Y + 3; y++) w.getBlockAt(0, y, 0).setType(y == Y + 3 ? Material.SEA_LANTERN : Material.LIGHT_BLUE_STAINED_GLASS, false);
        w.getBlockAt(0, Y + 4, 0).setType(Material.WATER, true);
    }

    private static void planter(World w, int cx, int cz, Random r) {
        Material[] plants = {Material.AZALEA, Material.FLOWERING_AZALEA, Material.ALLIUM, Material.CORNFLOWER, Material.WHITE_TULIP, Material.LILY_OF_THE_VALLEY};
        for (int x = -2; x <= 2; x++) for (int z = -2; z <= 2; z++) {
            boolean rim = Math.abs(x) == 2 || Math.abs(z) == 2;
            if (rim) {
                w.getBlockAt(cx + x, Y, cz + z).setType(Material.WHITE_CONCRETE, false);
                w.getBlockAt(cx + x, Y + 1, cz + z).setType(Material.SMOOTH_QUARTZ_SLAB, false);
            } else {
                w.getBlockAt(cx + x, Y, cz + z).setType(Material.GRASS_BLOCK, false);
                w.getBlockAt(cx + x, Y + 1, cz + z).setType(x == 0 && z == 0 ? Material.FLOWERING_AZALEA : plants[r.nextInt(plants.length)], false);
            }
        }
    }

    private static void modernBench(World w, int i) {
        BlockFace[] faces = {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST};
        BlockFace f = faces[i];
        int bx = -f.getModX() * 8, bz = -f.getModZ() * 8;
        BlockFace along = f == BlockFace.NORTH || f == BlockFace.SOUTH ? BlockFace.EAST : BlockFace.SOUTH;
        for (int k : new int[] {-4, -3, 3, 4}) {
            Block b = w.getBlockAt(bx + along.getModX() * k, Y + 1, bz + along.getModZ() * k);
            b.setType(Material.QUARTZ_STAIRS, false);
            if (b.getBlockData() instanceof Stairs st) {
                st.setFacing(f.getOppositeFace());
                st.setHalf(Bisected.Half.BOTTOM);
                b.setBlockData(st, false);
            }
        }
    }

    /** A clean arch over a path: white pillars, a glass beam and a light strip underneath. */
    private static void arch(World w, BlockFace f, int at) {
        BlockFace along = f == BlockFace.NORTH || f == BlockFace.SOUTH ? BlockFace.EAST : BlockFace.SOUTH;
        int cx = f.getModX() * at, cz = f.getModZ() * at;
        for (int k = -3; k <= 3; k++) {
            int x = cx + along.getModX() * k, z = cz + along.getModZ() * k;
            if (Math.abs(k) == 3) for (int y = Y + 1; y <= Y + 5; y++) w.getBlockAt(x, y, z).setType(y == Y + 5 ? Material.SMOOTH_QUARTZ : Material.WHITE_CONCRETE, false);
            else {
                w.getBlockAt(x, Y + 5, z).setType(Material.LIGHT_BLUE_STAINED_GLASS, false);
                w.getBlockAt(x, Y + 6, z).setType(Material.SMOOTH_QUARTZ_SLAB, false);
                if (k == 0) w.getBlockAt(x, Y + 4, z).setType(Material.END_ROD, false);
            }
        }
    }

    // ---------------------------------------------------------------- live parts (entities)

    /** Makes the floating title, game stands and leaderboards. Called on start and when the games change. */
    void refresh() {
        World w = plugin.lobby().world();
        if (w == null) return;
        // Keep the hub loaded so the floating text never disappears.
        for (int cx = -3; cx <= 2; cx++) for (int cz = -3; cz <= 2; cz++) w.addPluginChunkTicket(cx, cz, plugin);
        clear(w);

        title = text(w, new Location(w, 0.5, Y + 8.2, 0.5), "<gradient:#3fbf6f:#5b9cf0><bold>JACE SERVER</bold></gradient>\n<gray>Pick a game, or build your own map!", 3.0f);

        List<Game> games = plugin.games();
        List<String> ids = new ArrayList<>();
        for (Game g : games) ids.add(g.id());
        ids.add("mapmaker");
        int n = ids.size();
        // Spread around the ring, leaving a gap behind the spawn (south).
        double start = Math.toRadians(-90 - 135), span = Math.toRadians(270);
        for (int i = 0; i < n; i++) {
            double a = n == 1 ? Math.toRadians(-90) : start + span * i / (n - 1);
            double x = Math.cos(a) * RING, z = Math.sin(a) * RING;
            String id = ids.get(i);
            Game g = id.equals("mapmaker") ? null : plugin.game(id);
            pedestal(w, (int) Math.floor(x), (int) Math.floor(z), id);
            Location top = new Location(w, Math.floor(x) + 0.5, Y + 2, Math.floor(z) + 0.5);
            ItemStack icon = new ItemStack(g == null ? Material.BRICKS : g.icon());
            ItemDisplay d = w.spawn(top.clone().add(0, 0.9, 0), ItemDisplay.class, e -> {
                e.setItemStack(icon);
                e.setPersistent(false);
                e.setBillboard(Display.Billboard.FIXED);
                e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f()));
            });
            spawned.add(d);
            standIcon.put(id, d);
            TextDisplay t = text(w, top.clone().add(0, 2.2, 0), "", 1.0f);
            standText.put(id, t);
            Interaction click = w.spawn(top.clone().add(0, -1, 0), Interaction.class, e -> {
                e.setInteractionWidth(2.2f);
                e.setInteractionHeight(3.6f);
                e.setResponsive(true);
                e.setPersistent(false);
                e.getPersistentDataContainer().set(key, PersistentDataType.STRING, id);
            });
            spawned.add(click);
        }
        // Leaderboards in front of the spawn, on both sides.
        double[][] spots = {{-9.5, 7.5}, {10.5, 7.5}, {-14.5, -3.5}, {15.5, -3.5}};
        int b = 0;
        for (Game g : games) {
            if (b >= spots.length) break;
            if (g.leaderboard().isEmpty()) continue;
            TextDisplay t = text(w, new Location(w, spots[b][0], Y + 3.4, spots[b][1]), "", 1.0f);
            t.getPersistentDataContainer().set(key, PersistentDataType.STRING, "board:" + g.id());
            boards.add(t);
            b++;
        }
        layout = String.join(",", ids);
        update();
    }

    private void pedestal(World w, int x, int z, String id) {
        if (style().equals("modern")) {
            for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) {
                double d = Math.sqrt(dx * dx + dz * dz);
                if (d <= 2.3 && d > 1.5) w.getBlockAt(x + dx, Y, z + dz).setType(Material.LIGHT_BLUE_CONCRETE, false);
            }
            for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
                boolean corner = dx != 0 && dz != 0;
                w.getBlockAt(x + dx, Y + 1, z + dz).setType(corner ? Material.SMOOTH_QUARTZ_SLAB : Material.WHITE_CONCRETE, false);
            }
            w.getBlockAt(x, Y + 1, z).setType(Material.SEA_LANTERN, false);
            w.getBlockAt(x, Y + 2, z).setType(Material.LIGHT, false);
            return;
        }
        for (int dx = -1; dx <= 1; dx++) for (int dz = -1; dz <= 1; dz++) {
            boolean corner = dx != 0 && dz != 0;
            w.getBlockAt(x + dx, Y + 1, z + dz).setType(corner ? Material.POLISHED_BLACKSTONE_BRICK_SLAB : Material.POLISHED_BLACKSTONE_BRICKS, false);
        }
        w.getBlockAt(x, Y + 1, z).setType(Material.CHISELED_POLISHED_BLACKSTONE, false);
        w.getBlockAt(x, Y + 2, z).setType(Material.LIGHT, false);
    }

    private TextDisplay text(World w, Location at, String mini, float scale) {
        TextDisplay t = w.spawn(at, TextDisplay.class, e -> {
            e.text(Msg.parse(mini));
            e.setBillboard(Display.Billboard.CENTER);
            e.setPersistent(false);
            e.setShadowed(true);
            e.setBackgroundColor(Color.fromARGB(90, 0, 0, 0));
            e.setLineWidth(240);
            if (scale != 1f) e.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(), new Vector3f(scale, scale, scale), new AxisAngle4f()));
        });
        spawned.add(t);
        return t;
    }

    void clear(World w) {
        for (Entity e : spawned) e.remove();
        spawned.clear();
        standText.clear();
        standIcon.clear();
        boards.clear();
        // Leftovers from a crash (they aren't saved, but just in case).
        for (Entity e : w.getEntities()) {
            if ((e instanceof TextDisplay || e instanceof ItemDisplay || e instanceof Interaction) && Math.abs(e.getLocation().getX()) < 40
                    && Math.abs(e.getLocation().getZ()) < 40 && e.getLocation().getY() > Y - 2 && e.getLocation().getY() < Y + 14) e.remove();
        }
    }

    /** Every 10 ticks: spin the icons; every 2 seconds: new counts and leaderboards. */
    void tick() {
        if (standIcon.isEmpty() && title == null) return;
        ticks++;
        String now = String.join(",", plugin.games().stream().map(Game::id).toList()) + ",mapmaker";
        if (!now.equals(layout)) { refresh(); return; }
        float angle = (float) Math.toRadians((ticks * 9) % 360);
        for (ItemDisplay d : standIcon.values()) {
            if (!d.isValid()) continue;
            d.setInterpolationDelay(0);
            d.setInterpolationDuration(10);
            d.setTransformation(new Transformation(new Vector3f(), new AxisAngle4f(angle, 0, 1, 0), new Vector3f(1.3f, 1.3f, 1.3f), new AxisAngle4f()));
        }
        if (ticks % 4 == 0) update();
        if (title != null && title.isValid() && ticks % 2 == 0) {
            World w = title.getWorld();
            double a = ticks * 0.35;
            w.spawnParticle(Particle.END_ROD, 0.5 + Math.cos(a) * 3, Y + 6.5, 0.5 + Math.sin(a) * 3, 1, 0, 0, 0, 0);
            w.spawnParticle(Particle.SPLASH, 0.5, Y + 4.6, 0.5, 6, 0.4, 0.1, 0.4, 0);
        }
    }

    private void update() {
        for (Map.Entry<String, TextDisplay> en : standText.entrySet()) {
            TextDisplay t = en.getValue();
            if (!t.isValid()) continue;
            String id = en.getKey();
            if (id.equals("mapmaker")) {
                t.text(Msg.parse("<gold><bold>MAP MAKER</bold></gold>\n<gray>Build your own maps\n<gray>for any game.\n<yellow>Click to start!"));
                continue;
            }
            Game g = plugin.game(id);
            if (g == null) continue;
            int playing = g.playing();
            String maps = g.usesMaps() ? "\n<dark_gray>" + plugin.maps().verified(id).size() + " Jace Verified maps" : "";
            t.text(Msg.parse("<green><bold>" + g.name().toUpperCase() + "</bold></green>\n" + (playing > 0 ? "<white>" + playing + "</white> <gray>playing" : "<gray>Be the first to play!")
                    + maps + "\n<yellow>Right-click to play!\n<aqua>Punch: your stats"));
        }
        for (TextDisplay t : boards) {
            if (!t.isValid()) continue;
            String id = t.getPersistentDataContainer().get(key, PersistentDataType.STRING);
            Game g = id == null ? null : plugin.game(id.substring(6));
            if (g == null) continue;
            List<String> lines = g.leaderboard();
            StringBuilder sb = new StringBuilder();
            for (String l : lines) sb.append(sb.isEmpty() ? "" : "\n").append(l);
            t.text(Msg.parse(sb.toString()));
        }
    }

    // ---------------------------------------------------------------- clicking a stand

    @EventHandler
    public void onClick(PlayerInteractEntityEvent e) {
        if (!(e.getRightClicked() instanceof Interaction i)) return;
        String id = i.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;
        Player p = e.getPlayer();
        p.playSound(p.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.7f, 1.3f);
        if (id.equals("mapmaker")) { Menus.maker(p); return; }
        Game g = plugin.game(id);
        if (g == null) return;
        GameFlow.open(p, g);
    }

    @EventHandler
    public void onHit(io.papermc.paper.event.player.PrePlayerAttackEntityEvent e) {
        // Punching a stand: your stats for that game.
        if (!(e.getAttacked() instanceof Interaction i)) return;
        String id = i.getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        Player p = e.getPlayer();
        if (id.equals("mapmaker")) { Menus.maker(p); return; }
        Game g = plugin.game(id);
        if (g != null) GameFlow.stats(p, g);
    }

    void shutdown() {
        World w = Bukkit.getWorld(plugin.lobby().worldName());
        if (w != null) clear(w);
    }
}
