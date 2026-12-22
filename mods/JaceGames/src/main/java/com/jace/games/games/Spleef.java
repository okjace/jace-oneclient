package com.jace.games.games;

import com.jace.games.Build;
import com.jace.games.JaceGames;
import com.jace.games.MiniGame;
import com.jace.games.Round;
import com.jace.games.Spots;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.PlayMode;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Spleef: dig the floor out from under everyone. TNT Run: the floor falls away behind you, keep moving! */
public final class Spleef extends MiniGame {
    static final PlayMode SPLEEF = new PlayMode("spleef", "Spleef", Material.DIAMOND_SHOVEL, "<gray>Dig the snow out from under\n<gray>the others. Last one up wins!");
    static final PlayMode TNT_RUN = new PlayMode("tntrun", "TNT Run", Material.TNT, "<gray>The floor vanishes behind you.\n<gray>Don't stop running!");

    public Spleef(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "spleef"; }
    @Override public String name() { return "Spleef"; }
    @Override public Material icon() { return Material.DIAMOND_SHOVEL; }
    @Override public String description() { return "<gray>Spleef stadiums and TNT Run towers.\n<gray>Last one standing wins!"; }
    @Override public String goal() { return "Don't fall! Last one standing wins."; }
    @Override public List<String> aliases() { return List.of("tntrun"); }
    @Override public List<PlayMode> modes() { return List.of(SPLEEF, TNT_RUN); }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "deaths"); }
    @Override protected int minSpawns() { return 1; }
    @Override public boolean hasBots() { return true; }
    @Override public Material botWeapon() { return Material.DIAMOND_SHOVEL; }

    @Override protected Round newRound(GameMap map, World world, PlayMode mode) { return new SpleefRound(this, map, world, mode); }

    static final class SpleefRound extends Round {
        private final List<Location> spawns;
        private final Set<Material> floor = new HashSet<>();
        private final double lowest;

        SpleefRound(Spleef game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            spawns = Spots.all(world, map.data().getStringList("spawns"));
            for (String s : map.data().getStringList("floor")) { Material m = Material.matchMaterial(s); if (m != null) floor.add(m); }
            if (floor.isEmpty()) floor.add(Material.SNOW_BLOCK);
            double low = map.data().getDouble("lowest-floor", Double.NaN);
            if (Double.isNaN(low)) { low = waiting.getY(); for (Location l : spawns) low = Math.min(low, l.getY()); low -= 20; }
            lowest = low;
        }

        private boolean tntRun() { return mode != null && mode.id().equals("tntrun"); }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return 16; }
        @Override protected boolean pvp() { return false; }
        @Override protected GameMode playMode() { return tntRun() ? GameMode.ADVENTURE : GameMode.SURVIVAL; }
        @Override protected double voidY() { return lowest - 3; }
        @Override protected int timeLimit() { return 6 * 60; }
        @Override protected boolean canBreak(Player p, Block b) { return !tntRun() && seconds >= 3 && floor.contains(b.getType()); }

        @Override
        protected Location spawnFor(Player p, int index) {
            if (spawns.size() == 1) {
                // One spawn point: spread everyone in a ring around it.
                Location c = spawns.get(0);
                double a = index * 2.399;   // golden angle
                double r = 1.5 + Math.sqrt(index) * 2.2;
                Location l = c.clone().add(Math.cos(a) * r, 0, Math.sin(a) * r);
                l.setYaw((float) Math.toDegrees(Math.atan2(Math.cos(a), -Math.sin(a))) + 180);
                return l;
            }
            return spawns.get(Math.floorMod(index, spawns.size())).clone();
        }

        // ---------------------------------------------------------------- bots

        @Override
        public boolean botThink(com.jace.games.FightBot b) {
            if (tntRun()) { runAround(b); return true; }
            if (seconds < 3) { b.stop(); return true; }
            org.bukkit.entity.LivingEntity target = b.nearestEnemy(80);
            if (target == null) { b.stop(); return true; }
            Location at = b.body.getLocation();
            double d = target.getLocation().distance(at);
            // The nearest one is on a floor below: dig through ours and drop down to them.
            if (target.getLocation().getY() < at.getY() - 2 && Math.abs(target.getLocation().getY() - at.getY()) > 2 && b.ticks % 8 == 0) {
                Block mine = at.clone().add(0, -0.5, 0).getBlock();
                if (floor.contains(mine.getType())) { com.jace.games.Round.recorded(mine, Material.AIR); world.playSound(mine.getLocation(), Sound.BLOCK_SNOW_BREAK, 1f, 1f); }
                return true;
            }
            if (d > 3.2) b.go(target.getLocation()); else b.stop();
            int every = b.skill() == 2 ? 2 : b.skill() == 1 ? 4 : 6;   // bot ticks between digs (1/4 second each)
            if (d <= 4.5 && b.ticks % every == 0) {
                b.body.lookAt(target);
                b.body.swingMainHand();
                if (b.skin != null) b.skin.swingMainHand();
                double miss = b.skill() == 2 ? 0.15 : b.skill() == 1 ? 0.3 : 0.5;
                Location t = target.getLocation();
                if (java.util.concurrent.ThreadLocalRandom.current().nextDouble() < miss)
                    t = t.add(java.util.concurrent.ThreadLocalRandom.current().nextInt(3) - 1, 0, java.util.concurrent.ThreadLocalRandom.current().nextInt(3) - 1);
                Block under = t.clone().add(0, -0.5, 0).getBlock();
                Block mine = at.clone().add(0, -0.5, 0).getBlock();
                if (floor.contains(under.getType()) && !under.equals(mine)) {
                    world.playSound(under.getLocation(), Sound.BLOCK_SNOW_BREAK, 1f, 1f);
                    world.spawnParticle(Particle.BLOCK, under.getLocation().add(0.5, 1, 0.5), 10, 0.3, 0.1, 0.3, under.getBlockData());
                    com.jace.games.Round.recorded(under, Material.AIR);
                }
            }
            return true;
        }

        /** TNT Run: keep moving to a spot of floor that's still there (on this layer if it can). */
        private void runAround(com.jace.games.FightBot b) {
            Location at = b.body.getLocation();
            Location spot = b.memory instanceof Location l ? l : null;
            int ttl = b.skill() == 2 ? 6 : 10;
            boolean gone = spot == null || !floor.contains(spot.clone().add(0, -0.5, 0).getBlock().getType());
            if (gone || spot.distanceSquared(at) < 2 || b.ticks % ttl == 0) {
                spot = null;
                java.util.concurrent.ThreadLocalRandom r = java.util.concurrent.ThreadLocalRandom.current();
                for (int tries = 0; tries < 24 && spot == null; tries++) {
                    int dx = r.nextInt(-8, 9), dz = r.nextInt(-8, 9);
                    if (dx * dx + dz * dz < 9) continue;
                    for (int dy = 0; dy >= -12 && spot == null; dy -= 1) {
                        Block f = at.clone().add(dx, dy - 0.5, dz).getBlock();
                        if (floor.contains(f.getType()) && f.getRelative(0, 1, 0).isPassable() && f.getRelative(0, 2, 0).isPassable())
                            spot = f.getLocation().add(0.5, 1, 0.5);
                        if (tries < 16) break;   // first tries: same layer only
                    }
                }
                b.memory = spot;
            }
            if (spot != null) b.go(spot);
        }

        @Override
        protected void kit(Player p) {
            if (tntRun()) {
                p.getInventory().setItem(4, new ItemStack(Material.FEATHER));
                return;
            }
            ItemStack shovel = unbreakable(new ItemStack(Material.DIAMOND_SHOVEL));
            shovel.addUnsafeEnchantment(Enchantment.EFFICIENCY, 5);
            p.getInventory().setItem(0, shovel);
        }

        @Override
        protected void onStart() {
            say(tntRun() ? "<gray>Keep moving! Every block you stand on falls away. <white>Feather</white> = double jump (3 uses)."
                    : "<gray>Digging starts in <white>3 seconds</white>. Broken snow gives you snowballs to throw!");
            for (Player p : online()) p.setLevel(tntRun() ? 3 : 0);
        }

        @Override
        protected boolean allowDamage(Player p, EntityDamageEvent e) {
            return false;   // you only lose by falling
        }

        @Override
        protected void onBreak(BlockBreakEvent e) {
            e.setDropItems(false);
            if (ThreadLocalRandom.current().nextInt(2) == 0) e.getPlayer().getInventory().addItem(new ItemStack(Material.SNOWBALL, 2));
        }

        @Override
        protected void onInteract(org.bukkit.event.player.PlayerInteractEvent e) {
            Player p = e.getPlayer();
            if (!tntRun() || e.getItem() == null || e.getItem().getType() != Material.FEATHER) return;
            if (!e.getAction().isRightClick()) return;
            e.setCancelled(true);
            if (p.getLevel() <= 0) return;
            p.setLevel(p.getLevel() - 1);
            p.setVelocity(p.getLocation().getDirection().setY(0).normalize().multiply(0.9).setY(0.75));
            p.playSound(p.getLocation(), Sound.ENTITY_BAT_TAKEOFF, 0.8f, 1.4f);
        }

        @Override
        protected void onTick() {
            if (!tntRun() || seconds < 2) return;
            List<org.bukkit.entity.LivingEntity> runners = new ArrayList<>(alivePlayers());
            for (com.jace.games.FightBot b : bots) if (!b.out && b.alive()) runners.add(b.body);
            for (org.bukkit.entity.LivingEntity p : runners) {
                Location l = p.getLocation();
                // The block(s) under your feet, including the edges you're standing on.
                for (double dx : new double[] {-0.3, 0.3}) for (double dz : new double[] {-0.3, 0.3}) {
                    Block b = l.clone().add(dx, -0.2, dz).getBlock();
                    if (b.isEmpty() || !floor.contains(b.getType())) continue;
                    Block tnt = b.getRelative(0, -1, 0);
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (phase != Phase.PLAYING) return;
                        if (floor.contains(b.getType())) {
                            world.spawnParticle(Particle.POOF, b.getLocation().add(0.5, 0.8, 0.5), 3, 0.2, 0.1, 0.2, 0.01);
                            com.jace.games.Round.recorded(b, Material.AIR);
                        }
                        if (tnt.getType() == Material.TNT) com.jace.games.Round.recorded(tnt, Material.AIR);
                    }, 8L);
                }
            }
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>Mode: <green>" + (tntRun() ? "TNT Run" : "Spleef"));
            l.add("<white>Players left: <green>" + aliveCount());
            return l;
        }

        @Override
        protected void timeUp() {
            end(alivePlayers(), "<yellow>Time's up! Everyone still up wins.");
        }
    }

    // ---------------------------------------------------------------- map maker

    /** Spleef maps and TNT Run maps are different: each map is made for one of the two. */
    @Override
    public boolean fits(GameMap map, PlayMode mode) {
        String m = map.data().getString("mode");
        return m != null && (mode == null || m.equals(mode.id()));
    }

    private static boolean wantsTnt(String[] args) {
        for (String a : args) if (a.equalsIgnoreCase("tnt") || a.equalsIgnoreCase("tntrun")) return true;
        return false;
    }

    private static String themeName(String[] args) {
        boolean tnt = wantsTnt(args);
        for (String a : args) {
            if (tnt) { for (SpleefMaps.RunTheme t : SpleefMaps.RUN_THEMES) if (t.name().equalsIgnoreCase(a)) return t.name(); }
            else for (SpleefMaps.SpleefTheme t : SpleefMaps.SPLEEF_THEMES) if (t.name().equalsIgnoreCase(a)) return t.name();
        }
        return null;
    }

    @Override
    protected String defaultMapName(String[] args) {
        String t = themeName(args);
        if (t == null) t = wantsTnt(args) ? SpleefMaps.RUN_THEMES[ThreadLocalRandom.current().nextInt(SpleefMaps.RUN_THEMES.length)].name()
                : SpleefMaps.SPLEEF_THEMES[ThreadLocalRandom.current().nextInt(SpleefMaps.SPLEEF_THEMES.length)].name();
        return "Jace " + t + (wantsTnt(args) ? " TNT Run" : " Spleef Stadium");
    }

    /** /spleef makemap [tnt] [size 12-30] [theme]: a Spleef stadium, or (with "tnt") a TNT Run map. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        boolean tnt = wantsTnt(args);
        int r = tnt ? 20 : 16;
        for (String a : args) try { r = Math.max(12, Math.min(30, Integer.parseInt(a))); } catch (NumberFormatException ignore) { }
        String want = themeName(args);
        if (want == null) for (String part : name.split(" ")) {   // the random theme picked for the name
            for (SpleefMaps.SpleefTheme t : SpleefMaps.SPLEEF_THEMES) if (!tnt && t.name().equals(part)) want = part;
            for (SpleefMaps.RunTheme t : SpleefMaps.RUN_THEMES) if (tnt && t.name().equals(part)) want = part;
        }
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        Random rnd = new Random();
        SpleefMaps.Made made;
        String themeUsed;
        if (tnt) {
            SpleefMaps.RunTheme th = SpleefMaps.RUN_THEMES[rnd.nextInt(SpleefMaps.RUN_THEMES.length)];
            for (SpleefMaps.RunTheme t : SpleefMaps.RUN_THEMES) if (t.name().equals(want)) th = t;
            made = SpleefMaps.tntRun(w, r, th, rnd);
            themeUsed = th.name();
        } else {
            SpleefMaps.SpleefTheme th = SpleefMaps.SPLEEF_THEMES[rnd.nextInt(SpleefMaps.SPLEEF_THEMES.length)];
            for (SpleefMaps.SpleefTheme t : SpleefMaps.SPLEEF_THEMES) if (t.name().equals(want)) th = t;
            made = SpleefMaps.spleef(w, r, th, rnd);
            themeUsed = th.name();
        }
        // Waiting platform over the top floor.
        int wy = made.top() + 14;
        Build.disc(w, 0, wy - 1, 0, 5.5, Material.LIGHT_BLUE_STAINED_GLASS);
        Build.disc(w, 0, wy - 1, 0, 1.5, Material.SEA_LANTERN);
        var d = map.data();
        d.set("mode", tnt ? TNT_RUN.id() : SPLEEF.id());
        d.set("spawns", List.of(Spots.of(new Location(w, 0.5, made.top() + 1, 0.5))));
        d.set("floor", made.floor().stream().map(Material::name).toList());
        d.set("lowest-floor", (double) made.lowest());
        d.set("theme", themeUsed);
        d.set("shapes", made.shapes());
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
