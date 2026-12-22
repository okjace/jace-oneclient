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
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.Chest;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.ItemStack;

/** SkyWars: everyone starts on their own island with chests. Loot, bridge to the middle, be the last one standing. */
public final class SkyWars extends MiniGame {
    private static final PlayMode SOLO = new PlayMode("solo", "Solo", Material.IRON_SWORD, "<gray>One player per island.\n<gray>Everyone for themselves!");
    private static final PlayMode DOUBLES = new PlayMode("doubles", "Doubles", Material.DIAMOND_SWORD, "<gray>Two players per island,\n<gray>teams of two.");

    public SkyWars(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "skywars"; }
    @Override public String name() { return "SkyWars"; }
    @Override public Material icon() { return Material.FEATHER; }
    @Override public String description() { return "<gray>Loot your island, bridge to the middle\n<gray>and be the last one standing!"; }
    @Override public String goal() { return "Loot the chests and be the last one standing!"; }
    @Override public List<String> aliases() { return List.of("sw"); }
    @Override public List<PlayMode> modes() { return List.of(SOLO, DOUBLES); }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "kills", "deaths"); }

    @Override public boolean pvp() { return true; }
    @Override public boolean hasBots() { return true; }
    @Override public Material botWeapon() { return Material.STONE_SWORD; }

    @Override
    protected Round newRound(GameMap map, World world, PlayMode mode) { return new SkyRound(this, map, world, mode); }

    @Override
    protected String defaultMapName(String[] args) {
        return "Jace " + theme(args).name + " Skies";
    }

    // ---------------------------------------------------------------- the round

    static final class SkyRound extends Round {
        private final List<Location> spawns;
        private final Map<UUID, Integer> kills = new HashMap<>();

        SkyRound(SkyWars game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            this.spawns = Spots.all(world, map.data().getStringList("spawns"));
        }

        private boolean doubles() { return mode != null && mode.id().equals("doubles"); }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return spawns.size() * (doubles() ? 2 : 1); }
        @Override public int teams() { return doubles() ? spawns.size() : 0; }
        @Override protected GameMode playMode() { return GameMode.SURVIVAL; }
        @Override protected boolean canBreak(Player p, Block b) { return b.getType() != Material.BEDROCK; }
        @Override protected boolean canPlace(Player p, Block b) { return true; }
        @Override protected boolean hunger() { return true; }
        @Override protected boolean canDrop() { return true; }
        @Override protected int timeLimit() { return 10 * 60; }

        @Override
        protected double voidY() {
            double low = waiting.getY();
            for (Location l : spawns) low = Math.min(low, l.getY());
            return low - 25;
        }

        @Override
        protected Location spawnFor(Player p, int index) {
            if (spawns.isEmpty()) return waiting;
            int island = doubles() && p != null ? Math.max(0, team(p)) : index;
            return spawns.get(Math.floorMod(island, spawns.size())).clone();
        }

        // ---------------------------------------------------------------- bots: wait out the loot time, then bridge over and fight

        @Override
        protected Location botSpawn(com.jace.games.FightBot b, int index) {
            if (spawns.isEmpty()) return waiting;
            return spawns.get(Math.floorMod(doubles() ? Math.max(0, b.team) : index, spawns.size())).clone();
        }

        @Override protected void setupBot(com.jace.games.FightBot b) { b.bridgeBlock = Material.OAK_PLANKS; }
        @Override public boolean botMayPlace(com.jace.games.FightBot b, Block block) { return seconds >= 5; }

        @Override
        public boolean botThink(com.jace.games.FightBot b) {
            if (seconds < 7 - b.skill()) { b.stop(); return true; }   // "looting" first (harder bots leave sooner)
            return false;
        }

        @Override
        protected void onStart() {
            fillChests();
            say("<gray>You have <white>5 seconds</white> before fighting starts. Loot fast!");
        }

        @Override
        protected boolean allowDamage(Player p, EntityDamageEvent e) {
            return seconds >= 5 || e.getCause() == EntityDamageEvent.DamageCause.VOID;
        }

        @Override
        protected void onKill(Player killer, Player victim) {
            kills.merge(killer.getUniqueId(), 1, Integer::sum);
        }

        @Override
        protected void onSecond() {
            if (seconds == 5) say("<red><bold>Fighting is on!");
            if (seconds == 4 * 60) { fillChests(); say("<gold><bold>Chests refilled!"); }
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add("<white>Players left: <green>" + aliveCount());
            l.add("<white>Refill: <green>" + (seconds < 240 ? (240 - seconds) / 60 + ":" + String.format("%02d", (240 - seconds) % 60) : "done"));
            return l;
        }

        @Override
        protected void timeUp() {
            end(alivePlayers(), "<yellow>Time's up! Everyone still alive wins.");
        }

        /** Fills every chest: island chests get basic gear, middle chests better gear. */
        private void fillChests() {
            Random r = ThreadLocalRandom.current();
            List<Location> middle = Spots.all(world, map.data().getStringList("middle-chests"));
            List<Location> chests = Spots.all(world, map.data().getStringList("chests"));
            if (chests.isEmpty() && middle.isEmpty()) chests = findChests();
            for (Location l : chests) fill(l.getBlock(), false, r);
            for (Location l : middle) fill(l.getBlock(), true, r);
        }

        /** Maps made by hand: every chest near a spawn point or the middle. */
        private List<Location> findChests() {
            List<Location> out = new ArrayList<>();
            for (Location s : spawns) {
                for (int cx = (s.getBlockX() >> 4) - 2; cx <= (s.getBlockX() >> 4) + 2; cx++)
                    for (int cz = (s.getBlockZ() >> 4) - 2; cz <= (s.getBlockZ() >> 4) + 2; cz++)
                        for (var te : world.getChunkAt(cx, cz).getTileEntities()) if (te instanceof Chest && !out.contains(te.getLocation())) out.add(te.getLocation());
            }
            return out;
        }

        private static void fill(Block b, boolean good, Random r) {
            if (!(b.getState() instanceof Chest chest)) return;
            Inventory inv = chest.getBlockInventory();
            inv.clear();
            List<ItemStack> loot = new ArrayList<>();
            loot.add(new ItemStack(r.nextBoolean() ? Material.STONE : Material.OAK_PLANKS, 24 + r.nextInt(24)));
            if (r.nextInt(3) > 0) loot.add(new ItemStack(good ? Material.IRON_SWORD : (r.nextBoolean() ? Material.STONE_SWORD : Material.WOODEN_SWORD)));
            Material[][] armor = good
                    ? new Material[][] {{Material.IRON_HELMET, Material.DIAMOND_HELMET}, {Material.IRON_CHESTPLATE, Material.DIAMOND_CHESTPLATE}, {Material.IRON_LEGGINGS}, {Material.IRON_BOOTS, Material.DIAMOND_BOOTS}}
                    : new Material[][] {{Material.LEATHER_HELMET, Material.CHAINMAIL_HELMET}, {Material.CHAINMAIL_CHESTPLATE, Material.IRON_CHESTPLATE}, {Material.LEATHER_LEGGINGS, Material.CHAINMAIL_LEGGINGS}, {Material.IRON_BOOTS, Material.LEATHER_BOOTS}};
            for (int i = 0; i < 2; i++) { Material[] pick = armor[r.nextInt(armor.length)]; loot.add(new ItemStack(pick[r.nextInt(pick.length)])); }
            if (r.nextInt(3) == 0) loot.add(new ItemStack(Material.BOW));
            if (r.nextInt(2) == 0) loot.add(new ItemStack(Material.ARROW, 6 + r.nextInt(10)));
            if (r.nextInt(2) == 0) loot.add(new ItemStack(Material.SNOWBALL, 8 + r.nextInt(8)));
            if (r.nextInt(2) == 0) loot.add(new ItemStack(Material.EGG, 8));
            loot.add(new ItemStack(Material.COOKED_BEEF, 3 + r.nextInt(5)));
            if (r.nextInt(good ? 2 : 4) == 0) loot.add(new ItemStack(Material.GOLDEN_APPLE, 1 + (good ? r.nextInt(2) : 0)));
            if (r.nextInt(good ? 3 : 6) == 0) loot.add(new ItemStack(Material.ENDER_PEARL));
            if (r.nextInt(4) == 0) loot.add(new ItemStack(Material.WATER_BUCKET));
            if (r.nextInt(5) == 0) loot.add(new ItemStack(Material.IRON_PICKAXE));
            if (good && r.nextInt(3) == 0) {
                ItemStack s = new ItemStack(Material.DIAMOND_SWORD);
                if (r.nextBoolean()) s.addEnchantment(Enchantment.SHARPNESS, 1);
                loot.add(s);
            }
            if (good && r.nextInt(3) == 0) loot.add(new ItemStack(Material.TNT, 2 + r.nextInt(3)));
            List<Integer> slots = new ArrayList<>();
            for (int i = 0; i < inv.getSize(); i++) slots.add(i);
            Collections.shuffle(slots, r);
            for (int i = 0; i < loot.size() && i < slots.size(); i++) inv.setItem(slots.get(i), loot.get(i));
        }
    }

    // ---------------------------------------------------------------- map maker

    private record Theme(String name, Material top, Material soil, Material rock, Material accent, Material log, Material leaves, Material light) { }

    private static final Theme[] THEMES = {
            new Theme("Meadow", Material.GRASS_BLOCK, Material.DIRT, Material.STONE, Material.STONE_BRICKS, Material.OAK_LOG, Material.OAK_LEAVES, Material.LANTERN),
            new Theme("Frost", Material.SNOW_BLOCK, Material.PACKED_ICE, Material.STONE, Material.POLISHED_DIORITE, Material.SPRUCE_LOG, Material.SPRUCE_LEAVES, Material.SOUL_LANTERN),
            new Theme("Desert", Material.SAND, Material.SANDSTONE, Material.SMOOTH_SANDSTONE, Material.CUT_SANDSTONE, Material.STRIPPED_JUNGLE_LOG, Material.JUNGLE_LEAVES, Material.LANTERN),
            new Theme("Blossom", Material.GRASS_BLOCK, Material.DIRT, Material.CALCITE, Material.QUARTZ_BRICKS, Material.CHERRY_LOG, Material.CHERRY_LEAVES, Material.LANTERN),
            new Theme("Ember", Material.CRIMSON_NYLIUM, Material.NETHERRACK, Material.BLACKSTONE, Material.POLISHED_BLACKSTONE_BRICKS, Material.CRIMSON_STEM, Material.NETHER_WART_BLOCK, Material.SOUL_LANTERN),
            new Theme("Skyline", Material.WHITE_CONCRETE, Material.LIGHT_GRAY_CONCRETE, Material.SMOOTH_STONE, Material.LIGHT_BLUE_CONCRETE, Material.QUARTZ_PILLAR, Material.LIGHT_BLUE_STAINED_GLASS, Material.SEA_LANTERN),
            new Theme("Neon", Material.BLACK_CONCRETE, Material.GRAY_CONCRETE, Material.POLISHED_BLACKSTONE, Material.CYAN_CONCRETE, Material.POLISHED_BLACKSTONE_BRICKS, Material.MAGENTA_STAINED_GLASS, Material.SEA_LANTERN),
    };

    private static Theme theme(String[] args) {
        for (String a : args) for (Theme t : THEMES) if (t.name.equalsIgnoreCase(a)) return t;
        return THEMES[ThreadLocalRandom.current().nextInt(THEMES.length)];
    }

    /** /skywars makemap [islands 4-12] [theme] */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        int n = 8;
        for (String a : args) try { n = Math.max(4, Math.min(12, Integer.parseInt(a))); } catch (NumberFormatException ignore) { }
        Theme th = theme(args);
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        Random r = new Random();
        int y = 70;
        double radius = 26 + n * 1.5;
        List<String> spawns = new ArrayList<>(), chests = new ArrayList<>(), middle = new ArrayList<>();
        // Middle island with the good chests.
        Build.island(w, 0, 0, 8, y, th.top, th.soil, th.rock, r);
        Build.disc(w, 0, y, 0, 3.5, th.accent);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i + Math.PI / 4;
            int cx = (int) Math.round(Math.cos(a) * 3), cz = (int) Math.round(Math.sin(a) * 3);
            chest(w, cx, y + 1, cz, BlockFace.NORTH);
            middle.add(cx + "," + (y + 1) + "," + cz);
        }
        Build.post(w, 0, y + 1, 0, th.log, th.light, 3);
        for (int i = 0; i < 4; i++) {
            double a = Math.PI / 2 * i;
            Build.tree(w, (int) Math.round(Math.cos(a) * 6), y + 1, (int) Math.round(Math.sin(a) * 6), th.log, th.leaves, r);
        }
        // Player islands.
        for (int i = 0; i < n; i++) {
            double a = 2 * Math.PI * i / n;
            int cx = (int) Math.round(Math.cos(a) * radius), cz = (int) Math.round(Math.sin(a) * radius);
            Build.island(w, cx, cz, 4, y, th.top, th.soil, th.rock, r);
            Location spawn = new Location(w, cx + 0.5, y + 1, cz + 0.5);
            spawn.setYaw((float) Math.toDegrees(Math.atan2(cx, -cz)));   // looking at the middle
            spawns.add(Spots.of(spawn));
            int ox = (int) Math.round(Math.cos(a + Math.PI / 2) * 3), oz = (int) Math.round(Math.sin(a + Math.PI / 2) * 3);
            chest(w, cx + ox, y + 1, cz + oz, BlockFace.NORTH);
            chest(w, cx - ox, y + 1, cz - oz, BlockFace.NORTH);
            chests.add((cx + ox) + "," + (y + 1) + "," + (cz + oz));
            chests.add((cx - ox) + "," + (y + 1) + "," + (cz - oz));
            int bx = (int) Math.round(Math.cos(a) * (radius + 3)), bz = (int) Math.round(Math.sin(a) * (radius + 3));
            Build.tree(w, bx, y + 1, bz, th.log, th.leaves, r);
        }
        // Small stepping-stone islands between some of them.
        for (int i = 0; i < n; i++) {
            if (r.nextInt(2) == 0) continue;
            double a = 2 * Math.PI * (i + 0.5) / n;
            Build.island(w, (int) Math.round(Math.cos(a) * radius * 0.6), (int) Math.round(Math.sin(a) * radius * 0.6), 2, y - 2, th.top, th.soil, th.rock, r);
        }
        // Waiting platform high up.
        int wy = y + 30;
        Build.disc(w, 0, wy - 1, 0, 6.5, Material.WHITE_STAINED_GLASS);
        Build.disc(w, 0, wy - 1, 0, 2.5, th.accent);
        var d = map.data();
        d.set("spawns", spawns);
        d.set("chests", chests);
        d.set("middle-chests", middle);
        d.set("theme", th.name);
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }

    private static void chest(World w, int x, int y, int z, BlockFace face) {
        Block b = w.getBlockAt(x, y, z);
        b.setType(Material.CHEST, false);
        if (b.getBlockData() instanceof org.bukkit.block.data.type.Chest c) { c.setFacing(face); b.setBlockData(c, false); }
    }
}
