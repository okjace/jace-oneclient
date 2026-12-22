package com.jace.games;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import org.bukkit.Location;
import org.bukkit.World;

/** Locations saved in map data as "x,y,z,yaw,pitch". */
public final class Spots {
    private Spots() { }

    public static String of(Location l) {
        return String.format(Locale.ROOT, "%.2f,%.2f,%.2f,%.1f,%.1f", l.getX(), l.getY(), l.getZ(), l.getYaw(), l.getPitch());
    }

    public static Location parse(World w, String s) {
        if (s == null || w == null) return null;
        String[] p = s.split(",");
        if (p.length < 3) return null;
        try {
            Location l = new Location(w, Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2]));
            if (p.length >= 5) { l.setYaw(Float.parseFloat(p[3])); l.setPitch(Float.parseFloat(p[4])); }
            return l;
        } catch (NumberFormatException e) {
            return null;
        }
    }

    public static List<Location> all(World w, List<String> list) {
        List<Location> out = new ArrayList<>();
        for (String s : list) { Location l = parse(w, s); if (l != null) out.add(l); }
        return out;
    }
}
