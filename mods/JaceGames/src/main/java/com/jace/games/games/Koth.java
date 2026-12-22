package com.jace.games.games;

import com.jace.games.Build;
import com.jace.games.FightBot;
import com.jace.games.JaceGames;
import com.jace.games.MiniGame;
import com.jace.games.Round;
import com.jace.games.Spots;
import com.jace.games.TeamColor;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.PlayMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.Set;
import java.util.UUID;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/** King of the Hill: hold the hill to score. Respawns are on. First to 100 points wins. */
public final class Koth extends MiniGame {
    static final PlayMode TEAMS = new PlayMode("teams", "Red vs Blue", Material.RED_BANNER, "<gray>Two teams fight over the hill.\n<gray>Bots fill empty spots.");
    static final PlayMode FFA = new PlayMode("ffa", "Free for All", Material.GOLDEN_HELMET, "<gray>Everyone for themselves.\n<gray>Be the king!");
    static final int GOAL = 100;

    public Koth(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "koth"; }
    @Override public String name() { return "King of the Hill"; }
    @Override public Material icon() { return Material.GOLDEN_HELMET; }
    @Override public String description() { return "<gray>Stand on the hill to score points.\n<gray>First to " + GOAL + " wins!"; }
    @Override public String goal() { return "Hold the hill! First to " + GOAL + " points wins."; }
    @Override public List<String> aliases() { return List.of("kingofthehill", "hill"); }
    @Override public List<PlayMode> modes() { return List.of(TEAMS, FFA); }
    @Override public boolean hasBots() { return true; }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "kills", "deaths", "points"); }
    @Override protected List<Tool> extraTools() { return List.of(new Tool("hill", Material.BEACON, "Hill", "<gray>Right-click the middle of the hill.", false)); }

    @Override public boolean pvp() { return true; }

    @Override protected Round newRound(GameMap map, World world, PlayMode mode) { return new HillRound(this, map, world, mode); }
    @Override protected String defaultMapName(String[] args) { return modern(args) ? "Jace Skyline Hill" : "Jace Hilltop"; }

    static final class HillRound extends Round {
        private final List<Location> spawns;
        private final Location hill;
        private final double radius;
        private final int[] teamScore = new int[2];
        private final Map<UUID, Integer> score = new HashMap<>();
        private String holder = "<gray>nobody";

        HillRound(Koth game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            spawns = Spots.all(world, map.data().getStringList("spawns"));
            Location h = Spots.parse(world, map.data().getString("hill"));
            hill = h != null ? h : waiting.clone();
            radius = map.data().getDouble("hill-radius", 3.5);
        }

        private boolean teamMode() { return mode == null || mode.id().equals("teams"); }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return 8; }
        @Override public int teams() { return teamMode() ? 2 : 0; }
        @Override protected boolean respawns() { return true; }
        @Override protected int respawnSeconds() { return 4; }
        @Override protected int timeLimit() { return 8 * 60; }

        /** The spawn point farthest from any enemy (so nobody gets spawn-camped). */
        private Location safest(List<Location> options, int team, org.bukkit.entity.Entity self) {
            Location best = null;
            double bestD = -1;
            List<LivingEntity> enemies = enemiesOf(team, self);
            for (Location o : options) {
                double d = 1e9;
                for (LivingEntity e : enemies) if (e.getWorld().equals(o.getWorld())) d = Math.min(d, e.getLocation().distanceSquared(o));
                d += java.util.concurrent.ThreadLocalRandom.current().nextDouble(20);
                if (d > bestD) { bestD = d; best = o; }
            }
            return best == null ? waiting : best.clone();
        }

        private List<Location> sideOf(int team) {
            if (!teamMode() || team < 0) return spawns;
            List<Location> mine = new ArrayList<>();
            for (int i = 0; i < spawns.size(); i++) if (i % 2 == team) mine.add(spawns.get(i));
            return mine.isEmpty() ? spawns : mine;
        }

        @Override
        protected Location spawnFor(Player p, int index) {
            if (spawns.isEmpty()) return waiting;
            int team = p == null ? -1 : team(p);
            List<Location> side = sideOf(team);
            if (seconds == 0) return side.get(Math.floorMod(index, side.size())).clone();   // the start: spread out
            return safest(side, team, p);
        }

        @Override
        protected Location botSpawn(FightBot b, int index) {
            if (spawns.isEmpty()) return waiting;
            List<Location> side = sideOf(b.team);
            if (seconds == 0) return side.get(Math.floorMod(index, side.size())).clone();
            return safest(side, b.team, b.body);
        }

        @Override
        public Location botGoal(FightBot b) { return hill; }

        @Override
        protected void kit(Player p) {
            var inv = p.getInventory();
            inv.setItem(0, unbreakable(new ItemStack(Material.STONE_SWORD)));
            inv.setItem(1, unbreakable(new ItemStack(Material.BOW)));
            inv.setItem(9, new ItemStack(Material.ARROW, 16));
            inv.setItem(2, new ItemStack(Material.COOKED_BEEF, 8));
            Color c = teamMode() && team(p) >= 0 ? TeamColor.of(team(p)).leather : Color.fromRGB(0xE0B040);
            inv.setChestplate(dyed(Material.LEATHER_CHESTPLATE, c));
            inv.setLeggings(dyed(Material.LEATHER_LEGGINGS, c));
            inv.setBoots(dyed(Material.LEATHER_BOOTS, c));
            inv.setHelmet(unbreakable(new ItemStack(Material.CHAINMAIL_HELMET)));
        }

        private static ItemStack dyed(Material m, Color c) {
            ItemStack it = unbreakable(new ItemStack(m));
            it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(c); });
            return it;
        }

        @Override
        protected void onStart() {
            say("<gray>Stand inside the <gold>gold ring</gold> to score. Only one " + (teamMode() ? "team" : "player") + " on the hill scores!");
        }

        @Override
        protected boolean allowDamage(Player p, EntityDamageEvent e) {
            return e.getCause() != EntityDamageEvent.DamageCause.FALL || e.getDamage() > 6;
        }

        private boolean onHill(LivingEntity e) {
            Location l = e.getLocation();
            if (!l.getWorld().equals(hill.getWorld())) return false;
            double dx = l.getX() - hill.getX(), dz = l.getZ() - hill.getZ();
            return dx * dx + dz * dz <= radius * radius && Math.abs(l.getY() - hill.getY()) < 3;
        }

        @Override
        protected void onTick() {
            if (ticks % 2 != 0) return;
            // Gold ring on the hill.
            for (int i = 0; i < 20; i++) {
                double a = Math.PI * 2 * i / 20 + ticks * 0.05;
                world.spawnParticle(Particle.DUST, hill.clone().add(Math.cos(a) * radius, 0.2, Math.sin(a) * radius), 1, 0, 0, 0, 0,
                        new Particle.DustOptions(Color.fromRGB(0xFFC83D), 1.4f));
            }
        }

        @Override
        protected void onSecond() {
            Set<Integer> teamsOn = new HashSet<>();
            List<Player> peopleOn = new ArrayList<>();
            List<FightBot> botsOn = new ArrayList<>();
            for (Player p : alivePlayers()) if (p.getGameMode() != org.bukkit.GameMode.SPECTATOR && onHill(p)) { peopleOn.add(p); teamsOn.add(team(p)); }
            for (FightBot b : bots) if (!b.out && b.alive() && onHill(b.body)) { botsOn.add(b); teamsOn.add(b.team); }
            int count = peopleOn.size() + botsOn.size();
            if (count == 0) { holder = "<gray>nobody"; return; }
            if (teamMode()) {
                if (teamsOn.size() > 1) { holder = "<red>contested!"; return; }
                int t = teamsOn.iterator().next();
                if (t < 0 || t > 1) return;
                teamScore[t]++;
                holder = TeamColor.of(t).tag();
                for (Player p : peopleOn) { p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.4f, 1.2f + teamScore[t] / 200f); if (ranked()) plugin.stats().add(p, game.id(), "points"); }
                if (teamScore[t] == GOAL - 20) say(TeamColor.of(t).tag() + " <gray>needs <white>20</white> more points!");
                if (teamScore[t] >= GOAL) endTeam(t);
                return;
            }
            if (count > 1) { holder = "<red>contested!"; return; }
            if (!peopleOn.isEmpty()) {
                Player p = peopleOn.get(0);
                int s = score.merge(p.getUniqueId(), 1, Integer::sum);
                holder = "<white>" + p.getName();
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_PLING, 0.4f, 1.2f + s / 200f);
                if (ranked()) plugin.stats().add(p, game.id(), "points");
                if (s >= GOAL) end(List.of(p), null);
            } else {
                FightBot b = botsOn.get(0);
                b.score++;
                holder = b.display();
                if (b.score >= GOAL) end(List.of(), b.display() + " <gold>won!");
            }
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>Hill: " + holder);
            l.add(" ");
            if (teamMode()) {
                for (int t = 0; t < 2; t++) l.add(TeamColor.of(t).tag() + "<white>: <green>" + teamScore[t] + "<dark_gray>/" + GOAL);
            } else {
                List<String[]> rows = new ArrayList<>();
                for (Player p : online()) rows.add(new String[] {"<white>" + p.getName(), String.valueOf(score.getOrDefault(p.getUniqueId(), 0))});
                for (FightBot b : bots) rows.add(new String[] {b.display(), String.valueOf(b.score)});
                rows.sort((a, b) -> Integer.parseInt(b[1]) - Integer.parseInt(a[1]));
                for (int i = 0; i < Math.min(6, rows.size()); i++) l.add(rows.get(i)[0] + "<white>: <green>" + rows.get(i)[1]);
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
            Player best = null;
            int bs = -1;
            for (Player p : online()) { int s = score.getOrDefault(p.getUniqueId(), 0); if (s > bs) { bs = s; best = p; } }
            for (FightBot b : bots) if (b.score > bs) { end(List.of(), "<yellow>Time's up! " + b.display() + " <gold>won with " + b.score + " points."); return; }
            end(best == null ? List.of() : List.of(best), null);
        }
    }

    // ---------------------------------------------------------------- map maker

    private static boolean modern(String[] args) {
        for (String a : args) if (a.equalsIgnoreCase("modern") || a.equalsIgnoreCase("skyline")) return true;
        return false;
    }

    /** /koth makemap [modern] — a stepped hill in the middle of a field, spawns around the edge. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        Random rnd = new Random();
        int y = 64, r = 30;
        boolean modern = modern(args);
        Build.disc(w, 0, y - 1, 0, r + 4, modern ? Material.LIGHT_GRAY_CONCRETE : Material.DIRT);
        Build.disc(w, 0, y, 0, r + 4, modern ? Material.WHITE_CONCRETE : Material.GRASS_BLOCK);
        if (modern) {
            // Light strips across the field.
            for (int x = -r - 4; x <= r + 4; x++) for (int z = -r - 4; z <= r + 4; z++)
                if ((Math.floorMod(x, 8) == 0 || Math.floorMod(z, 8) == 0) && x * x + z * z <= (r + 4) * (r + 4)) Build.set(w, x, y, z, Material.LIGHT_GRAY_CONCRETE);
        }
        // Stepped hill.
        Material[] steps = modern ? new Material[] {Material.SMOOTH_QUARTZ, Material.LIGHT_BLUE_CONCRETE, Material.SMOOTH_QUARTZ, Material.WHITE_CONCRETE}
                : new Material[] {Material.STONE_BRICKS, Material.POLISHED_ANDESITE, Material.STONE_BRICKS, Material.SMOOTH_STONE};
        for (int i = 0; i < 4; i++) Build.disc(w, 0, y + 1 + i, 0, 9 - i * 2, steps[i]);
        int top = y + 4;
        Build.disc(w, 0, top, 0, 3.5, Material.GOLD_BLOCK);
        Build.set(w, 0, top, 0, Material.BEACON);
        Build.box(w, -1, top - 1, -1, 1, top - 1, 1, Material.IRON_BLOCK);
        // Walls / cover around the field.
        for (int i = 0; i < 12; i++) {
            double a = Math.PI * 2 * i / 12 + 0.26;
            int cx = (int) Math.round(Math.cos(a) * 17), cz = (int) Math.round(Math.sin(a) * 17);
            Build.box(w, cx - 1, y + 1, cz, cx + 1, y + 2, cz, modern ? (i % 2 == 0 ? Material.WHITE_CONCRETE : Material.LIGHT_BLUE_STAINED_GLASS)
                    : i % 2 == 0 ? Material.COBBLESTONE_WALL : Material.OAK_LEAVES);
            if (modern) Build.set(w, cx, y + 3, cz, Material.SEA_LANTERN);
        }
        for (int i = 0; i < 10; i++) {
            double a = rnd.nextDouble() * Math.PI * 2;
            int tx = (int) Math.round(Math.cos(a) * (r + 1)), tz = (int) Math.round(Math.sin(a) * (r + 1));
            if (modern) Build.post(w, tx, y + 1, tz, Material.QUARTZ_PILLAR, Material.END_ROD, 3);
            else Build.tree(w, tx, y + 1, tz, Material.OAK_LOG, Material.OAK_LEAVES, rnd);
        }
        for (int a = 0; a < 360; a += 2) {
            double rad = Math.toRadians(a);
            int x = (int) Math.round(Math.cos(rad) * (r + 5)), z = (int) Math.round(Math.sin(rad) * (r + 5));
            for (int h = 0; h <= 6; h++) Build.set(w, x, y + h, z, h < 2 ? (modern ? (h == 0 ? Material.SMOOTH_QUARTZ : Material.WHITE_STAINED_GLASS) : Material.MOSSY_STONE_BRICKS) : Material.BARRIER);
        }
        // Spawns: even = Red side (north), odd = Blue side (south).
        List<String> spawns = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            int x = -12 + i * 8;
            Location red = new Location(w, x + 0.5, y + 1, -r + 2.5, 0, 0), blue = new Location(w, x + 0.5, y + 1, r - 1.5, 180, 0);
            spawns.add(Spots.of(red));
            spawns.add(Spots.of(blue));
            Build.set(w, x, y, -r + 2, Material.RED_CONCRETE);
            Build.set(w, x, y, r - 2, Material.BLUE_CONCRETE);
        }
        int wy = y + 22;
        Build.disc(w, 0, wy - 1, 0, 5.5, modern ? Material.LIGHT_BLUE_STAINED_GLASS : Material.GLASS);
        var d = map.data();
        d.set("spawns", spawns);
        d.set("hill", Spots.of(new Location(w, 0.5, top + 1, 0.5)));
        d.set("hill-radius", 3.5);
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
