package com.jace.trollstest;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.util.ArrayList;
import java.util.List;

/**
 * Test only, never on the real server. When the stand-in player joins, it runs trolls on them the
 * way an admin would (overlapping, twice in a row, /trolls stop) and checks that everything ends
 * and goes back to normal. Each result is a "TROLLTEST PASS/FAIL" line in the server log.
 */
public final class TrollsTest extends JavaPlugin implements Listener {
    private final List<String> fails = new ArrayList<>();
    private int passes;

    @Override
    public void onEnable() { getServer().getPluginManager().registerEvents(this, this); }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        p.setOp(true);
        int t = 100;
        at(t - 10, () -> p.getInventory().setHelmet(new ItemStack(Material.IRON_HELMET)));
        // Two of the same troll, and two trolls on the same thing, overlapping.
        at(t, () -> troll(p, "tiny"));
        at(t + 20, () -> troll(p, "tiny"));
        at(t + 40, () -> troll(p, "giant"));
        at(t, () -> troll(p, "moon"));
        at(t + 20, () -> troll(p, "heavy"));
        at(t, () -> troll(p, "nojump"));
        at(t + 20, () -> troll(p, "bouncy"));
        at(t, () -> troll(p, "pumpkin"));
        at(t + 20, () -> troll(p, "pumpkin"));
        at(t + 60, () -> {
            check(near(p, Attribute.SCALE, 3.0), "Giant is on while it runs (size " + base(p, Attribute.SCALE) + ")");
            check(p.getInventory().getHelmet() != null && p.getInventory().getHelmet().getType() == Material.CARVED_PUMPKIN, "Pumpkin Head is on while it runs");
        });
        at(t + 700, () -> {
            check(near(p, Attribute.SCALE, 1.0), "Tiny, Tiny again and Giant all ended: size is back to normal (" + base(p, Attribute.SCALE) + ")");
            check(near(p, Attribute.GRAVITY, 0.08), "Moon Gravity and Heavy ended: gravity is back to normal (" + base(p, Attribute.GRAVITY) + ")");
            check(near(p, Attribute.MOVEMENT_SPEED, 0.1), "Heavy ended: speed is back to normal (" + base(p, Attribute.MOVEMENT_SPEED) + ")");
            check(near(p, Attribute.JUMP_STRENGTH, 0.42), "No Jumping and Bouncy ended: jumping is back to normal (" + base(p, Attribute.JUMP_STRENGTH) + ")");
            ItemStack h = p.getInventory().getHelmet();
            check(h != null && h.getType() == Material.IRON_HELMET, "Pumpkin Head twice ended: their own helmet is back (" + (h == null ? "nothing" : h.getType()) + ")");
            check(!p.getInventory().contains(Material.CARVED_PUMPKIN), "no troll pumpkin is left anywhere in their inventory");
        });
        // /trolls stop in the middle of overlapping trolls.
        int s = t + 720;
        at(s, () -> troll(p, "tiny"));
        at(s + 10, () -> troll(p, "giant"));
        at(s + 20, () -> cmd(p, "trolls stop " + p.getName()));
        at(s + 25, () -> check(near(p, Attribute.SCALE, 1.0), "/trolls stop during Tiny + Giant puts size back to normal (" + base(p, Attribute.SCALE) + ")"));
        // Someone stuck from before the fix (or a server crash mid-troll): /trolls stop fixes them.
        at(s + 30, () -> p.getAttribute(Attribute.SCALE).setBaseValue(0.25));
        at(s + 35, () -> cmd(p, "trolls stop " + p.getName()));
        at(s + 40, () -> check(near(p, Attribute.SCALE, 1.0), "someone left tiny by an old troll is fixed by /trolls stop (" + base(p, Attribute.SCALE) + ")"));
        // Fake Loot, then stop: the fake diamonds are gone.
        at(s + 50, () -> troll(p, "fakeloot"));
        at(s + 55, () -> check(p.getInventory().contains(Material.DIAMOND), "Fake Loot gives diamonds"));
        at(s + 60, () -> cmd(p, "trolls stop " + p.getName()));
        at(s + 65, () -> check(!p.getInventory().contains(Material.DIAMOND), "/trolls stop takes the fake diamonds away"));
        // Freeze for 10 seconds while the stand-in keeps walking (it counts the packets it sends).
        int f = s + 100;
        at(f, () -> { getLogger().info("TROLLTEST FREEZE START"); troll(p, "freeze"); });
        at(f + 200, () -> getLogger().info("TROLLTEST FREEZE END"));
        at(f + 230, () -> {
            check(near(p, Attribute.MOVEMENT_SPEED, 0.1), "Freeze ended: speed is back to normal (" + base(p, Attribute.MOVEMENT_SPEED) + ")");
            check(near(p, Attribute.JUMP_STRENGTH, 0.42), "Freeze ended: jumping is back to normal (" + base(p, Attribute.JUMP_STRENGTH) + ")");
        });
        at(f + 240, () -> getLogger().info("TROLLTEST DONE " + passes + " passed, " + fails.size() + " failed" + (fails.isEmpty() ? "" : ": " + String.join(" | ", fails))));
    }

    private void at(int tick, Runnable r) { Bukkit.getScheduler().runTaskLater(this, r, tick); }

    private void troll(Player p, String id) { cmd(p, "trolls " + p.getName() + " " + id); }

    private void cmd(Player p, String c) {
        if (!p.isOnline()) { check(false, "the stand-in player is still online for: /" + c); return; }
        getLogger().info("TROLLTEST /" + c);
        p.performCommand(c);
    }

    private static double base(Player p, Attribute a) {
        AttributeInstance i = p.getAttribute(a);
        return i == null ? Double.NaN : Math.round(i.getBaseValue() * 1000) / 1000.0;
    }

    private static boolean near(Player p, Attribute a, double v) { return Math.abs(base(p, a) - v) < 0.01; }

    private void check(boolean ok, String what) {
        if (ok) passes++; else fails.add(what);
        getLogger().info("TROLLTEST " + (ok ? "PASS " : "FAIL ") + what);
    }
}
