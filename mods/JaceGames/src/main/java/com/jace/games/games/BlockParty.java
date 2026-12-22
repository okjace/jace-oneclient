package com.jace.games.games;

import com.jace.core.Msg;
import com.jace.games.Build;
import com.jace.games.JaceGames;
import com.jace.games.MiniGame;
import com.jace.games.Round;
import com.jace.games.Spots;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import java.util.ArrayList;
import java.util.List;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.title.Title;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.ItemStack;

/** Block Party: a color is called, get onto it before the rest of the floor disappears. Gets faster every round. */
public final class BlockParty extends MiniGame {
    static final Material[] COLORS = {Material.RED_CONCRETE, Material.ORANGE_CONCRETE, Material.YELLOW_CONCRETE, Material.LIME_CONCRETE,
            Material.GREEN_CONCRETE, Material.CYAN_CONCRETE, Material.LIGHT_BLUE_CONCRETE, Material.BLUE_CONCRETE, Material.PURPLE_CONCRETE,
            Material.MAGENTA_CONCRETE, Material.PINK_CONCRETE, Material.WHITE_CONCRETE, Material.BLACK_CONCRETE, Material.BROWN_CONCRETE};
    static final String[] NAMES = {"<red>RED", "<gold>ORANGE", "<yellow>YELLOW", "<green>LIME", "<dark_green>GREEN", "<dark_aqua>CYAN",
            "<aqua>LIGHT BLUE", "<blue>BLUE", "<dark_purple>PURPLE", "<light_purple>MAGENTA", "<#ff9ecf>PINK", "<white>WHITE", "<dark_gray>BLACK", "<#8b5a2b>BROWN"};

    public BlockParty(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "blockparty"; }
    @Override public String name() { return "Block Party"; }
    @Override public Material icon() { return Material.MAGENTA_GLAZED_TERRACOTTA; }
    @Override public String description() { return "<gray>A color is called: stand on it\n<gray>before the floor drops away!"; }
    @Override public String goal() { return "Get on the called color before the floor vanishes!"; }
    @Override public List<String> aliases() { return List.of("bp", "blockparty"); }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "rounds"); }
    @Override protected int minSpawns() { return 1; }
    @Override public boolean hasBots() { return true; }
    @Override public Material botWeapon() { return Material.AIR; }

    @Override protected Round newRound(GameMap map, World world, com.jace.worlds.PlayMode mode) { return new PartyRound(this, map, world); }
    @Override protected String defaultMapName(String[] args) { return "Jace Disco Floor"; }

    static final class PartyRound extends Round {
        private final Location center;
        private final int half;
        private int step;            // 0 = dancing (color shown), 1 = floor gone, 2 = back
        private int timer;           // in game-quarter-seconds (onTick runs every 5 ticks)
        private int roundNo;
        private int color = -1;
        private final Random rnd = new Random();

        PartyRound(BlockParty game, GameMap map, World world) {
            super(game, map, world, null);
            Location c = Spots.parse(world, map.data().getString("floor"));
            center = c != null ? c : waiting.clone().add(0, -10, 0);
            half = map.data().getInt("half", 16);
        }

        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return 20; }
        @Override protected boolean pvp() { return false; }
        @Override protected double voidY() { return center.getY() - 6; }
        @Override protected int timeLimit() { return 10 * 60; }
        @Override protected boolean allowDamage(Player p, EntityDamageEvent e) { return false; }

        @Override
        protected Location spawnFor(Player p, int index) {
            double a = index * 2.399, r = 2 + Math.sqrt(index) * 2.5;
            return center.clone().add(0.5 + Math.cos(a) * r, 1, 0.5 + Math.sin(a) * r);
        }

        @Override
        protected void onStart() {
            paint();
            say("<gray>Watch your hotbar and the title: <white>get onto that color</white> before the rest of the floor drops!");
            nextColor();
        }

        // ---------------------------------------------------------------- bots: find the color (late or wrong sometimes)

        /** What a bot does this round: when it starts moving (timer value) and where to. */
        private static final class Plan { int round; int moveAt; Location spot; }

        @Override
        public boolean botThink(com.jace.games.FightBot b) {
            if (step != 0) { b.stop(); return true; }
            Plan plan = b.memory instanceof Plan pl && pl.round == roundNo ? pl : null;
            if (plan == null) {
                plan = new Plan();
                plan.round = roundNo;
                double react = b.skill() == 2 ? 0.12 : b.skill() == 1 ? 0.3 : 0.45;      // part of the time spent "thinking"
                double wrong = (b.skill() == 2 ? 0.03 : b.skill() == 1 ? 0.1 : 0.22) + roundNo * 0.01;
                int total = danceQuarters();
                plan.moveAt = total - (int) Math.round(total * react * (0.7 + rnd.nextDouble() * 0.6));
                int want = rnd.nextDouble() < wrong ? rnd.nextInt(COLORS.length) : color;
                plan.spot = nearestColor(b.body.getLocation(), want);
                b.memory = plan;
            }
            if (timer > plan.moveAt || plan.spot == null) { b.stop(); return true; }
            if (plan.spot.distanceSquared(b.body.getLocation()) > 0.6) b.go(plan.spot); else b.stop();
            return true;
        }

        /** The middle of the nearest floor block of this color, or null. */
        private Location nearestColor(Location from, int c) {
            Location best = null;
            double bestD = Double.MAX_VALUE;
            for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
                var blk = world.getBlockAt(center.getBlockX() + x, center.getBlockY(), center.getBlockZ() + z);
                if (blk.getType() != COLORS[c]) continue;
                Location l = blk.getLocation().add(0.5, 1, 0.5);
                double d = l.distanceSquared(from);
                if (d < bestD) { bestD = d; best = l; }
            }
            return best;
        }

        /** Seconds to find the color: 5 at first, down to 1.25. */
        private int danceQuarters() { return Math.max(5, 20 - roundNo * 2); }

        private void nextColor() {
            roundNo++;
            color = pickColorOnFloor();
            step = 0;
            timer = danceQuarters();
            ItemStack it = new ItemStack(COLORS[color]);
            it.editMeta(m -> m.displayName(Msg.parse("<bold>" + NAMES[color])));
            for (Player p : alivePlayers()) {
                for (int i = 0; i < 9; i++) p.getInventory().setItem(i, it.clone());
                p.showTitle(Title.title(Msg.parse("<bold>" + NAMES[color]), Msg.parse("<gray>Round " + roundNo),
                        Title.Times.times(java.time.Duration.ZERO, java.time.Duration.ofMillis(timer * 250L), java.time.Duration.ofMillis(200))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_BELL, 1f, 1f + roundNo * 0.03f);
            }
        }

        private int pickColorOnFloor() {
            for (int tries = 0; tries < 20; tries++) {
                int x = rnd.nextInt(half * 2 + 1) - half, z = rnd.nextInt(half * 2 + 1) - half;
                Material m = world.getBlockAt(center.getBlockX() + x, center.getBlockY(), center.getBlockZ() + z).getType();
                for (int i = 0; i < COLORS.length; i++) if (COLORS[i] == m) return i;
            }
            return rnd.nextInt(COLORS.length);
        }

        @Override
        protected void onTick() {
            if (--timer > 0) {
                if (step == 0 && timer % 4 == 0) for (Player p : alivePlayers()) p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 0.6f, 1.5f);
                return;
            }
            if (step == 0) {          // drop everything but the color
                for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
                    var b = world.getBlockAt(center.getBlockX() + x, center.getBlockY(), center.getBlockZ() + z);
                    if (b.getType() != COLORS[color]) com.jace.games.Round.recorded(b, Material.AIR);
                }
                for (Player p : alivePlayers()) { p.getInventory().clear(); p.playSound(p.getLocation(), Sound.ENTITY_GENERIC_EXPLODE, 0.5f, 1.6f); }
                step = 1;
                timer = 12;   // 3 seconds to fall
            } else if (step == 1) {
                for (Player p : alivePlayers()) if (plugin.stats() != null && ranked()) plugin.stats().add(p, game.id(), "rounds");
                paint();
                step = 2;
                timer = 6;
            } else nextColor();
        }

        /** A fresh pattern: blobs, stripes, rings or checks in random colors. */
        private void paint() {
            int kind = rnd.nextInt(4), size = 2 + rnd.nextInt(3);
            int[] palette = new int[6 + rnd.nextInt(5)];
            for (int i = 0; i < palette.length; i++) palette[i] = rnd.nextInt(COLORS.length);
            double ox = rnd.nextDouble() * 100, oz = rnd.nextDouble() * 100;
            for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) {
                int k = switch (kind) {
                    case 0 -> Math.floorDiv(x, size) + Math.floorDiv(z, size) * 3;
                    case 1 -> Math.floorDiv(x + z, size + 1);
                    case 2 -> (int) (Math.sqrt(x * x + z * z) / size);
                    default -> (int) ((Math.sin((x + ox) / (size + 1.5)) + Math.cos((z + oz) / (size + 1.5))) * 3);
                };
                com.jace.games.Round.recorded(world.getBlockAt(center.getBlockX() + x, center.getBlockY(), center.getBlockZ() + z), COLORS[palette[Math.floorMod(k, palette.length)]]);
            }
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>Round: <green>" + roundNo);
            l.add("<white>Players left: <green>" + aliveCount());
            if (color >= 0) l.add("<white>Color: <bold>" + NAMES[color]);
            return l;
        }

        @Override
        protected void timeUp() { end(alivePlayers(), "<yellow>Time's up! Everyone still dancing wins."); }
    }

    /** /blockparty makemap: a disco floor with light walls and a DJ booth. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        int y = 70, half = 16, R = half + 3;
        Random rnd = new Random();
        for (int x = -half; x <= half; x++) for (int z = -half; z <= half; z++) Build.set(w, x, y, z, COLORS[rnd.nextInt(COLORS.length)]);
        // Walls: dark glass with light strips, open at the top; barrier ring to keep players on the floor area.
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            boolean edge = Math.abs(x) == R || Math.abs(z) == R;
            boolean rim = Math.abs(x) == half + 1 || Math.abs(z) == half + 1;
            if (rim && Math.abs(x) <= half + 1 && Math.abs(z) <= half + 1) for (int h = 1; h <= 4; h++) Build.set(w, x, y + h, z, Material.BARRIER);
            if (!edge) continue;
            for (int h = -8; h <= 10; h++) Build.set(w, x, y + h, z, (h % 4 == 0) ? Material.SEA_LANTERN : Material.BLACK_STAINED_GLASS);
        }
        // Dark pit under the floor with a soft landing that counts as out.
        Build.box(w, -R, y - 9, -R, R, y - 9, R, Material.BLACK_CONCRETE);
        // DJ booth on one side, a ring of lights overhead.
        Build.box(w, -3, y + 1, R - 2, 3, y + 2, R - 1, Material.POLISHED_BLACKSTONE);
        Build.set(w, 0, y + 3, R - 2, Material.JUKEBOX);
        for (int k = 0; k < 12; k++) {
            double a = Math.PI / 6 * k;
            Build.set(w, (int) Math.round(Math.cos(a) * (half - 2)), y + 12, (int) Math.round(Math.sin(a) * (half - 2)), Material.GLOWSTONE);
        }
        int wy = y + 16;
        Build.disc(w, 0, wy - 1, 0, 5.5, Material.PURPLE_STAINED_GLASS);
        Build.disc(w, 0, wy - 1, 0, 1.5, Material.SEA_LANTERN);
        var d = map.data();
        d.set("floor", Spots.of(new Location(w, 0, y, 0)));
        d.set("half", half);
        d.set("spawns", List.of(Spots.of(new Location(w, 0.5, y + 1, 0.5))));
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
