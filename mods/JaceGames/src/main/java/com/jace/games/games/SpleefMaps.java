package com.jace.games.games;

import com.jace.games.Build;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import org.bukkit.Material;
import org.bukkit.World;

/**
 * Map makers for Spleef and TNT Run. Every floor has its own shape; lower floors always reach at least as far as the
 * floors above them, so anyone who falls lands on a floor (never on a wall or ledge).
 */
final class SpleefMaps {
    private SpleefMaps() { }

    // ---------------------------------------------------------------- shapes

    static final String[] SHAPES = {"circle", "rounded square", "hexagon", "flower", "cross", "ring"};

    /** Whether (x, z) is inside a shape of "radius" r around 0,0. */
    static boolean in(int shape, int x, int z, int r) {
        double d2 = x * x + z * z;
        double ax = Math.abs(x), az = Math.abs(z);
        switch (shape) {
            case 0: return d2 <= r * r + 0.5;
            case 1: {
                int c = Math.max(3, r / 3);
                if (ax > r || az > r) return false;
                if (ax > r - c && az > r - c) { double ex = ax - (r - c), ez = az - (r - c); return ex * ex + ez * ez <= c * c + 0.5; }
                return true;
            }
            case 2: return az <= r * 0.866 + 0.3 && 1.732 * ax + az <= 1.732 * r + 0.3;
            case 3: {
                double a = Math.atan2(z, x), rr = r * (0.82 + 0.18 * Math.cos(6 * a));
                return d2 <= rr * rr + 0.5;
            }
            case 4: return d2 <= r * r + 0.5 && (ax <= r / 2.4 || az <= r / 2.4);
            case 5: return d2 <= r * r + 0.5 && d2 >= (r * 0.33) * (r * 0.33);
            default: return d2 <= r * r + 0.5;
        }
    }

    /** One floor's footprint: its shape, plus everything the floors above it cover. */
    private static boolean[][] footprint(int shape, int r, boolean[][] above, int size) {
        boolean[][] f = new boolean[size * 2 + 1][size * 2 + 1];
        for (int x = -size; x <= size; x++) for (int z = -size; z <= size; z++)
            f[x + size][z + size] = in(shape, x, z, r) || (above != null && above[x + size][z + size]);
        return f;
    }

    private static boolean at(boolean[][] f, int x, int z, int size) {
        return x >= -size && x <= size && z >= -size && z <= size && f[x + size][z + size];
    }

    /** Walls just outside a floor's edge: a visible rim (top floor only) and 3 blocks of barrier. */
    private static void walls(World w, boolean[][] f, int size, int y, Material rim, boolean showRim) {
        for (int x = -size - 1; x <= size + 1; x++) for (int z = -size - 1; z <= size + 1; z++) {
            if (at(f, x, z, size)) continue;
            if (!(at(f, x + 1, z, size) || at(f, x - 1, z, size) || at(f, x, z + 1, size) || at(f, x, z - 1, size)
                    || at(f, x + 1, z + 1, size) || at(f, x - 1, z - 1, size) || at(f, x - 1, z + 1, size) || at(f, x + 1, z - 1, size))) continue;
            if (showRim) Build.set(w, x, y, z, rim);
            for (int dy = 1; dy <= 3; dy++) Build.set(w, x, y + dy, z, Material.BARRIER);
        }
    }

    record Made(int top, int lowest, List<Material> floor, String shapes) { }

    // ---------------------------------------------------------------- Spleef: a stadium

    record SpleefTheme(String name, Material floor, Material accent, Material rim, Material wall, Material seat, Material light) { }

    static final SpleefTheme[] SPLEEF_THEMES = {
            new SpleefTheme("Snowy", Material.SNOW_BLOCK, Material.CLAY, Material.PACKED_ICE, Material.BLUE_ICE, Material.LIGHT_BLUE_CONCRETE, Material.SEA_LANTERN),
            new SpleefTheme("Garden", Material.GRASS_BLOCK, Material.PODZOL, Material.MOSSY_STONE_BRICKS, Material.STONE_BRICKS, Material.LIME_CONCRETE, Material.VERDANT_FROGLIGHT),
            new SpleefTheme("Nether", Material.SOUL_SOIL, Material.COARSE_DIRT, Material.POLISHED_BLACKSTONE_BRICKS, Material.BLACKSTONE, Material.RED_NETHER_BRICKS, Material.SHROOMLIGHT),
            new SpleefTheme("Swamp", Material.MUD, Material.ROOTED_DIRT, Material.MANGROVE_PLANKS, Material.MUD_BRICKS, Material.GREEN_CONCRETE, Material.OCHRE_FROGLIGHT),
            new SpleefTheme("Candy", Material.SNOW_BLOCK, Material.MYCELIUM, Material.PINK_CONCRETE, Material.WHITE_CONCRETE, Material.MAGENTA_CONCRETE, Material.PEARLESCENT_FROGLIGHT),
    };

    static Made spleef(World w, int r, SpleefTheme th, Random rnd) {
        int top = 90, gap = 7, layers = 3, size = r + 6;
        int[] topShapes = {0, 1, 2, 3};
        int[] shapes = {topShapes[rnd.nextInt(topShapes.length)], 4 + rnd.nextInt(2), rnd.nextInt(4)};
        if (shapes[2] == shapes[0]) shapes[2] = (shapes[0] + 1) % 4;
        boolean[][] above = null;
        int pattern = rnd.nextInt(3);
        StringBuilder names = new StringBuilder();
        for (int i = 0; i < layers; i++) {
            int y = top - i * gap, lr = r + i * 2;
            boolean[][] f = footprint(shapes[i], lr, above, size);
            for (int x = -size; x <= size; x++) for (int z = -size; z <= size; z++) {
                if (!at(f, x, z, size)) continue;
                boolean accent = switch (pattern) {
                    case 0 -> ((int) Math.sqrt(x * x + z * z)) % 6 == 0;              // rings
                    case 1 -> (Math.floorDiv(x, 3) + Math.floorDiv(z, 3)) % 2 == 0 && (x + z) % 2 == 0;   // speckled checks
                    default -> Math.abs(x) == Math.abs(z) || x == 0 || z == 0;        // star lines
                };
                Build.set(w, x, y, z, accent ? th.accent : th.floor);
            }
            walls(w, f, size, y, th.rim, i == 0);
            above = f;
            names.append(i == 0 ? "" : ", ").append(SHAPES[shapes[i]]);
        }
        int lowest = top - (layers - 1) * gap;
        // Lava pit under the bottom floor.
        Build.disc(w, 0, lowest - 6, 0, size + 2, Material.LAVA);
        Build.disc(w, 0, lowest - 7, 0, size + 2, Material.MAGMA_BLOCK);
        // The stadium: a round wall from the lava up past the top floor, with light windows, and seats on top.
        int R = size + 3;
        for (int y = lowest - 7; y <= top + 2; y++) ring(w, R, y, (y - lowest) % 5 == 0 ? th.light : th.wall);
        for (int k = 0; k < 6; k++) {   // bleachers: step outward and up
            int y = top + 3 + k;
            ring(w, R + k, y, k % 2 == 0 ? th.seat : th.wall);
            ring(w, R + k, y - 1, th.wall);
        }
        // Light posts on the top rim.
        for (int k = 0; k < 8; k++) {
            double a = Math.PI / 4 * k + Math.PI / 8;
            int x = (int) Math.round(Math.cos(a) * (R + 6)), z = (int) Math.round(Math.sin(a) * (R + 6));
            Build.post(w, x, top + 9, z, th.wall, th.light, 3);
        }
        return new Made(top, lowest, List.of(th.floor, th.accent), names.toString());
    }

    private static void ring(World w, int R, int y, Material m) {
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            double d = Math.sqrt(x * x + z * z);
            if (d <= R + 0.5 && d > R - 0.5) Build.set(w, x, y, z, m);
        }
    }

    // ---------------------------------------------------------------- TNT Run: colorful floors over TNT

    record RunTheme(String name, Material[] colors, Material pillar, Material light) { }

    static final RunTheme[] RUN_THEMES = {
            new RunTheme("Rainbow", new Material[]{Material.RED_CONCRETE_POWDER, Material.ORANGE_CONCRETE_POWDER, Material.YELLOW_CONCRETE_POWDER,
                    Material.LIME_CONCRETE_POWDER, Material.LIGHT_BLUE_CONCRETE_POWDER, Material.PURPLE_CONCRETE_POWDER}, Material.WHITE_CONCRETE, Material.SEA_LANTERN),
            new RunTheme("Desert", new Material[]{Material.SAND, Material.RED_SAND, Material.SUSPICIOUS_SAND}, Material.CUT_SANDSTONE, Material.OCHRE_FROGLIGHT),
            new RunTheme("Ocean", new Material[]{Material.LIGHT_BLUE_CONCRETE_POWDER, Material.CYAN_CONCRETE_POWDER, Material.BLUE_CONCRETE_POWDER, Material.WHITE_CONCRETE_POWDER},
                    Material.PRISMARINE_BRICKS, Material.SEA_LANTERN),
            new RunTheme("Volcano", new Material[]{Material.GRAVEL, Material.RED_CONCRETE_POWDER, Material.ORANGE_CONCRETE_POWDER, Material.BLACK_CONCRETE_POWDER},
                    Material.BLACKSTONE, Material.SHROOMLIGHT),
            new RunTheme("Candy", new Material[]{Material.PINK_CONCRETE_POWDER, Material.MAGENTA_CONCRETE_POWDER, Material.WHITE_CONCRETE_POWDER, Material.LIGHT_BLUE_CONCRETE_POWDER},
                    Material.QUARTZ_PILLAR, Material.PEARLESCENT_FROGLIGHT),
    };

    static Made tntRun(World w, int r, RunTheme th, Random rnd) {
        int top = 90, gap = 6, layers = 4, size = r + 8;
        int[] shapes = {rnd.nextInt(4), rnd.nextInt(6), rnd.nextInt(6), rnd.nextInt(4)};
        boolean[][] above = null;
        StringBuilder names = new StringBuilder();
        Material[] c = th.colors;
        for (int i = 0; i < layers; i++) {
            int y = top - i * gap, lr = r + i * 2;
            boolean[][] f = footprint(shapes[i], lr, above, size);
            int pattern = (i + rnd.nextInt(4)) % 4;
            for (int x = -size; x <= size; x++) for (int z = -size; z <= size; z++) {
                if (!at(f, x, z, size)) continue;
                double d = Math.sqrt(x * x + z * z), a = Math.atan2(z, x);
                int k = switch (pattern) {
                    case 0 -> (int) (d / 3);                                            // rings
                    case 1 -> Math.floorDiv(x + z, 4);                                  // diagonal stripes
                    case 2 -> Math.floorDiv(x, 4) + Math.floorDiv(z, 4);                // checks
                    default -> (int) ((a + Math.PI) / (Math.PI * 2) * 8 + d / 4);       // spiral
                };
                Build.set(w, x, y, z, c[Math.floorMod(k, c.length)]);
                Build.set(w, x, y - 1, z, Material.TNT);
            }
            walls(w, f, size, y, th.pillar, false);
            above = f;
            names.append(i == 0 ? "" : ", ").append(SHAPES[shapes[i]]);
        }
        int lowest = top - (layers - 1) * gap;
        // Pillars of TNT and stone around the outside, lit on top.
        int R = size + 4;
        for (int k = 0; k < 12; k++) {
            double a = Math.PI / 6 * k;
            int x = (int) Math.round(Math.cos(a) * R), z = (int) Math.round(Math.sin(a) * R);
            for (int y = lowest - 8; y <= top + 4; y++) Build.set(w, x, y, z, (y / 3) % 2 == 0 ? Material.TNT : th.pillar);
            Build.set(w, x, top + 5, z, th.light);
        }
        List<Material> floor = new ArrayList<>(List.of(c));
        return new Made(top, lowest, floor, names.toString());
    }
}
