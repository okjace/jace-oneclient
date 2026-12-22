package com.jace.bedwars;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.block.Block;

/** Positions stored in map data as text: "x,y,z,yaw" (spots) or "x,y,z" (blocks). */
final class Loc {
    private Loc() { }

    static String spot(Location l) {
        return round(l.getX()) + "," + round(l.getY()) + "," + round(l.getZ()) + "," + Math.round(l.getYaw());
    }

    static String block(Block b) {
        return b.getX() + "," + b.getY() + "," + b.getZ();
    }

    static Location parse(World w, String s) {
        if (s == null) return null;
        String[] p = s.split(",");
        try {
            Location l = new Location(w, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
            if (p.length > 3) l.setYaw(Float.parseFloat(p[3]));
            return l;
        } catch (RuntimeException e) {
            return null;
        }
    }

    static Block blockAt(World w, String s) {
        Location l = parse(w, s);
        return l == null ? null : l.getBlock();
    }

    /** The middle of the top of a block, where a generator or shopkeeper stands. */
    static Location top(Block b) {
        return b.getLocation().add(0.5, 1, 0.5);
    }

    private static double round(double d) {
        return Math.round(d * 10) / 10.0;
    }
}
