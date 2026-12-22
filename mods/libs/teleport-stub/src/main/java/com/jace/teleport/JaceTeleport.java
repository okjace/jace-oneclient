package com.jace.teleport;

/** Build-only stand-in for Jace Teleport (Jace Worlds only reads its custom spawn). Never put this jar on the server. */
public class JaceTeleport extends org.bukkit.plugin.java.JavaPlugin {
    public Locations locations() { throw new UnsupportedOperationException(); }

    public static class Locations {
        public boolean hasCustomSpawn() { return false; }
        public org.bukkit.Location spawn() { return null; }
    }
}
