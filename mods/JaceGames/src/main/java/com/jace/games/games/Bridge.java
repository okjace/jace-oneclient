package com.jace.games.games;

import com.jace.core.Msg;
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
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Color;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/** The Bridge: cross the bridge and jump into the other team's goal. First to 5 goals wins. */
public final class Bridge extends MiniGame {
    static final int GOALS = 5;
    static final PlayMode SOLO = new PlayMode("1v1", "1v1", Material.RED_TERRACOTTA, "<gray>One on one.");
    static final PlayMode DUOS = new PlayMode("2v2", "2v2", Material.BLUE_TERRACOTTA, "<gray>Two against two.");
    static final PlayMode QUADS = new PlayMode("4v4", "4v4", Material.WHITE_TERRACOTTA, "<gray>Four against four.");

    public Bridge(JaceGames plugin) { super(plugin); }

    @Override public String id() { return "bridge"; }
    @Override public String name() { return "The Bridge"; }
    @Override public Material icon() { return Material.RED_TERRACOTTA; }
    @Override public String description() { return "<gray>Cross the bridge and jump into\n<gray>the other team's goal. First to " + GOALS + "!"; }
    @Override public String goal() { return "Jump into the other team's goal! First to " + GOALS + " goals wins."; }
    @Override public List<String> aliases() { return List.of("thebridge", "tb"); }
    @Override public List<PlayMode> modes() { return List.of(SOLO, DUOS, QUADS); }
    @Override public boolean pvp() { return true; }
    @Override public boolean hasBots() { return true; }
    @Override protected List<String> statKinds() { return List.of("wins", "games", "kills", "deaths", "goals"); }
    /** Map Maker: where each team's goal is. Spawn points 1 and 2 are the Red and Blue spawns. */
    @Override protected List<Tool> extraTools() {
        return List.of(new Tool("goal0", Material.RED_CONCRETE, "Red goal", "<gray>Right-click the middle block at the bottom of\n<gray>Red's goal hole. Blue scores by jumping in.", false),
                new Tool("goal1", Material.BLUE_CONCRETE, "Blue goal", "<gray>Right-click the middle block at the bottom of\n<gray>Blue's goal hole. Red scores by jumping in.", false));
    }

    @Override protected Round newRound(GameMap map, World world, PlayMode mode) { return new BridgeRound(this, map, world, mode); }
    @Override protected String defaultMapName(String[] args) { return "Jace Sky Bridge"; }

    static final class BridgeRound extends Round {
        private final Location[] spawn = new Location[2];
        private final Location[] goal = new Location[2];
        private final int[] goals = new int[2];
        private final int halfWidth;
        private int frozenUntil;

        BridgeRound(Bridge game, GameMap map, World world, PlayMode mode) {
            super(game, map, world, mode);
            List<String> spots = map.data().getStringList("spawns");
            for (int t = 0; t < 2; t++) {
                spawn[t] = Spots.parse(world, map.data().getString("spawn" + t));
                if (spawn[t] == null && spots.size() > t) spawn[t] = Spots.parse(world, spots.get(t));   // Map Maker maps: spawn points 1 and 2
                goal[t] = Spots.parse(world, map.data().getString("goal" + t));   // null = no goal set: nobody can score there
                if (spawn[t] == null) spawn[t] = waiting.clone();
            }
            halfWidth = map.data().getInt("half-width", 12);
        }

        private int per() { return mode == null ? 1 : switch (mode.id()) { case "2v2" -> 2; case "4v4" -> 4; default -> 1; }; }
        @Override public int minPlayers() { return 2; }
        @Override public int maxPlayers() { return per() * 2; }
        @Override public int teams() { return 2; }
        @Override protected boolean respawns() { return true; }
        @Override protected int respawnSeconds() { return 2; }
        @Override protected int timeLimit() { return 12 * 60; }
        @Override protected double voidY() { return spawn[0].getY() - 12; }
        @Override protected org.bukkit.GameMode playMode() { return org.bukkit.GameMode.SURVIVAL; }

        @Override protected Location spawnFor(Player p, int index) { return spawn[Math.max(0, team(p))].clone(); }

        // ---------------------------------------------------------------- bots: run for the other goal, bridging and fighting

        @Override protected Location botSpawn(com.jace.games.FightBot b, int index) { return spawn[Math.max(0, b.team)].clone(); }
        @Override protected void setupBot(com.jace.games.FightBot b) { b.bridgeBlock = b.team == 0 ? Material.RED_TERRACOTTA : Material.BLUE_TERRACOTTA; }
        @Override public boolean botMayPlace(com.jace.games.FightBot b, Block block) { return seconds >= frozenUntil && inside(block) && !nearProtected(block); }

        @Override
        public boolean botThink(com.jace.games.FightBot b) {
            if (seconds < frozenUntil) { b.stop(); return true; }
            Location at = b.body.getLocation();
            for (int t = 0; t < 2; t++) {
                if (goal[t] == null || !inGoal(at, goal[t])) continue;
                if (t == b.team) b.body.teleport(spawn[t]);
                else score(b.team, b.display(), null);
                return true;
            }
            return false;   // the normal fighting brain, with the goal below as where to go
        }

        @Override public Location botGoal(com.jace.games.FightBot b) {
            Location g = goal[1 - Math.max(0, b.team)];
            return g == null ? spawn[1 - Math.max(0, b.team)].clone() : g.clone().add(0.5, 0, 0.5);
        }

        private static boolean inGoal(Location to, Location g) {
            if (g == null || to.getWorld() != g.getWorld()) return false;
            return Math.abs(to.getX() - (g.getBlockX() + 0.5)) <= 1.6 && Math.abs(to.getZ() - (g.getBlockZ() + 0.5)) <= 1.6 && to.getY() <= g.getY() + 0.5 && to.getY() >= g.getY() - 4;
        }

        @Override
        protected void kit(Player p) {
            var inv = p.getInventory();
            int t = Math.max(0, team(p));
            inv.setItem(0, unbreakable(new ItemStack(Material.IRON_SWORD)));
            inv.setItem(1, unbreakable(new ItemStack(Material.BOW)));
            ItemStack pick = unbreakable(new ItemStack(Material.DIAMOND_PICKAXE));
            pick.addUnsafeEnchantment(org.bukkit.enchantments.Enchantment.EFFICIENCY, 2);
            inv.setItem(2, pick);
            Material clay = t == 0 ? Material.RED_TERRACOTTA : Material.BLUE_TERRACOTTA;
            inv.setItem(3, new ItemStack(clay, 64));
            inv.setItem(4, new ItemStack(clay, 64));
            inv.setItem(5, new ItemStack(Material.GOLDEN_APPLE, 8));
            inv.setItem(8, new ItemStack(Material.ARROW, 1));
            Color c = TeamColor.of(t).leather;
            for (Material m : new Material[]{Material.LEATHER_CHESTPLATE, Material.LEATHER_LEGGINGS, Material.LEATHER_BOOTS}) {
                ItemStack it = unbreakable(new ItemStack(m));
                it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(c); });
                if (m == Material.LEATHER_CHESTPLATE) inv.setChestplate(it); else if (m == Material.LEATHER_LEGGINGS) inv.setLeggings(it); else inv.setBoots(it);
            }
        }

        @Override
        protected void onStart() {
            say("<gray>Cross the bridge and <white>jump into the other team's goal</white>. You have blocks to build with. First to <white>" + GOALS + "</white>!");
        }

        @Override
        protected boolean allowDamage(Player p, EntityDamageEvent e) {
            return e.getCause() != EntityDamageEvent.DamageCause.FALL && seconds >= frozenUntil;
        }

        @Override
        protected void onSecond() {
            for (Player p : alivePlayers()) if (!p.getInventory().contains(Material.ARROW) && seconds % 3 == 0) p.getInventory().setItem(8, new ItemStack(Material.ARROW, 1));
        }

        private boolean nearProtected(Block b) {
            for (int t = 0; t < 2; t++) {
                if (goal[t] != null && Math.abs(b.getX() - goal[t].getBlockX()) <= 3 && Math.abs(b.getZ() - goal[t].getBlockZ()) <= 3 && b.getY() >= goal[t].getBlockY() - 4) return true;
                if (Math.abs(b.getX() - spawn[t].getBlockX()) <= 2 && Math.abs(b.getZ() - spawn[t].getBlockZ()) <= 2 && b.getY() >= spawn[t].getBlockY() - 1) return true;
            }
            return false;
        }

        private boolean inside(Block b) {
            return Math.abs(b.getZ() - spawn[0].getBlockZ()) <= halfWidth && b.getY() <= spawn[0].getBlockY() + 8 && b.getY() >= spawn[0].getBlockY() - 10;
        }

        @Override protected boolean canPlace(Player p, Block b) { return seconds >= frozenUntil && inside(b) && !nearProtected(b); }

        @Override
        protected boolean canBreak(Player p, Block b) {
            return seconds >= frozenUntil && !nearProtected(b) && (placedHere(b) || b.getType().name().endsWith("_TERRACOTTA"));
        }

        @Override
        protected void moved(Player p, PlayerMoveEvent e) {
            if (seconds < frozenUntil) return;
            Location to = e.getTo();
            for (int t = 0; t < 2; t++) {
                if (goal[t] == null || !inGoal(to, goal[t])) continue;
                if (t == team(p)) { p.teleportAsync(spawn[t]); Msg.error(p, "That's your own goal!"); return; }
                score(team(p), nameOf(p), p);
                return;
            }
        }

        private void score(int t, String who, Player p) {
            goals[t]++;
            if (p != null && ranked()) plugin.stats().add(p, game.id(), "goals");
            say(who + " <gold>scored! " + TeamColor.of(0).tag() + " <white>" + goals[0] + " <gray>- " + TeamColor.of(1).tag() + " <white>" + goals[1]);
            if (goals[t] >= GOALS) { endTeam(t); return; }
            for (Player o : online()) {
                o.showTitle(Title.title(Msg.parse(TeamColor.of(t).tag() + " <bold>SCORED!"), Msg.parse("<white>" + goals[0] + " <gray>- <white>" + goals[1])));
                o.playSound(o.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1f);
            }
            // Everyone back to their side, gear refreshed; a short pause before fighting again.
            frozenUntil = seconds + 3;
            int i = 0;
            for (Player o : alivePlayers()) spawnPlayer(o, i++);
            for (com.jace.games.FightBot b : bots) if (b.alive()) b.body.teleport(spawn[Math.max(0, b.team)]);
        }

        @Override
        protected List<String> sidebarLines() {
            List<String> l = new ArrayList<>();
            l.add(TeamColor.of(0).tag() + "<white>: " + "⬤".repeat(goals[0]) + "<dark_gray>" + "⬤".repeat(GOALS - goals[0]));
            l.add(TeamColor.of(1).tag() + "<white>: " + "⬤".repeat(goals[1]) + "<dark_gray>" + "⬤".repeat(GOALS - goals[1]));
            return l;
        }

        @Override
        protected void timeUp() {
            if (goals[0] == goals[1]) end(List.of(), "<yellow>Time's up! It's a tie.");
            else endTeam(goals[0] > goals[1] ? 0 : 1);
        }
    }

    /** /bridge makemap: two islands with goals and a long bridge between them over the void. */
    @Override
    protected GameMap generate(String name, String[] args, UUID author, String authorName) {
        GameMap map = JaceWorlds.get().maps().create(this, name, author, authorName);
        World w = map.world();
        Build.clearStarter(w);
        int y = 80, gap = 26;   // islands at x = ±gap
        for (int t = 0; t < 2; t++) {
            int side = t == 0 ? -1 : 1, cx = side * gap;
            Material clay = t == 0 ? Material.RED_TERRACOTTA : Material.BLUE_TERRACOTTA, accent = TeamColor.of(t).concrete;
            // Island: a rounded platform with layers underneath.
            for (int d = 0; d < 5; d++) Build.disc(w, cx, y - 1 - d, 0, 9.5 - d * 0.8, d == 0 ? Material.SMOOTH_STONE : Material.STONE);
            Build.disc(w, cx, y - 1, 0, 3.5, accent);
            // Goal: a 3x3 pit at the back of the island.
            int gx = cx + side * 5;
            Build.box(w, gx - 2, y - 5, -2, gx + 2, y - 1, 2, accent);
            Build.box(w, gx - 1, y - 4, -1, gx + 1, y - 1, 1, Material.AIR);
            Build.box(w, gx - 1, y - 5, -1, gx + 1, y - 5, 1, Material.CRYING_OBSIDIAN);
            // Spawn hut walls in team color.
            for (int dz : new int[]{-3, 3}) for (int h = 0; h < 3; h++) Build.set(w, cx, y + h, dz, clay);
            map.data().set("spawn" + t, Spots.of(new Location(w, cx + 0.5, y, 0.5, side < 0 ? -90 : 90, 0)));
            map.data().set("goal" + t, Spots.of(new Location(w, gx, y - 1, 0)));
        }
        // The bridge: 5 wide in the middle, team colors on each half.
        for (int x = -gap + 9; x <= gap - 9; x++) for (int z = -2; z <= 2; z++)
            Build.set(w, x, y - 1, z, z == 0 ? Material.WHITE_TERRACOTTA : x < 0 ? Material.RED_TERRACOTTA : Material.BLUE_TERRACOTTA);
        // Side platforms in the middle for a bit of space to fight.
        Build.box(w, -3, y - 1, -6, 3, y - 1, 6, Material.WHITE_TERRACOTTA);
        // Barrier ceiling so nobody builds over the map.
        int wy = y + 18;
        Build.disc(w, 0, wy - 1, 0, 5.5, Material.WHITE_STAINED_GLASS);
        Build.disc(w, 0, wy - 1, 0, 1.5, Material.SEA_LANTERN);
        var d = map.data();
        d.set("half-width", 12);
        d.set("spawns", List.of(d.getString("spawn0"), d.getString("spawn1")));
        map.setSpawn(new Location(w, 0.5, wy, 0.5));
        map.save();
        return map;
    }
}
