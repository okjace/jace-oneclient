package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.HeightMap;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRespawnEvent;

/**
 * Dying in Survival without a bed or respawn anchor sends you to a random safe spot in the Survival world
 * (like /rtp) instead of the Survival spawn. A few spots are found ahead of time so respawning never waits.
 * Config: survival.random-respawn (true/false) and survival.random-respawn-radius (blocks from the world spawn).
 */
final class SurvivalRespawn implements Listener {
    private final JaceWorlds plugin;
    private final Deque<Location> ready = new ArrayDeque<>();
    private int searching;

    SurvivalRespawn(JaceWorlds plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::refill, 100L, 100L);
    }

    private boolean on() {
        return plugin.getConfig().getBoolean("survival.random-respawn", true);
    }

    /** The Survival overworld (the first Survival world that's a normal world). */
    private World world() {
        for (String n : plugin.survivalWorlds()) {
            World w = Bukkit.getWorld(n);
            if (w != null && w.getEnvironment() == World.Environment.NORMAL) return w;
        }
        return null;
    }

    @EventHandler(priority = EventPriority.HIGHEST)
    public void onRespawn(PlayerRespawnEvent e) {
        if (!on() || e.isBedSpawn() || e.isAnchorSpawn()) return;
        if (e.getRespawnReason() != PlayerRespawnEvent.RespawnReason.DEATH) return;
        Player p = e.getPlayer();
        Location died = p.getLastDeathLocation();
        World where = died != null ? died.getWorld() : p.getWorld();
        if (where == null || !plugin.survivalWorlds().contains(where.getName())) return;
        Location to = take();
        if (to == null) {
            // None found yet (just started): spawn as normal, then move them once a spot is found.
            searching++;
            find(world(), 12, spot -> { if (p.isOnline() && plugin.survivalWorlds().contains(p.getWorld().getName())) p.teleportAsync(spot); });
            return;
        }
        e.setRespawnLocation(to);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (p.isOnline()) Msg.send(p, "<gray>You respawned somewhere random. <white>Sleep in a bed</white> to respawn there instead.");
        }, 5L);
    }

    private Location take() {
        World w = world();
        while (!ready.isEmpty()) {
            Location l = ready.poll();
            if (w != null && l.getWorld().equals(w) && safe(l.getBlock().getRelative(0, -1, 0))) return l;
        }
        return null;
    }

    private void refill() {
        if (!on()) return;
        World w = world();
        if (w == null) return;
        while (ready.size() + searching < 4) {
            searching++;
            find(w, 10, spot -> { if (ready.size() < 6) ready.add(spot); });
        }
    }

    /** Looks for a safe spot (loading chunks in the background); gives up after some tries. */
    private void find(World w, int tries, java.util.function.Consumer<Location> then) {
        if (w == null || tries <= 0) { searching = Math.max(0, searching - 1); return; }
        ThreadLocalRandom r = ThreadLocalRandom.current();
        int radius = plugin.getConfig().getInt("survival.random-respawn-radius", 2500);
        Location center = w.getSpawnLocation();
        double border = w.getWorldBorder().getSize() / 2 - 32;
        radius = (int) Math.max(64, Math.min(radius, border));
        int x = center.getBlockX() + r.nextInt(-radius, radius + 1), z = center.getBlockZ() + r.nextInt(-radius, radius + 1);
        if (!w.getWorldBorder().isInside(new Location(w, x, 64, z))) { find(w, tries - 1, then); return; }
        w.getChunkAtAsync(x >> 4, z >> 4).thenAccept(chunk -> {
            Block top = w.getHighestBlockAt(x, z, HeightMap.MOTION_BLOCKING_NO_LEAVES);
            if (safe(top)) {
                searching = Math.max(0, searching - 1);
                then.accept(top.getLocation().add(0.5, 1, 0.5));
            } else {
                find(w, tries - 1, then);
            }
        }).exceptionally(err -> { searching = Math.max(0, searching - 1); return null; });
    }

    /** Solid ground that isn't water, lava or something that hurts, with room to stand. */
    private static boolean safe(Block ground) {
        Material m = ground.getType();
        if (!m.isSolid() || ground.isLiquid()) return false;
        switch (m) {
            case MAGMA_BLOCK, CACTUS, CAMPFIRE, SOUL_CAMPFIRE, POWDER_SNOW, SWEET_BERRY_BUSH, POINTED_DRIPSTONE, BEDROCK -> { return false; }
            default -> { }
        }
        if (ground.getY() <= ground.getWorld().getMinHeight()) return false;   // superflat ground is only 3 blocks up
        Block feet = ground.getRelative(0, 1, 0), head = ground.getRelative(0, 2, 0);
        return feet.isPassable() && !feet.isLiquid() && head.isPassable() && !head.isLiquid() && feet.getType() != Material.FIRE && feet.getType() != Material.LAVA;
    }
}
