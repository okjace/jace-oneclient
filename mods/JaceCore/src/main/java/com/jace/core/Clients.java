package com.jace.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * What a player's game client can draw. Players who join with an older version (through
 * ViaVersion/ViaBackwards) or from Bedrock (Geyser) cannot see Mannequin entities, so bots
 * show them a plain body instead.
 */
public final class Clients {
    private Clients() {}

    /** Mannequins arrived in 1.21.9 (protocol 773). */
    private static final int MANNEQUIN_PROTOCOL = 773;
    private static final boolean SKINS = false;
    private static Method viaApi, viaVersion, floodApi, floodCheck;
    private static boolean looked;

    private static void look() {
        if (looked) return;
        looked = true;
        try {
            Class<?> via = Class.forName("com.viaversion.viaversion.api.Via");
            viaApi = via.getMethod("getAPI");
            viaVersion = viaApi.getReturnType().getMethod("getPlayerVersion", UUID.class);
        } catch (Throwable ignored) { viaApi = null; }
        try {
            Class<?> fg = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
            floodApi = fg.getMethod("getInstance");
            floodCheck = fg.getMethod("isFloodgatePlayer", UUID.class);
        } catch (Throwable ignored) { floodApi = null; }
    }

    /** The protocol number of the player's client, or -1 if unknown. */
    public static int protocol(Player p) {
        look();
        if (viaApi == null || Bukkit.getPluginManager().getPlugin("ViaVersion") == null) return -1;
        try { return (int) viaVersion.invoke(viaApi.invoke(null), p.getUniqueId()); }
        catch (Throwable t) { return -1; }
    }

    /** For the startup log: can we read client versions? */
    public static String status() {
        look();
        return "client versions: ViaVersion " + (viaApi != null ? "found" : "NOT found") + ", Floodgate " + (floodApi != null ? "found" : "not found");
    }

    /** For the log: where an entity is and how far the nearest player is, and who can see it. */
    public static String where(Entity e) {
        org.bukkit.Location l = e.getLocation();
        Player near = null;
        double best = Double.MAX_VALUE;
        for (Player p : e.getWorld().getPlayers()) { double d = p.getLocation().distance(l); if (d < best) { best = d; near = p; } }
        return String.format(java.util.Locale.ROOT, "at %.0f %.0f %.0f", l.getX(), l.getY(), l.getZ())
                + (near == null ? ", no players in world" : String.format(java.util.Locale.ROOT, ", %.0f blocks from %s (sees it: %s)", best, near.getName(), near.canSee(e)))
                + (e.isInvisible() ? " INVISIBLE" : "");
    }

    /** For the log: what we think the player's client is. */
    public static String describe(Player p) {
        look();
        return p.getName() + ": protocol " + protocol(p) + (bedrock(p) ? " (Bedrock)" : "") + (viaApi == null ? " [ViaVersion API not found]" : "")
                + " (server " + serverProtocol() + ") -> sees " + (seesMannequins(p) ? "skins" : "plain bodies");
    }

    public static boolean bedrock(Player p) {
        look();
        if (floodApi == null || Bukkit.getPluginManager().getPlugin("floodgate") == null) return false;
        try { return (boolean) floodCheck.invoke(floodApi.invoke(null), p.getUniqueId()); }
        catch (Throwable t) { return false; }
    }

    @SuppressWarnings("deprecation")
    static int serverProtocol() {
        try { return Bukkit.getUnsafe().getProtocolVersion(); } catch (Throwable t) { return Integer.MAX_VALUE; }
    }

    public static boolean seesMannequins(Player p) {
        if (bedrock(p)) return false;
        int v = protocol(p);
        // Only clients on exactly the server's own version get skins: ViaBackwards doesn't carry them over
        // to older versions, and unknown versions get the plain body, which every client can draw.
        // Skins (Mannequins) didn't show up even for 26.3 players on the live server, so for now everyone
        // gets the plain bot body, which always shows. Turn skins back on here once they're fixed.
        return SKINS && v >= MANNEQUIN_PROTOCOL && v >= serverProtocol();
    }

    /** Copies what the skin wears onto the plain body (looks only: no extra armor or damage). */
    @SuppressWarnings("UnstableApiUsage")
    public static void copyLooks(org.bukkit.entity.LivingEntity skin, org.bukkit.entity.LivingEntity body) {
        if (skin == null || body == null || skin.getEquipment() == null || body.getEquipment() == null) return;
        var from = skin.getEquipment();
        var to = body.getEquipment();
        for (org.bukkit.inventory.EquipmentSlot slot : new org.bukkit.inventory.EquipmentSlot[]{
                org.bukkit.inventory.EquipmentSlot.HAND, org.bukkit.inventory.EquipmentSlot.HEAD, org.bukkit.inventory.EquipmentSlot.CHEST,
                org.bukkit.inventory.EquipmentSlot.LEGS, org.bukkit.inventory.EquipmentSlot.FEET}) {
            org.bukkit.inventory.ItemStack it = from.getItem(slot);
            if (it != null && !it.getType().isAir()) {
                it = it.clone();
                it.setData(io.papermc.paper.datacomponent.DataComponentTypes.ATTRIBUTE_MODIFIERS,
                        io.papermc.paper.datacomponent.item.ItemAttributeModifiers.itemAttributes().build());
            }
            to.setItem(slot, it);
            to.setDropChance(slot, 0f);
        }
    }

    /**
     * Shows each viewer the right half of a bot: the mannequin (skin) for new clients and the
     * plain body for old ones. Safe to call often; it only changes what is wrong.
     */
    public static void showBot(Plugin plugin, Entity body, Entity skin) {
        if (body == null) return;
        for (Player p : body.getWorld().getPlayers()) {
            boolean modern = skin != null && skin.isValid() && seesMannequins(p);
            if (modern) {
                if (p.canSee(body)) p.hideEntity(plugin, body);
                if (!p.canSee(skin)) p.showEntity(plugin, skin);
            } else {
                if (!p.canSee(body)) p.showEntity(plugin, body);
                if (skin != null && skin.isValid() && p.canSee(skin)) p.hideEntity(plugin, skin);
            }
        }
    }
}
