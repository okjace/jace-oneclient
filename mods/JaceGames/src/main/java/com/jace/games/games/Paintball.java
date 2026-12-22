package com.jace.games.games;

import com.jace.games.Build;
import com.jace.games.JaceGames;
import com.jace.games.MiniGame;
import com.jace.games.Round;
import com.jace.games.Spots;
import com.jace.games.TeamColor;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.PlayMode;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowball;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/** Paintball: two teams throw snowballs. Every hit on an enemy scores; first team to the goal wins. */
public final class Paintball extends MiniGame {
    static final int GOAL = 30;
    static final PlayMode TEAMS = new PlayMode("teams", "Teams", Material.SNOWBALL, "<gray>Red against Blue.\n<gray>First to " + GOAL + " hits wins!");
    static final PlayMode FFA = new PlayMode("ffa", "Free for all", Material.SNOW_BLOCK, "<gray>Everyone against everyone.\n<gray>First to 15 hits wins!");

    public Paintball(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "paintball"; }
    @Override public String name() { return "Paintball"; }
    @Override public Material icon() { return Material.SNOWBALL; }
    @Override public String description() { return "<gray>Snowball fight! Hit the other\n<gray>team to score. First to " + GOAL + " wins."; }
    @Override public String goal() { return "Hit the other team with snowballs!"; }
    @Override public List<String> aliases() { return List.of("snowball", "snowballfight", "pb"); }
    @Override public List<PlayMode> modes() { return List.of(TEAMS, FFA); }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "hits"); }
    @Override public boolean hasBots() { return true; }
    @Override public Material botWeapon() { return Material.SNOWBALL; }

    @Override protected Round newRound(GameMap map, World world, PlayMode mode) { return new PaintRound(this, map, world, mode); }
    @Override protected String defaultMapName(String[] args) { return "Jace Paint Park"; }

    static final class PaintRound extends Round {
        private final List<Location> spawns;
        private final int[] teamScore = new int[2];
        private final java.util.Map<UUID, Integer> score = new java.util.HashMap<>();
        private final java.util.Map<UUID, Long> safeUntil = new java.util.HashMap<>();
        private final java.util.Map<UUID, String> names = new java.util.HashMap<>();   // score key -> name (players and bots)

        PaintRound(Paintball game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            spawns = Spots.all(world, map.data().getStringList("spawns"));
        }

        private boolean teamMode() { return mode == null || mode.id().equals("teams"); }
        private int goal() { return teamMode() ? GOAL : 15; }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return 16; }
        @Override public int teams() { return teamMode() ? 2 : 0; }
        @Override protected boolean pvp() { return false; }   // hits are counted by the snowballs, nobody gets hurt
        @Override protected int timeLimit() { return 6 * 60; }
        @Override protected boolean allowDamage(Player p, EntityDamageEvent e) { return false; }

        @Override
        protected Location spawnFor(Player p, int index) {
            return sideSpawn(p == null || !teamMode() ? -1 : team(p), index);
        }

        private Location sideSpawn(int t, int index) {
            if (spawns.isEmpty()) return waiting;
            if (!teamMode()) t = -1;
            List<Location> side = new ArrayList<>();
            for (int i = 0; i < spawns.size(); i++) if (t < 0 || i % 2 == t) side.add(spawns.get(i));
            if (side.isEmpty()) side = spawns;
            return side.get(Math.floorMod(index + (int) (Math.random() * side.size()), side.size())).clone();
        }

        @Override
        protected void kit(Player p) {
            var inv = p.getInventory();
            inv.setItem(0, new ItemStack(Material.SNOWBALL, 16));
            Color c = teamMode() && team(p) >= 0 ? TeamColor.of(team(p)).leather : Color.fromRGB(0x40C0E0);
            for (Material m : new Material[]{Material.LEATHER_HELMET, Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS}) {
                ItemStack it = unbreakable(new ItemStack(m));
                it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(c); });
                switch (m) {
                    case LEATHER_HELMET -> inv.setHelmet(it);
                    case LEATHER_CHESTPLATE -> inv.setChestplate(it);
                    case LEATHER_LEGGINGS -> inv.setLeggings(it);
                    default -> inv.setBoots(it);
                }
            }
        }

        @Override
        protected void onStart() {
            say("<gray>Throw snowballs at the other " + (teamMode() ? "team" : "players") + ". Every hit scores, first to <white>" + goal() + "</white> wins! Snowballs refill by themselves.");
        }

        @Override
        protected void onSecond() {
            // Refill snowballs: one every second, up to 16.
            for (Player p : alivePlayers()) {
                int have = p.getInventory().all(Material.SNOWBALL).values().stream().mapToInt(ItemStack::getAmount).sum();
                if (have < 16) p.getInventory().addItem(new ItemStack(Material.SNOWBALL, Math.min(2, 16 - have)));
            }
        }

        // ---------------------------------------------------------------- bots: keep some distance and throw

        @Override protected Location botSpawn(com.jace.games.FightBot b, int index) { return sideSpawn(b.team, index); }

        @Override
        public boolean botThink(com.jace.games.FightBot b) {
            org.bukkit.entity.LivingEntity target = b.nearestEnemy(60);
            if (target == null) { b.stop(); return true; }
            Location at = b.body.getLocation();
            double d = target.getLocation().distance(at);
            boolean see = b.body.hasLineOfSight(target);
            int every = b.skill() == 2 ? 3 : b.skill() == 1 ? 5 : 8;   // in bot ticks (1/4 second)
            if (see && d < 26 && b.ticks % every == 0) b.throwAt(target, Snowball.class, 1.5);
            if (!see || d > 16) b.go(target.getLocation());
            else if (d < 7) {   // too close: back off a bit
                org.bukkit.util.Vector away = at.toVector().subtract(target.getLocation().toVector()).setY(0);
                if (away.lengthSquared() > 0.01) b.go(at.clone().add(away.normalize().multiply(5)));
            } else if (b.ticks % 6 == 0) {   // strafe
                org.bukkit.util.Vector side = target.getLocation().toVector().subtract(at.toVector()).setY(0);
                if (side.lengthSquared() > 0.01) b.go(at.clone().add(side.normalize().crossProduct(new org.bukkit.util.Vector(0, 1, 0)).multiply(java.util.concurrent.ThreadLocalRandom.current().nextBoolean() ? 3 : -3)));
            }
            return true;
        }

        /** Who threw or got hit: a player or a bot. */
        private record Who(UUID key, int team, String name, Player player, com.jace.games.FightBot bot) { }

        private Who who(org.bukkit.entity.Entity e) {
            if (e instanceof Player p) return playing(p) ? new Who(p.getUniqueId(), team(p), nameOf(p), p, null) : null;
            if (e == null) return null;
            for (com.jace.games.FightBot b : bots) if (!b.out && b.alive() && b.owns(e.getUniqueId())) return new Who(b.id, b.team, b.display(), null, b);
            return null;
        }

        @Override
        protected void projectileHit(ProjectileHitEvent e) {
            if (!(e.getEntity() instanceof Snowball ball)) return;
            Who shooter = who(ball.getShooter() instanceof org.bukkit.entity.Entity en ? en : null);
            Who victim = who(e.getHitEntity());
            if (shooter == null || victim == null || shooter.key().equals(victim.key())) return;
            if (teamMode() && shooter.team() == victim.team()) return;
            Long safe = safeUntil.get(victim.key());
            if (safe != null && System.currentTimeMillis() < safe) return;
            safeUntil.put(victim.key(), System.currentTimeMillis() + 1500);   // a moment of safety after a hit
            Location vl = e.getHitEntity().getLocation();
            world.spawnParticle(Particle.DUST, vl.add(0, 1.2, 0), 25, 0.3, 0.4, 0.3,
                    new Particle.DustOptions(teamMode() && shooter.team() >= 0 ? TeamColor.of(shooter.team()).leather : Color.AQUA, 1.6f));
            if (shooter.player() != null) shooter.player().playSound(shooter.player().getLocation(), Sound.ENTITY_ARROW_HIT_PLAYER, 1f, 1.2f);
            if (victim.player() != null) victim.player().playSound(victim.player().getLocation(), Sound.ENTITY_PLAYER_HURT, 1f, 1f);
            if (shooter.player() != null && ranked()) plugin.stats().add(shooter.player(), game.id(), "hits");
            names.put(shooter.key(), shooter.name());
            int mine = score.merge(shooter.key(), 1, Integer::sum);
            if (teamMode()) {
                int t = shooter.team();
                if (t >= 0 && ++teamScore[t] >= goal()) { endTeam(t); return; }
            } else if (mine >= goal()) {
                if (shooter.player() != null) end(List.of(shooter.player()), null);
                else end(List.of(), shooter.name() + " <gold>won!");
                return;
            }
            // Sent back to their side.
            Location back = sideSpawn(victim.team(), (int) (Math.random() * 8));
            if (victim.player() != null) {
                victim.player().teleportAsync(back);
                victim.player().sendActionBar(com.jace.core.Msg.parse("<red>Splat! <gray>Hit by " + shooter.name()));
            } else victim.bot().body.teleport(back);
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>First to: <green>" + goal());
            if (teamMode()) {
                l.add(TeamColor.of(0).tag() + "<white>: " + teamScore[0]);
                l.add(TeamColor.of(1).tag() + "<white>: " + teamScore[1]);
            } else {
                score.entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(5)
                        .forEach(en -> l.add("<white>" + names.getOrDefault(en.getKey(), "?") + "<white>: <green>" + en.getValue()));
            }
            return l;
        }

        @Override
        protected void timeUp() {
            if (teamMode()) {
                if (teamScore[0] == teamScore[1]) end(List.of(), "<yellow>Time's up! It's a tie.");
                else endTeam(teamScore[0] > teamScore[1] ? 0 : 1);
                return;
            }
            UUID best = score.entrySet().stream().max(java.util.Map.Entry.comparingByValue()).map(java.util.Map.Entry::getKey).orElse(null);
            Player bp = best == null ? null : org.bukkit.Bukkit.getPlayer(best);
            if (bp == null && best != null) end(List.of(), names.getOrDefault(best, "A bot") + " <gold>won!");
            else end(bp == null ? List.of() : List.of(bp), null);
        }
    }

    /** /paintball makemap: a snowy park with cover (walls, crates, trees) and a base on each side. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        Random rnd = new Random();
        int y = 64, hx = 30, hz = 20;
        Build.box(w, -hx - 2, y - 3, -hz - 2, hx + 2, y - 1, hz + 2, Material.DIRT);
        Build.box(w, -hx, y - 1, -hz, hx, y - 1, hz, Material.SNOW_BLOCK);
        // Fence and barrier wall around the park.
        for (int x = -hx - 1; x <= hx + 1; x++) for (int z = -hz - 1; z <= hz + 1; z++) {
            if (Math.abs(x) != hx + 1 && Math.abs(z) != hz + 1) continue;
            Build.set(w, x, y, z, Material.SPRUCE_FENCE);
            for (int h = 1; h <= 4; h++) Build.set(w, x, y + h, z, Material.BARRIER);
        }
        // Middle line of ice.
        for (int z = -hz; z <= hz; z++) Build.set(w, 0, y - 1, z, Material.PACKED_ICE);
        // Cover, mirrored on both sides so it's fair.
        for (int i = 0; i < 16; i++) {
            int x = 4 + rnd.nextInt(hx - 8), z = -hz + 2 + rnd.nextInt(hz * 2 - 4), kind = rnd.nextInt(3);
            for (int side : new int[]{1, -1}) {
                int cx = x * side, cz = z * side;
                switch (kind) {
                    case 0 -> { int len = 3 + rnd.nextInt(3); for (int k = 0; k < len; k++) for (int h = 0; h < 2; h++) Build.set(w, cx, y + h, cz + k * side, Material.SNOW_BLOCK); }
                    case 1 -> Build.box(w, cx, y, cz, cx + side, y + 1, cz + side, Material.SPRUCE_PLANKS);
                    default -> Build.tree(w, cx, y, cz, Material.SPRUCE_LOG, Material.SPRUCE_LEAVES, rnd);
                }
            }
        }
        // Bases: a colored floor with a low wall.
        List<String> spawns = new ArrayList<>();
        for (int t = 0; t < 2; t++) {
            int side = t == 0 ? -1 : 1, bx = side * (hx - 4);
            Build.box(w, bx - 3, y - 1, -5, bx + 3, y - 1, 5, TeamColor.of(t).concrete);
            for (int k = 0; k < 4; k++) {
                Location l = new Location(w, bx + 0.5, y, -3.5 + k * 2.5, side < 0 ? -90 : 90, 0);
                spawns.add(Spots.of(l));
            }
        }
        // Spawns alternate red, blue for the team picker (i % 2 == team).
        List<String> ordered = new ArrayList<>();
        for (int i = 0; i < 4; i++) { ordered.add(spawns.get(i)); ordered.add(spawns.get(4 + i)); }
        int wy = y + 14;
        Build.disc(w, 0, wy - 1, 0, 5.5, Material.LIGHT_BLUE_STAINED_GLASS);
        Build.disc(w, 0, wy - 1, 0, 1.5, Material.SEA_LANTERN);
        var d = map.data();
        d.set("spawns", ordered);
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
