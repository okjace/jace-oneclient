package com.jace.bedwars;

import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Bed;
import org.bukkit.block.data.type.Leaves;

/**
 * Builds a ready-to-play Bedwars map (/bw makemap): a waiting platform in the sky, one island per team
 * (spawn, bed, generator, Item Shop, Team Upgrades), diamond islands between the bases and an emerald island in the middle.
 */
final class MapGen {
    private MapGen() { }

    /** A look for the whole map: what the islands are made of and what grows on them. */
    enum Theme {
        GARDEN("Garden", Material.GRASS_BLOCK, Material.DIRT, Material.STONE, Material.MOSSY_STONE_BRICKS, Material.OAK_LOG, Material.OAK_LEAVES,
                Material.LANTERN, Material.LIME_STAINED_GLASS, new Material[] {Material.POPPY, Material.DANDELION, Material.CORNFLOWER, Material.SHORT_GRASS}),
        FROST("Frost", Material.SNOW_BLOCK, Material.PACKED_ICE, Material.BLUE_ICE, Material.POLISHED_DIORITE, Material.SPRUCE_LOG, Material.SPRUCE_LEAVES,
                Material.SOUL_LANTERN, Material.LIGHT_BLUE_STAINED_GLASS, new Material[] {Material.SNOW, Material.SNOW, Material.SWEET_BERRY_BUSH}),
        DUNES("Dunes", Material.SAND, Material.SANDSTONE, Material.SMOOTH_SANDSTONE, Material.CUT_SANDSTONE, Material.STRIPPED_JUNGLE_LOG, Material.JUNGLE_LEAVES,
                Material.LANTERN, Material.ORANGE_STAINED_GLASS, new Material[] {Material.DEAD_BUSH, Material.DEAD_BUSH, Material.SHORT_DRY_GRASS}),
        EMBER("Ember", Material.CRIMSON_NYLIUM, Material.NETHERRACK, Material.BLACKSTONE, Material.POLISHED_BLACKSTONE_BRICKS, Material.CRIMSON_STEM, Material.NETHER_WART_BLOCK,
                Material.SOUL_LANTERN, Material.RED_STAINED_GLASS, new Material[] {Material.CRIMSON_ROOTS, Material.CRIMSON_FUNGUS, Material.WEEPING_VINES}),
        BLOSSOM("Blossom", Material.GRASS_BLOCK, Material.DIRT, Material.CALCITE, Material.QUARTZ_BRICKS, Material.CHERRY_LOG, Material.CHERRY_LEAVES,
                Material.LANTERN, Material.PINK_STAINED_GLASS, new Material[] {Material.PINK_PETALS, Material.PINK_PETALS, Material.ALLIUM, Material.PINK_TULIP}),
        VOID("Void", Material.END_STONE_BRICKS, Material.END_STONE, Material.OBSIDIAN, Material.PURPUR_BLOCK, Material.PURPUR_PILLAR, Material.AMETHYST_BLOCK,
                Material.END_ROD, Material.PURPLE_STAINED_GLASS, new Material[] {Material.CHORUS_FLOWER, Material.AMETHYST_CLUSTER}),
        SKYLINE("Skyline", Material.WHITE_CONCRETE, Material.LIGHT_GRAY_CONCRETE, Material.SMOOTH_STONE, Material.LIGHT_BLUE_CONCRETE, Material.QUARTZ_PILLAR,
                Material.LIGHT_BLUE_STAINED_GLASS, Material.SEA_LANTERN, Material.LIGHT_BLUE_STAINED_GLASS, new Material[] {Material.WHITE_CARPET, Material.LIGHT_GRAY_CARPET}),
        NEON("Neon", Material.BLACK_CONCRETE, Material.GRAY_CONCRETE, Material.POLISHED_BLACKSTONE, Material.CYAN_CONCRETE, Material.POLISHED_BLACKSTONE_BRICK_WALL,
                Material.MAGENTA_STAINED_GLASS, Material.SEA_LANTERN, Material.CYAN_STAINED_GLASS, new Material[] {Material.AMETHYST_CLUSTER, Material.MAGENTA_CARPET});

        final String nice;
        final Material top, soil, rock, accent, log, leaves, light, glass;
        final Material[] plants;

        Theme(String nice, Material top, Material soil, Material rock, Material accent, Material log, Material leaves, Material light, Material glass, Material[] plants) {
            this.nice = nice;
            this.top = top;
            this.soil = soil;
            this.rock = rock;
            this.accent = accent;
            this.log = log;
            this.leaves = leaves;
            this.light = light;
            this.glass = glass;
            this.plants = plants;
        }

        /** A second ground block mixed into the top in patches, so floors aren't one flat color. */
        Material detail() {
            return switch (this) {
                case GARDEN, BLOSSOM -> Material.MOSS_BLOCK;
                case FROST -> Material.PACKED_ICE;
                case DUNES -> Material.SMOOTH_SANDSTONE;
                case EMBER -> Material.WARPED_NYLIUM;
                case VOID -> Material.END_STONE;
                case SKYLINE -> Material.SMOOTH_QUARTZ;
                case NEON -> Material.GRAY_CONCRETE;
            };
        }

        /** What the bottom of islands is made of, mixed with the rock. */
        Material deep() {
            return switch (this) {
                case GARDEN -> Material.ANDESITE;
                case BLOSSOM -> Material.DIORITE;
                case FROST -> Material.SNOW_BLOCK;
                case DUNES -> Material.TERRACOTTA;
                case EMBER -> Material.BASALT;
                case VOID -> Material.PURPUR_BLOCK;
                case SKYLINE -> Material.LIGHT_GRAY_CONCRETE;
                case NEON -> Material.BLACKSTONE;
            };
        }

        static Theme parse(String s) {
            for (Theme t : values()) if (t.name().equalsIgnoreCase(s) || t.nice.equalsIgnoreCase(s)) return t;
            return null;
        }
    }

    private static Theme theme = Theme.GARDEN;
    private static Random rnd = new Random();

    static GameMap make(BedwarsGame game, String name, int teamCount, int teamSize, UUID author, String authorName) {
        return make(game, name, teamCount, teamSize, Theme.values()[new Random().nextInt(Theme.values().length)], author, authorName);
    }

    static GameMap make(BedwarsGame game, String name, int teamCount, int teamSize, Theme th, UUID author, String authorName) {
        theme = th;
        rnd = new Random();
        GameMap map = JaceWorlds.get().maps().create(game, name, author, authorName);
        World w = map.world();
        var d = map.data();
        List<Team> teams = new ArrayList<>(List.of(Team.values()).subList(0, teamCount));
        double radius = teamCount <= 4 ? 44 : 58;
        int y = 64;   // the floor everyone stands on

        // Middle: emerald island.
        island(w, 0, 0, 10, y, theme.top, theme.rock, 0.1);
        ring(w, 0, 0, 5, y, theme.accent);
        ring(w, 0, 0, 3, y, theme.accent);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i + Math.PI / 4;
            pillar(w, (int) Math.round(Math.cos(a) * 6), (int) Math.round(Math.sin(a) * 6), y, 4);
        }
        scatter(w, 0, 0, 8, y, 6, 4);
        List<String> emeralds = new ArrayList<>();
        for (int x : new int[] {-2, 2}) {
            Block g = w.getBlockAt(x, y - 1, 0);
            g.setType(Material.EMERALD_BLOCK, false);
            emeralds.add(Loc.block(g));
        }
        d.set("emerald", emeralds);
        gazebo(w, y);

        // Diamond islands between the bases.
        List<String> diamonds = new ArrayList<>();
        for (int i = 0; i < teamCount; i++) {
            double a = 2 * Math.PI * (i + 0.5) / teamCount;
            int cx = (int) Math.round(Math.cos(a) * radius * 0.62), cz = (int) Math.round(Math.sin(a) * radius * 0.62);
            island(w, cx, cz, 5, y, theme.top, theme.rock, 0.12);
            ring(w, cx, cz, 2, y, theme.accent);
            pillar(w, cx + (cx > 0 ? 3 : -3), cz, y, 2);
            scatter(w, cx, cz, 4, y, 3, 2);
            Block g = w.getBlockAt(cx, y - 1, cz);
            g.setType(Material.DIAMOND_BLOCK, false);
            diamonds.add(Loc.block(g));
        }
        d.set("diamond", diamonds);

        // Team islands.
        List<String> shops = new ArrayList<>(), upgrades = new ArrayList<>();
        for (int i = 0; i < teamCount; i++) {
            Team t = teams.get(i);
            double a = 2 * Math.PI * i / teamCount;
            int cx = (int) Math.round(Math.cos(a) * radius), cz = (int) Math.round(Math.sin(a) * radius);
            Material floor = Material.valueOf(t.wool.name().replace("_WOOL", "_CONCRETE"));
            island(w, cx, cz, 9, y, theme.top, theme.rock, 0.08);
            // The team's own floor in the middle of the island, with a terracotta edge.
            for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) {
                double dd = Math.sqrt(x * x + z * z);
                if (dd <= 5.4) w.getBlockAt(cx + x, y - 1, cz + z).setType(floor, false);
                else if (dd <= 6.4) w.getBlockAt(cx + x, y - 1, cz + z).setType(Material.valueOf(t.wool.name().replace("_WOOL", "_TERRACOTTA")), false);
            }

            // Toward the middle (snapped to N/E/S/W so the bed and the layout line up).
            BlockFace in = cardinal(-Math.cos(a), -Math.sin(a));
            BlockFace side = rightOf(in);
            String base = "teams." + t.key() + ".";

            Location spawn = new Location(w, cx + 0.5, y, cz + 0.5);
            spawn.setYaw(yaw(in));
            d.set(base + "spawn", Loc.spot(spawn));

            Block foot = w.getBlockAt(cx + in.getModX() * 3, y, cz + in.getModZ() * 3);
            Block head = foot.getRelative(in);
            bed(foot, head, t.bed, in);
            d.set(base + "bed", Loc.block(foot));

            Block gen = w.getBlockAt(cx - in.getModX() * 4, y - 1, cz - in.getModZ() * 4);
            gen.setType(Material.IRON_BLOCK, false);
            d.set(base + "gen", Loc.block(gen));

            Location shop = new Location(w, cx + side.getModX() * 5 + 0.5, y, cz + side.getModZ() * 5 + 0.5);
            shop.setYaw(yaw(side.getOppositeFace()));
            shops.add(Loc.spot(shop));
            Location up = new Location(w, cx - side.getModX() * 5 + 0.5, y, cz - side.getModZ() * 5 + 0.5);
            up.setYaw(yaw(side));
            upgrades.add(Loc.spot(up));

            // Decoration away from the bed, generator and shops: two trees at the back corners, lights and plants.
            for (int sgn : new int[] {-1, 1}) {
                int tx = cx + (-in.getModX() + side.getModX() * sgn) * 5, tz = cz + (-in.getModZ() + side.getModZ() * sgn) * 5;
                tree(w, tx, y, tz);
                int lx = cx + (in.getModX() + side.getModX() * sgn) * 5, lz = cz + (in.getModZ() + side.getModZ() * sgn) * 5;
                pillar(w, lx, lz, y, 2);
            }
            scatter(w, cx, cz, 8, y, 8, 6);
            // A glass ring around the generator in the team's color.
            Material glass = Material.valueOf(t.wool.name().replace("_WOOL", "_STAINED_GLASS_PANE"));
            for (int gx = -1; gx <= 1; gx++) for (int gz = -1; gz <= 1; gz++) {
                if (gx == 0 && gz == 0) continue;
                if (gx * in.getModX() + gz * in.getModZ() > 0) continue;   // open toward the spawn
                w.getBlockAt(gen.getX() + gx, y, gen.getZ() + gz).setType(glass, true);
            }
            canopy(w, cx, cz, y, in, side, t);
            gate(w, cx, cz, y, in, side, t);
        }
        d.set("shops", shops);
        d.set("upgrades", upgrades);
        d.set("team-size", teamSize);

        // Waiting platform high above the middle, with a little glass wall.
        int wy = y + 36;
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) {
            double r = Math.sqrt(x * x + z * z);
            if (r <= 7.4) w.getBlockAt(x, wy - 1, z).setType(r <= 2.5 ? theme.accent : (x + z) % 2 == 0 ? theme.glass : Material.WHITE_STAINED_GLASS, false);
            if (r > 6.5 && r <= 7.4) w.getBlockAt(x, wy, z).setType(Material.GLASS_PANE, true);
        }
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i + Math.PI / 4;
            int x = (int) Math.round(Math.cos(a) * 5), z = (int) Math.round(Math.sin(a) * 5);
            w.getBlockAt(x, wy, z).setType(theme.accent, false);
            w.getBlockAt(x, wy + 1, z).setType(theme.light, false);
        }
        // A few small floating rocks around the map, so it doesn't look empty.
        for (int i = 0; i < teamCount * 2; i++) {
            double a = rnd.nextDouble() * Math.PI * 2, r = radius * (0.3 + rnd.nextDouble() * 0.9);
            int rx = (int) Math.round(Math.cos(a) * r), rz = (int) Math.round(Math.sin(a) * r);
            int ry = y - 14 - rnd.nextInt(14);
            if (!w.getBlockAt(rx, y - 1, rz).isEmpty()) continue;
            island(w, rx, rz, 2 + rnd.nextInt(2), ry, theme.top, theme.rock, 0.25);
        }
        map.data().set("theme", theme.nice);
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }

    /**
     * A floating island: the top at y-1 with a slightly wobbly edge (wobble = how uneven, 0.1 = a little),
     * a layer of soil, then rock hanging down to a rough point, with a few longer hanging tips.
     */
    private static void island(World w, int cx, int cz, int r, int y, Material top, Material under, double wobble) {
        double p1 = rnd.nextDouble() * 6.3, p2 = rnd.nextDouble() * 6.3, p3 = rnd.nextDouble() * 6.3;
        int reach = (int) Math.ceil(r * (1 + wobble * 1.6)) + 1;
        for (int x = -reach; x <= reach; x++) for (int z = -reach; z <= reach; z++) {
            double a = Math.atan2(z, x);
            double edge = r * (1 + wobble * (Math.sin(3 * a + p1) * 0.6 + Math.sin(5 * a + p2) * 0.4 + Math.sin(2 * a + p3) * 0.3));
            double d = Math.sqrt(x * x + z * z);
            if (d > edge + 0.35) continue;
            double inside = 1 - d / (edge + 0.35);                    // 1 in the middle, 0 at the edge
            int depth = 1 + (int) Math.round(Math.pow(inside, 0.75) * r * 1.35 + rnd.nextDouble() * 1.6);
            if (inside > 0.25 && rnd.nextInt(18) == 0) depth += 2 + rnd.nextInt(4);   // hanging tips
            for (int dy = 0; dy < depth; dy++) {
                Material m;
                if (dy == 0) m = (patch(cx + x, cz + z) && top == theme.top) ? theme.detail() : top;
                else if (dy <= 2 && d < edge - 0.5) m = theme.soil;
                else if (dy <= 1) m = theme.soil;
                else {
                    double f = (double) dy / depth;
                    m = f > 0.55 && rnd.nextInt(3) > 0 ? theme.deep() : under;
                    if (rnd.nextInt(16) == 0) m = rnd.nextBoolean() ? Material.IRON_ORE : Material.COAL_ORE;
                }
                w.getBlockAt(cx + x, y - 1 - dy, cz + z).setType(m, false);
            }
        }
    }

    /** Patches of the theme's second ground block (same pattern every time for a spot, so it looks like blobs, not noise). */
    private static boolean patch(int x, int z) {
        double v = Math.sin(x * 0.55 + z * 0.21) + Math.sin(z * 0.47 - x * 0.18) + Math.sin((x + z) * 0.31);
        return v > 1.35;
    }

    /** A roofed gazebo over the emerald island, its corners on the 4 light posts. */
    private static void gazebo(World w, int y) {
        int h = 5;
        for (int x = -7; x <= 7; x++) for (int z = -7; z <= 7; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d >= 4.6 && d <= 7.2) w.getBlockAt(x, y + h, z).setType(d > 6.4 ? theme.accent : theme.glass, false);
            if (d < 4.6 && d >= 3.6) w.getBlockAt(x, y + h + 1, z).setType(theme.accent, false);
        }
        w.getBlockAt(0, y + h + 1, 0).setType(theme.light == Material.END_ROD ? Material.END_ROD : theme.accent, false);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i + Math.PI / 4;
            int x = (int) Math.round(Math.cos(a) * 6), z = (int) Math.round(Math.sin(a) * 6);
            for (int yy = y; yy < y + h; yy++) w.getBlockAt(x, yy, z).setType(yy == y ? theme.accent : theme.log, false);
            Block lamp = w.getBlockAt(x, y + h - 1, z).getRelative(x > 0 ? BlockFace.WEST : BlockFace.EAST);
            if (lamp.isEmpty()) hang(lamp);
        }
    }

    /** A team-colored canopy over the bed: 4 posts and a wool roof with an accent rim (high enough for bed defenses). */
    private static void canopy(World w, int cx, int cz, int y, BlockFace in, BlockFace side, Team t) {
        int h = 5;
        Material roof = t.wool, posts = theme.log;
        for (int a = 1; a <= 6; a++) for (int b = -3; b <= 3; b++) {
            int x = cx + in.getModX() * a + side.getModX() * b, z = cz + in.getModZ() * a + side.getModZ() * b;
            boolean rim = a == 1 || a == 6 || Math.abs(b) == 3;
            w.getBlockAt(x, y + h, z).setType(rim ? theme.accent : roof, false);
            if (!rim && Math.abs(b) <= 1) w.getBlockAt(x, y + h + 1, z).setType(roof, false);
            if ((a == 1 || a == 6) && Math.abs(b) == 3) {
                for (int yy = y; yy < y + h; yy++) {
                    Block post = w.getBlockAt(x, yy, z);
                    if (post.isEmpty() || yy == y) post.setType(posts, false);
                }
            }
        }
        hang(w.getBlockAt(cx + in.getModX() * 2, y + h - 1, cz + in.getModZ() * 2));
    }

    /** An arch at the back of the base, behind the generator, with team glass. */
    private static void gate(World w, int cx, int cz, int y, BlockFace in, BlockFace side, Team t) {
        int back = 7;
        Material glass = Material.valueOf(t.wool.name().replace("_WOOL", "_STAINED_GLASS"));
        for (int b = -3; b <= 3; b++) {
            int x = cx - in.getModX() * back + side.getModX() * b, z = cz - in.getModZ() * back + side.getModZ() * b;
            if (w.getBlockAt(x, y - 1, z).isEmpty()) continue;
            int hgt = Math.abs(b) == 3 ? 4 : Math.abs(b) == 2 ? 4 : 5;
            for (int yy = y; yy < y + hgt; yy++) {
                boolean edge = Math.abs(b) == 3 || yy == y + hgt - 1 || yy == y;
                if (!edge && Math.abs(b) <= 1 && yy < y + 3) continue;     // the doorway
                w.getBlockAt(x, yy, z).setType(edge ? theme.accent : glass, false);
            }
        }
    }

    /** A hanging light under a block. */
    private static void hang(Block b) {
        if (theme.light == Material.END_ROD) { b.setType(Material.END_ROD, false); return; }
        b.setType(theme.light, false);
        if (b.getBlockData() instanceof org.bukkit.block.data.type.Lantern l) { l.setHanging(true); b.setBlockData(l, false); }
    }

    /** A post with a light on top. */
    private static void pillar(World w, int x, int z, int y, int h) {
        if (w.getBlockAt(x, y - 1, z).isEmpty()) return;
        for (int i = 0; i < h; i++) w.getBlockAt(x, y + i, z).setType(i == 0 ? theme.accent : theme.log, false);
        w.getBlockAt(x, y + h, z).setType(theme.light, false);
    }

    /** A small round tree. */
    private static void tree(World w, int x, int y, int z) {
        if (w.getBlockAt(x, y - 1, z).isEmpty()) return;
        int h = 3 + rnd.nextInt(2);
        for (int i = 0; i < h; i++) w.getBlockAt(x, y + i, z).setType(theme.log, false);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 1; dy++) {
            if (dx * dx + dz * dz + dy * dy * 2 > 5 || (dx == 0 && dz == 0 && dy < 1)) continue;
            Block b = w.getBlockAt(x + dx, y + h + dy, z + dz);
            if (!b.isEmpty()) continue;
            b.setType(theme.leaves, false);
            if (b.getBlockData() instanceof Leaves l) { l.setPersistent(true); b.setBlockData(l, false); }
        }
    }

    /** Plants on free floor blocks. */
    private static void scatter(World w, int cx, int cz, int r, int y, int count, int keepOut) {
        for (int i = 0; i < count * 4 && count > 0; i++) {
            int x = cx + rnd.nextInt(r * 2 + 1) - r, z = cz + rnd.nextInt(r * 2 + 1) - r;
            if (Math.abs(x - cx) < keepOut && Math.abs(z - cz) < keepOut) continue;
            Block floor = w.getBlockAt(x, y - 1, z), at = floor.getRelative(BlockFace.UP);
            if (floor.getType() != theme.top || !at.isEmpty()) continue;
            Material plant = theme.plants[rnd.nextInt(theme.plants.length)];
            if (plant == Material.WEEPING_VINES) continue;
            try { at.setType(plant, true); } catch (Exception ignore) { at.setType(Material.AIR, false); }
            if (!at.getType().isAir() && !at.canPlace(at.getBlockData())) at.setType(Material.AIR, false);
            count--;
        }
    }

    /** A decorative ring in the floor. */
    private static void ring(World w, int cx, int cz, int r, int y, Material m) {
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d > r - 0.6 && d <= r + 0.4) w.getBlockAt(cx + x, y - 1, cz + z).setType(m, false);
        }
    }

    private static void bed(Block foot, Block head, Material bed, BlockFace facing) {
        Bed f = (Bed) bed.createBlockData();
        f.setFacing(facing);
        f.setPart(Bed.Part.FOOT);
        Bed h = (Bed) bed.createBlockData();
        h.setFacing(facing);
        h.setPart(Bed.Part.HEAD);
        foot.setBlockData(f, false);
        head.setBlockData(h, false);
    }

    private static BlockFace cardinal(double dx, double dz) {
        if (Math.abs(dx) >= Math.abs(dz)) return dx > 0 ? BlockFace.EAST : BlockFace.WEST;
        return dz > 0 ? BlockFace.SOUTH : BlockFace.NORTH;
    }

    private static BlockFace rightOf(BlockFace f) {
        return switch (f) {
            case NORTH -> BlockFace.EAST;
            case EAST -> BlockFace.SOUTH;
            case SOUTH -> BlockFace.WEST;
            default -> BlockFace.NORTH;
        };
    }

    /** Minecraft yaw for looking toward a block face (south = 0, west = 90, north = 180, east = -90). */
    private static float yaw(BlockFace f) {
        return switch (f) {
            case SOUTH -> 0;
            case WEST -> 90;
            case NORTH -> 180;
            default -> -90;
        };
    }
}
