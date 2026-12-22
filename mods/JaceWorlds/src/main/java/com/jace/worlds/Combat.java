package com.jace.worlds;

import com.jace.core.JaceCore;
import com.jace.core.data.PlayerData;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerQuitEvent;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;

/**
 * PvP style per game: Modern (26.3: attack cooldown, sweeping) or Classic (1.8: click as fast as
 * you like, no sweeping). Players pick it in the game menu; a round only takes players with the same style.
 */
public final class Combat implements Listener {
    private static final String KEY = "combat_style";
    /** Players in a Classic round, and the world it's in. */
    private static final Map<UUID, String> classicIn = new HashMap<>();

    /** The style the player picked last (Modern if they never picked). */
    public static boolean classic(Player p) {
        PlayerData d = JaceCore.get().data().get(p);
        return "classic".equals(d.settings.get(KEY));
    }

    public static void choose(Player p, boolean classic) {
        PlayerData d = JaceCore.get().data().get(p);
        if (classic) d.settings.put(KEY, "classic"); else d.settings.remove(KEY);
        d.changed();
    }

    public static String name(boolean classic) {
        return classic ? "Classic 1.8 PvP" : "Modern 26.3 PvP";
    }

    /** The player is in a round with this style now (until they leave its world). */
    public static void enter(Player p, boolean classic, World world) {
        if (classic) {
            classicIn.put(p.getUniqueId(), world.getName());
            set(p, 1024);
        } else {
            reset(p);
        }
    }

    public static void reset(Player p) {
        classicIn.remove(p.getUniqueId());
        AttributeInstance a = p.getAttribute(Attribute.ATTACK_SPEED);
        if (a != null) a.setBaseValue(a.getDefaultValue());
    }

    private static void set(Player p, double speed) {
        AttributeInstance a = p.getAttribute(Attribute.ATTACK_SPEED);
        if (a != null) a.setBaseValue(speed);
    }

    public static boolean inClassic(Player p) {
        return classicIn.containsKey(p.getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        String w = classicIn.get(e.getPlayer().getUniqueId());
        if (w != null && !w.equals(e.getPlayer().getWorld().getName())) reset(e.getPlayer());
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        reset(e.getPlayer());
    }

    /** No sweeping in Classic. */
    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onSweep(EntityDamageByEntityEvent e) {
        if (e.getCause() == EntityDamageEvent.DamageCause.ENTITY_SWEEP_ATTACK && e.getDamager() instanceof Player p && inClassic(p)) e.setCancelled(true);
    }
}
