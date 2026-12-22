package com.jace.games;

import java.util.Random;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Leaves;

/** Small building helpers for the map makers. */
public final class Build {
    private Build() { }

    public static void set(World w, int x, int y, int z, Material m) {
        w.getBlockAt(x, y, z).setType(m, false);
    }

    /** A round island: top at y, narrowing underneath. */
    public static void island(World w, int cx, int cz, int r, int y, Material top, Material soil, Material rock, Random rnd) {
        for (int depth = 0; depth <= r + 2; depth++) {
            double rr = r - depth * 1.1 + (rnd.nextDouble() - 0.5) * 0.6;
            if (rr < 0.7) break;
            for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
                if (x * x + z * z > rr * rr + 0.5) continue;
                Material m = depth == 0 ? top : depth <= 2 ? soil : rock;
                w.getBlockAt(cx + x, y - depth, cz + z).setType(m, false);
            }
        }
    }

    /** A filled disc. */
    public static void disc(World w, int cx, int y, int cz, double r, Material m) {
        int ri = (int) Math.ceil(r);
        for (int x = -ri; x <= ri; x++) for (int z = -ri; z <= ri; z++)
            if (x * x + z * z <= r * r + 0.5) w.getBlockAt(cx + x, y, cz + z).setType(m, false);
    }

    /** A filled box. */
    public static void box(World w, int x1, int y1, int z1, int x2, int y2, int z2, Material m) {
        for (int x = Math.min(x1, x2); x <= Math.max(x1, x2); x++)
            for (int y = Math.min(y1, y2); y <= Math.max(y1, y2); y++)
                for (int z = Math.min(z1, z2); z <= Math.max(z1, z2); z++) w.getBlockAt(x, y, z).setType(m, false);
    }

    public static void tree(World w, int x, int y, int z, Material log, Material leaves, Random rnd) {
        int h = 3 + rnd.nextInt(2);
        for (int i = 0; i < h; i++) w.getBlockAt(x, y + i, z).setType(log, false);
        for (int dx = -2; dx <= 2; dx++) for (int dz = -2; dz <= 2; dz++) for (int dy = -1; dy <= 1; dy++) {
            if (dx * dx + dz * dz + dy * dy * 2 > 5 || (dx == 0 && dz == 0 && dy < 1)) continue;
            Block b = w.getBlockAt(x + dx, y + h + dy, z + dz);
            if (!b.isEmpty()) continue;
            b.setType(leaves, false);
            if (b.getBlockData() instanceof Leaves l) { l.setPersistent(true); b.setBlockData(l, false); }
        }
    }

    public static void post(World w, int x, int y, int z, Material post, Material light, int h) {
        for (int i = 0; i < h; i++) w.getBlockAt(x, y + i, z).setType(post, true);
        w.getBlockAt(x, y + h, z).setType(light, false);
    }

    /** Clears the starter platform Jace Worlds puts in new maps. */
    public static void clearStarter(World w) {
        for (int x = -3; x <= 3; x++) for (int z = -3; z <= 3; z++) w.getBlockAt(x, 63, z).setType(Material.AIR, false);
    }
}
