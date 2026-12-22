package com.jace.worlds;

import com.jace.core.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/** The normal Survival worlds, as a "game" in the selector. Players keep their own Survival inventory. */
final class SurvivalGame implements Game {
    private final JaceWorlds plugin;

    SurvivalGame(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    @Override public String id() { return "survival"; }
    @Override public String name() { return "Survival"; }
    @Override public Material icon() { return Material.GRASS_BLOCK; }
    @Override public String description() { return "<gray>The main Jace Server world.\n<gray>Your Survival stuff is kept here."; }
    @Override public boolean usesMaps() { return false; }

    @Override
    public int playing() {
        int n = 0;
        for (String w : plugin.survivalWorlds()) {
            var world = Bukkit.getWorld(w);
            if (world != null) n += world.getPlayers().size();
        }
        return n;
    }

    @Override
    public void join(Player p) {
        plugin.maker().end(p);
        p.teleportAsync(plugin.survivalSpot(p)).thenAccept(ok -> {
            if (ok) Msg.send(p, "<green>Welcome back to Survival!");
        });
    }
}
