package com.jace.core;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;

/**
 * Players on 1.8 (joined through ViaRewind): GrimAC doesn't support them well and flags normal moves (1.8 has no
 * attack cooldown, different hitboxes and movement), so they're left out of its checks.
 */
final class OldClients implements Listener {
    /** 1.9's protocol number: anything lower is 1.8 or older. */
    static final int V1_9 = 107;

    private final JaceCore plugin;

    OldClients(JaceCore plugin) { this.plugin = plugin; }

    static boolean legacy(Player p) {
        int v = Clients.protocol(p);
        return v > 0 && v < V1_9;
    }

    // As early as the version is known (Grim looks at the permission when the player arrives), and again on join.
    @EventHandler(priority = EventPriority.LOWEST)
    public void onLogin(org.bukkit.event.player.PlayerLoginEvent e) { exempt(e.getPlayer()); }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) { exempt(e.getPlayer()); }

    private void exempt(Player p) {
        if (!legacy(p) || p.hasPermission("grim.exempt") || Bukkit.getPluginManager().getPlugin("GrimAC") == null) return;
        p.addAttachment(plugin, "grim.exempt", true);
        plugin.getLogger().info(p.getName() + " plays on 1.8: left out of GrimAC checks.");
    }
}
