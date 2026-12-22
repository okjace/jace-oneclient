package com.jace.games.games;

import com.jace.games.Build;
import com.jace.games.FightBot;
import com.jace.games.JaceGames;
import com.jace.games.MiniGame;
import com.jace.games.Round;
import com.jace.games.Spots;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.PlayMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** Duels: one on one with the same kit. Classic, Archer or Sumo (knock them off the platform). */
public final class Duels extends MiniGame {
    static final PlayMode CLASSIC = new PlayMode("classic", "Classic", Material.IRON_SWORD, "<gray>Sword, bow and iron armor.\n<gray>First to fall loses.");
    static final PlayMode ARCHER = new PlayMode("archer", "Archer", Material.BOW, "<gray>Bows only, leather armor.\n<gray>Keep your distance!");
    static final PlayMode SUMO = new PlayMode("sumo", "Sumo", Material.SLIME_BALL, "<gray>No damage. Push the other\n<gray>player off the platform!");

    public Duels(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "duels"; }
    @Override public String name() { return "Duels"; }
    @Override public Material icon() { return Material.IRON_SWORD; }
    @Override public String description() { return "<gray>One on one, same kit for both.\n<gray>Classic, Archer or Sumo."; }
    @Override public String goal() { return "Beat your opponent!"; }
    @Override public List<String> aliases() { return List.of("duel", "1v1"); }
    @Override public List<PlayMode> modes() { return List.of(CLASSIC, ARCHER, SUMO); }
    @Override public boolean hasBots() { return true; }

    @Override
    public boolean fits(GameMap map, PlayMode mode) {
        if (mode != null && mode.id().equals("sumo")) return map.data().getStringList("sumo-spawns").size() >= 2;
        return true;
    }

    @Override public boolean pvp() { return true; }

    @Override protected Round newRound(GameMap map, World world, PlayMode mode) { return new DuelRound(this, map, world, mode); }
    @Override protected String defaultMapName(String[] args) { return "Jace " + theme(args).name + " Arena"; }

    static final class DuelRound extends Round {
        private final List<Location> spawns;
        private final double sumoY;

        DuelRound(Duels game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            boolean sumo = mode != null && mode.id().equals("sumo");
            List<Location> s = Spots.all(world, map.data().getStringList(sumo ? "sumo-spawns" : "spawns"));
            spawns = s.size() >= 2 ? s : Spots.all(world, map.data().getStringList("spawns"));
            sumoY = spawns.isEmpty() ? waiting.getY() : spawns.get(0).getY();
        }

        private boolean is(String id) { return mode != null && mode.id().equals(id); }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return 2; }
        @Override protected int timeLimit() { return 4 * 60; }
        @Override protected double voidY() { return is("sumo") ? sumoY - 3 : super.voidY(); }

        @Override
        protected Location spawnFor(Player p, int index) {
            if (spawns.isEmpty()) return waiting;
            return spawns.get(Math.floorMod(index, spawns.size())).clone();
        }

        @Override
        protected void kit(Player p) {
            PlayerInventory inv = p.getInventory();
            if (is("sumo")) return;
            if (is("archer")) {
                inv.setItem(0, unbreakable(new ItemStack(Material.BOW)));
                inv.setItem(1, unbreakable(new ItemStack(Material.WOODEN_SWORD)));
                inv.setItem(9, new ItemStack(Material.ARROW, 32));
                inv.setHelmet(unbreakable(new ItemStack(Material.LEATHER_HELMET)));
                inv.setChestplate(unbreakable(new ItemStack(Material.LEATHER_CHESTPLATE)));
                inv.setLeggings(unbreakable(new ItemStack(Material.LEATHER_LEGGINGS)));
                inv.setBoots(unbreakable(new ItemStack(Material.LEATHER_BOOTS)));
                return;
            }
            inv.setItem(0, unbreakable(new ItemStack(Material.IRON_SWORD)));
            inv.setItem(1, unbreakable(new ItemStack(Material.BOW)));
            inv.setItem(2, new ItemStack(Material.GOLDEN_APPLE, 2));
            inv.setItem(9, new ItemStack(Material.ARROW, 12));
            inv.setHelmet(unbreakable(new ItemStack(Material.IRON_HELMET)));
            inv.setChestplate(unbreakable(new ItemStack(Material.IRON_CHESTPLATE)));
            inv.setLeggings(unbreakable(new ItemStack(Material.IRON_LEGGINGS)));
            inv.setBoots(unbreakable(new ItemStack(Material.IRON_BOOTS)));
        }

        @Override
        protected void onStart() {
            if (is("sumo")) say("<gray>No damage here: <white>knock your opponent off</white> the platform!");
        }

        @Override
        protected boolean allowDamage(Player p, EntityDamageEvent e) {
            if (e.getCause() == EntityDamageEvent.DamageCause.FALL) return false;
            if (is("sumo")) e.setDamage(0);   // still knocks back
            return true;
        }

        @Override
        protected void onTick() {
            if (!is("sumo")) return;
            for (FightBot b : bots) if (b.alive() && b.body.getHealth() < 20) b.body.setHealth(20);   // bots don't take damage in Sumo either
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>Kit: <green>" + (mode == null ? "Classic" : mode.name()));
            for (Player p : online()) l.add("<white>" + p.getName() + ": <red>" + (alive.contains(p.getUniqueId()) ? Math.round(p.getHealth()) + "❤" : "out"));
            for (FightBot b : bots) l.add(b.display() + ": <red>" + (b.alive() ? Math.round(b.body.getHealth()) + "❤" : "out"));
            return l;
        }

        @Override
        protected void timeUp() {
            // Most health left wins.
            Player best = null;
            double hp = -1;
            for (Player p : alivePlayers()) if (p.getHealth() > hp) { hp = p.getHealth(); best = p; }
            for (FightBot b : bots) if (b.alive() && b.body.getHealth() > hp) { end(List.of(), "<yellow>Time's up! " + b.display() + " <gold>had more health."); return; }
            end(best == null ? List.of() : List.of(best), best == null ? null : "<yellow>Time's up! " + nameOf(best) + " <gold>had more health.");
        }
    }

    // ---------------------------------------------------------------- map maker

    private record Theme(String name, Material floor, Material pattern, Material wall, Material light) { }

    private static final Theme[] THEMES = {
            new Theme("Stone", Material.POLISHED_ANDESITE, Material.STONE_BRICKS, Material.STONE_BRICK_WALL, Material.LANTERN),
            new Theme("Royal", Material.SMOOTH_QUARTZ, Material.GOLD_BLOCK, Material.QUARTZ_PILLAR, Material.LANTERN),
            new Theme("Nether", Material.POLISHED_BLACKSTONE, Material.CRYING_OBSIDIAN, Material.BLACKSTONE_WALL, Material.SOUL_LANTERN),
            new Theme("Jungle", Material.MOSSY_COBBLESTONE, Material.MOSS_BLOCK, Material.MOSSY_COBBLESTONE_WALL, Material.LANTERN),
            new Theme("Ocean", Material.PRISMARINE_BRICKS, Material.DARK_PRISMARINE, Material.PRISMARINE_WALL, Material.SEA_LANTERN),
    };

    private static Theme theme(String[] args) {
        for (String a : args) for (Theme t : THEMES) if (t.name.equalsIgnoreCase(a)) return t;
        return THEMES[ThreadLocalRandom.current().nextInt(THEMES.length)];
    }

    /** /duels makemap [theme] — an arena plus a floating sumo platform. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        Theme th = theme(args);
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        Random rnd = new Random();
        int y = 64, r = 15;
        Build.disc(w, 0, y - 1, 0, r + 3, Material.STONE);
        Build.disc(w, 0, y, 0, r, th.floor);
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++)
            if ((Math.abs(x) + Math.abs(z)) % 6 == 0 && x * x + z * z <= r * r) Build.set(w, x, y, z, th.pattern);
        for (int a = 0; a < 360; a += 2) {
            double rad = Math.toRadians(a);
            int x = (int) Math.round(Math.cos(rad) * (r + 1)), z = (int) Math.round(Math.sin(rad) * (r + 1));
            for (int h = 1; h <= 3; h++) Build.set(w, x, y + h, z, th.wall);
            Build.set(w, x, y, z, th.floor);
            for (int h = 4; h <= 6; h++) Build.set(w, x, y + h, z, Material.BARRIER);
        }
        for (int k = 0; k < 8; k++) {
            double rad = Math.PI / 4 * k + Math.PI / 8;
            Build.post(w, (int) Math.round(Math.cos(rad) * (r - 2)), y + 1, (int) Math.round(Math.sin(rad) * (r - 2)), th.wall, th.light, 2);
        }
        for (int i = 0; i < 6; i++) {
            double rad = rnd.nextDouble() * Math.PI * 2;
            Build.tree(w, (int) Math.round(Math.cos(rad) * (r + 6)), y, (int) Math.round(Math.sin(rad) * (r + 6)), Material.OAK_LOG, Material.OAK_LEAVES, rnd);
        }
        Location a = new Location(w, 0.5, y + 1, -10.5, 0, 0), b = new Location(w, 0.5, y + 1, 11.5, 180, 0);
        // Sumo platform over the water, off to the side.
        int sx = 0, sz = 60, sy = y + 4;
        Build.disc(w, sx, y - 2, sz, 14, Material.WATER);
        Build.disc(w, sx, y - 3, sz, 14, Material.SAND);
        Build.disc(w, sx, sy, sz, 5.5, th.floor);
        Build.disc(w, sx, sy, sz, 2.5, th.pattern);
        Location sa = new Location(w, sx + 0.5, sy + 1, sz - 2.5, 0, 0), sb = new Location(w, sx + 0.5, sy + 1, sz + 3.5, 180, 0);
        // Waiting balcony above the arena.
        int wy = y + 14;
        Build.disc(w, 0, wy - 1, 0, 4.5, Material.GLASS);
        Build.disc(w, 0, wy - 1, 0, 1.5, th.pattern);
        var d = map.data();
        d.set("spawns", List.of(Spots.of(a), Spots.of(b)));
        d.set("sumo-spawns", List.of(Spots.of(sa), Spots.of(sb)));
        d.set("theme", th.name);
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
