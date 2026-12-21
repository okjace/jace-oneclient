package com.jace.trollstest;

import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.java.JavaPlugin;

import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Map;
import java.util.Random;
import java.util.Set;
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
        // Every troll once, each stopped with /trolls stop on the next tick (except the ones that kick or kill).
        int w = f + 260;
        List<String> ids = allTrolls();
        Set<String> skip = Set.of("kick", "fakeban", "smite", "demo", "credits", "crash");
        List<String> sweep = ids.stream().filter(i -> !skip.contains(i)).toList();
        at(w - 5, () -> {
            getLogger().info("TROLLTEST SWEEP " + sweep.size() + " of " + ids.size() + " trolls");
            check(ids.size() >= 660, "there are at least 660 trolls (" + ids.size() + ")");
            check(ids.size() == new HashSet<>(ids).size(), "every troll has its own name");
        });
        for (int i = 0; i < sweep.size(); i++) {
            String id = sweep.get(i);
            at(w + i * 2, () -> troll(p, id));
            at(w + i * 2 + 1, () -> cmd(p, "trolls stop " + p.getName()));
        }
        int sw = w + sweep.size() * 2 + 20;
        at(sw, () -> clean(p, "after every troll was started and stopped right away"));
        // 40 random trolls that are left to end by themselves (the longest is 30 seconds).
        Random rnd = new Random(42);
        for (int i = 0; i < 40; i++) {
            String id = sweep.get(rnd.nextInt(sweep.size()));
            at(sw + 20 + i * 5, () -> troll(p, id));
        }
        int g = sw + 20 + 200 + 800;
        at(g, () -> clean(p, "40 random trolls all ended by themselves"));
        at(g + 10, () -> getLogger().info("TROLLTEST DONE " + passes + " passed, " + fails.size() + " failed" + (fails.isEmpty() ? "" : ": " + String.join(" | ", fails))));
    }

    @SuppressWarnings("unchecked")
    private List<String> allTrolls() {
        try {
            Plugin jt = Bukkit.getPluginManager().getPlugin("JaceTrolls");
            Field fl = jt.getClass().getDeclaredField("trolls");
            fl.setAccessible(true);
            return new ArrayList<>(((Map<String, ?>) fl.get(jt)).keySet());
        } catch (Exception ex) {
            check(false, "could read the list of trolls: " + ex);
            return List.of();
        }
    }

    /** Nothing a troll did is left on the player or in the world. */
    private void clean(Player p, String when) {
        check(near(p, Attribute.SCALE, 1.0) && near(p, Attribute.GRAVITY, 0.08) && near(p, Attribute.MOVEMENT_SPEED, 0.1) && near(p, Attribute.JUMP_STRENGTH, 0.42),
                when + ": size, gravity, speed and jumping are normal (" + base(p, Attribute.SCALE) + ", " + base(p, Attribute.GRAVITY) + ", " + base(p, Attribute.MOVEMENT_SPEED) + ", " + base(p, Attribute.JUMP_STRENGTH) + ")");
        NamespacedKey key = new NamespacedKey("jacetrolls", "troll");
        int items = 0;
        for (ItemStack it : p.getInventory().getContents()) if (it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key)) items++;
        check(items == 0, when + ": no troll items are left in their inventory (" + items + ")");
        int ents = 0;
        for (World wd : Bukkit.getWorlds()) for (Entity en : wd.getEntities()) if (en.getPersistentDataContainer().has(key)) ents++;
        check(ents == 0, when + ": no troll mobs or blocks are left in the world (" + ents + ")");
        int effects = 0;
        for (PotionEffect pe : p.getActivePotionEffects()) if (!pe.hasIcon()) effects++;
        check(effects == 0, when + ": no hidden troll effects are left (" + effects + ")");
        check(p.isPlayerTimeRelative() && p.getPlayerTimeOffset() == 0 && p.getPlayerWeather() == null, when + ": their sky and weather are normal");
        Plugin jt = Bukkit.getPluginManager().getPlugin("JaceTrolls");
        long tasks = Bukkit.getScheduler().getPendingTasks().stream().filter(t -> t.getOwner() == jt).count();
        check(tasks == 0, when + ": no troll is still running (" + tasks + " tasks)");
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
