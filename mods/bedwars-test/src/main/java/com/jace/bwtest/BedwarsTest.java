package com.jace.bwtest;

import com.jace.worlds.Bots;
import com.jace.worlds.Game;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.Replays;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Snowman;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.ProjectileLaunchEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.weather.LightningStrikeEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Test only, never on the real server. When the stand-in player joins it tries the new Bedwars, lobby, bot,
 * replay and Survival features the way a player or an admin would, and logs one "BWTEST PASS/FAIL" line per check.
 */
public final class BedwarsTest extends JavaPlugin implements Listener {
    private final List<String> fails = new ArrayList<>();
    private int passes;
    private final Map<String, String> winners = new HashMap<>();   // map name -> "Red" / "Blue" / "nobody"
    private int lightning, eggs, fireballs;
    private Player p;
    private World worldA, worldB, worldC;
    private GameMap mapA, mapB, mapD;
    private final NamespacedKey item = new NamespacedKey("jacebedwars", "item");

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        // Bots-only matches print their messages through Jace Bedwars' log: read the winners from there.
        Pattern win = Pattern.compile("\\[(Test[A-D])] (?:(\\w+) WINS!|Game over! Nobody)");
        Bukkit.getPluginManager().getPlugin("JaceBedwars").getLogger().addHandler(new Handler() {
            @Override public void publish(LogRecord r) {
                Matcher m = win.matcher(String.valueOf(r.getMessage()));
                if (m.find()) {
                    winners.put(m.group(1), m.group(2) == null ? "nobody" : m.group(2));
                    getLogger().info("BWTEST match on " + m.group(1) + " ended: " + winners.get(m.group(1)));
                }
            }
            @Override public void flush() { }
            @Override public void close() { }
        });
    }

    @EventHandler public void onLightning(LightningStrikeEvent e) { lightning++; }

    private boolean watchMoves;

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onRespawn(org.bukkit.event.player.PlayerRespawnEvent e) {
        getLogger().info("BWTEST (respawn: reason " + e.getRespawnReason() + ", bed " + e.isBedSpawn() + ", anchor " + e.isAnchorSpawn()
                + ", to " + e.getRespawnLocation().getWorld().getName() + " " + e.getRespawnLocation().toVector() + ", died at " + e.getPlayer().getLastDeathLocation() + ")");
    }

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onTeleport(org.bukkit.event.player.PlayerTeleportEvent e) {
        if (watchMoves) getLogger().info("BWTEST (teleport " + e.getCause() + " to " + e.getTo().getWorld().getName() + " " + e.getTo().toVector() + (e.isCancelled() ? ", cancelled" : "") + ")");
    }

    @EventHandler public void onLaunch(ProjectileLaunchEvent e) {
        if (e.getEntity() instanceof org.bukkit.entity.Egg) eggs++;
        if (e.getEntity() instanceof Fireball) fireballs++;
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        if (p != null) return;
        p = e.getPlayer();
        p.setOp(true);
        at(100, this::lobby);
    }

    // ------------------------------------------------------------------ lobby

    private void lobby() {
        check("lobby".equals(JaceWorlds.get().place(p.getWorld())), "joining puts you in the lobby (" + p.getWorld().getName() + ")");
        ItemStack first = p.getInventory().getItem(0);
        check(first != null && first.getType() == Material.BRUSH, "the first hotbar slot is the Map Maker (" + (first == null ? "nothing" : first.getType()) + ")");
        try {
            Method m = Class.forName("com.jace.worlds.Menus").getDeclaredMethod("chooseGame", Player.class, int.class);
            m.setAccessible(true);
            m.invoke(null, p, 0);
            long withMaps = JaceWorlds.get().games().stream().filter(Game::usesMaps).count();
            int shown = 0;
            for (ItemStack it : p.getOpenInventory().getTopInventory().getContents())
                if (it != null && !it.getType().name().endsWith("_PANE") && it.getType() != Material.ARROW && it.getType() != Material.BARRIER) shown++;
            check(withMaps >= 2 && shown >= withMaps, "a new map can be any game that has maps (" + withMaps + " games, " + shown + " shown)");
            p.closeInventory();
        } catch (Exception ex) {
            check(false, "the new-map game menu opens: " + ex);
        }
        // /smite where you look, and /event
        int before = lightning;
        cmd("smite");
        at(5, () -> check(lightning > before, "/smite strikes where you look"));
        at(10, () -> {
            cmd("event create Test Night");
            check(eventRunning(), "/event create starts an event");
            cmd("event setspot");
            cmd("event lock");
            cmd("event unlock");
            cmd("event start 2");
            cmd("event list");
        });
        at(80, () -> {
            cmd("event end");
            check(!eventRunning(), "/event end ends it");
        });
        at(100, this::makeMaps);
    }

    private boolean eventRunning() {
        try {
            Field ef = JaceWorlds.class.getDeclaredField("events");
            ef.setAccessible(true);
            Object ev = ef.get(JaceWorlds.get());
            Method r = ev.getClass().getDeclaredMethod("running");
            r.setAccessible(true);
            return (boolean) r.invoke(ev);
        } catch (Exception ex) {
            getLogger().warning("BWTEST couldn't read the event: " + ex);
            return false;
        }
    }

    // ------------------------------------------------------------------ bot matches

    private void makeMaps() {
        String[] names = {"TestA", "TestB", "TestC", "TestD"};
        for (int i = 0; i < names.length; i++) {
            String n = names[i];
            at(i * 40, () -> console("bw makemap 2 1 " + n));
        }
        at(names.length * 40 + 40, () -> {
            mapA = map("TestA");
            mapB = map("TestB");
            GameMap mapC = map("TestC");
            mapD = map("TestD");
            check(mapA != null && mapB != null && mapC != null && mapD != null, "/bw makemap made the four test maps");
            if (mapA == null || mapB == null || mapC == null || mapD == null) { done(); return; }
            worldA = botmatch(mapA, "hard,easy");
            worldB = botmatch(mapB, "easy,hard");
            worldC = botmatch(mapC, "normal");
            check(worldA != null && worldB != null && worldC != null, "/bw botmatch starts bots-only matches");
            at(60, this::botsMove);
            at(320, this::botCommands);
        });
    }

    private GameMap map(String name) {
        for (GameMap m : JaceWorlds.get().maps().of("bedwars")) if (m.name().equals(name)) return m;
        return null;
    }

    private World botmatch(GameMap m, String levels) {
        Set<String> before = new HashSet<>();
        for (World w : Bukkit.getWorlds()) before.add(w.getName());
        console("bw botmatch " + m.id() + " " + levels + " 1v1");
        for (World w : Bukkit.getWorlds()) if (!before.contains(w.getName())) return w;
        return null;
    }

    private List<Bots.Bot> botsIn(World w) {
        List<Bots.Bot> out = new ArrayList<>();
        for (Bots.Bot b : Bots.all()) if (b.body() != null && b.body().getWorld().equals(w)) out.add(b);
        return out;
    }

    /** Nobody is in these worlds, and the bots still walk around (they used to freeze away from players). */
    private void botsMove() {
        Map<Bots.Bot, Location> start = new HashMap<>();
        for (World w : new World[] {worldA, worldB}) for (Bots.Bot b : botsIn(w)) start.put(b, b.body().getLocation());
        check(start.size() >= 4, "every team in the bot matches has a bot (" + start.size() + ")");
        Map<Bots.Bot, Double> far = new HashMap<>();
        for (int t = 20; t <= 200; t += 20) at(t, () -> {
            for (var en : start.entrySet()) {
                LivingEntity body = en.getKey().body();
                if (body == null || !body.getWorld().equals(en.getValue().getWorld())) continue;
                far.merge(en.getKey(), body.getLocation().distance(en.getValue()), Math::max);
            }
        });
        at(205, () -> {
            int moved = 0;
            for (double d : far.values()) if (d > 3) moved++;
            check(moved >= start.size() - 1 && moved > 0, "bots in matches with no players around move (" + moved + " of " + start.size() + " went more than 3 blocks)");
        });
    }

    /** /gamemode, /tp, /effect, /trolls, /smite and /kill on bots. */
    private void botCommands() {
        List<Bots.Bot> inC = botsIn(worldC);
        Bots.Bot bot = null, other = null;
        for (Bots.Bot b : inC) {
            long same = Bots.all().stream().filter(x -> x.name().equalsIgnoreCase(b.name())).count();
            if (same != 1) continue;
            if (bot == null) bot = b; else if (other == null) other = b;
        }
        check(bot != null, "a bot to try commands on (" + inC.size() + " bots in the match)");
        if (bot == null) { at(100, this::export); return; }
        Bots.Bot b = bot, o = other;
        String n = b.name();
        chat("/gamemode spectator " + n);
        at(2, () -> check(b.gameMode() == GameMode.SPECTATOR && b.body().isInvisible(), "/gamemode spectator <bot> makes it sit out, invisible (" + b.gameMode() + ")"));
        at(4, () -> chat("/gmc " + n));
        at(6, () -> check(b.gameMode() == GameMode.CREATIVE && b.body().isInvulnerable(), "/gmc <bot> makes it creative and unhurtable (" + b.gameMode() + ")"));
        at(8, () -> chat("/gamemode survival " + n));
        at(10, () -> check(b.gameMode() == GameMode.SURVIVAL && !b.body().isInvulnerable() && !b.body().isInvisible(), "/gamemode survival <bot> puts it back"));
        double[] y = new double[1];
        at(12, () -> { y[0] = b.body().getLocation().getY(); chat("/tp " + n + " ~ ~8 ~"); });
        at(13, () -> check(b.body().getLocation().getY() > y[0] + 6, "/tp <bot> ~ ~8 ~ moves it up (" + Math.round(y[0]) + " to " + Math.round(b.body().getLocation().getY()) + ")"));
        if (o != null) {
            at(30, () -> chat("/tp " + n + " " + o.name()));
            at(31, () -> check(o.body() != null && b.body().getLocation().distance(o.body().getLocation()) < 2, "/tp <bot> <other bot> puts it next to the other bot"));
        }
        at(40, () -> chat("/effect give " + n + " glowing 20"));
        at(42, () -> check(b.body().hasPotionEffect(PotionEffectType.GLOWING), "/effect give <bot> works"));
        at(50, () -> { y[0] = b.body().getLocation().getY(); cmd("trolls " + n + " launch"); });
        at(58, () -> check(b.body().getLocation().getY() > y[0] + 3, "/trolls <bot> launch shoots it up (" + Math.round(y[0]) + " to " + Math.round(b.body().getLocation().getY()) + ")"));
        at(80, () -> cmd("trolls " + n + " giant"));
        at(85, () -> check(scale(b.body()) > 1.5, "/trolls <bot> giant makes it big (" + scale(b.body()) + ")"));
        at(86, () -> cmd("trolls stop " + n));
        at(90, () -> check(Math.abs(scale(b.body()) - 1) < 0.01, "/trolls stop <bot> puts it back (" + scale(b.body()) + ")"));
        int[] before = new int[1];
        at(95, () -> { before[0] = lightning; cmd("smite " + n); });
        at(97, () -> check(lightning > before[0], "/smite <bot> strikes it"));
        LivingEntity[] body = new LivingEntity[1];
        at(110, () -> { body[0] = b.body(); chat("/kill " + n); });
        at(113, () -> check(body[0] != null && (body[0].isDead() || !body[0].isValid() || b.body() != body[0]), "/kill <bot> kills it"));
        at(120, this::export);
    }

    private static double scale(LivingEntity e) {
        var a = e.getAttribute(org.bukkit.attribute.Attribute.SCALE);
        return a == null ? Double.NaN : Math.round(a.getValue() * 100) / 100.0;
    }

    // ------------------------------------------------------------------ map export, shop editor, previews

    private void export() {
        cmd("map export " + mapA.id());
        at(100, () -> {
            File dir = new File(JaceWorlds.get().getDataFolder(), "exports");
            File[] zips = dir.listFiles((d, f) -> f.endsWith(".zip") && f.contains(mapA.id()));
            check(zips != null && zips.length == 1 && zips[0].length() > 1000, "/map export saves the map as a zip (" + (zips == null || zips.length == 0 ? "none" : zips[0].getName() + ", " + zips[0].length() + " bytes") + ")");
            boolean hasInfo = false;
            if (zips != null && zips.length > 0) try (var z = new java.util.zip.ZipFile(zips[0])) {
                hasInfo = z.getEntry("jace-map.yml") != null || z.stream().anyMatch(en -> en.getName().endsWith("jace-map.yml"));
            } catch (Exception ignored) { }
            check(hasInfo, "the export has the map's settings (jace-map.yml)");
            cmd("map edit " + mapD.id());
        });
        at(200, this::editor);
    }

    private void editor() {
        check(p.getWorld().getName().equals(mapD.worldName()), "/map edit takes you into the map (" + p.getWorld().getName() + ")");
        cmd("bw shop");
        at(5, () -> {
            var top = p.getOpenInventory().getTopInventory();
            int items = 0;
            for (ItemStack it : top.getContents()) if (it != null) items++;
            check(top.getSize() >= 27 && items >= 10, "/bw shop opens this map's shop editor (" + items + " items)");
            p.closeInventory();
        });
        at(40, () -> {
            int labels = 0, shops = 0, spinners = 0;
            for (Entity en : p.getWorld().getEntities()) {
                if (en instanceof TextDisplay) labels++;
                if (en instanceof Villager v && "preview".equals(v.getPersistentDataContainer().get(item, PersistentDataType.STRING))) shops++;
                if (en instanceof org.bukkit.entity.ItemDisplay d && (d.getItemStack().getType() == Material.DIAMOND_BLOCK || d.getItemStack().getType() == Material.EMERALD_BLOCK)) spinners++;
            }
            check(labels >= 4, "building the map shows labels on spawns, beds and generators (" + labels + ")");
            check(shops >= 1, "building the map shows shopkeepers where shops go (" + shops + ")");
            check(spinners >= 1, "building the map shows spinning diamond and emerald blocks (" + spinners + ")");
            JaceWorlds.get().toLobby(p);
        });
        at(80, () -> {
            int left = 0;
            for (Entity en : mapD.world() == null ? List.<Entity>of() : mapD.world().getEntities())
                if (en instanceof TextDisplay || (en instanceof Villager v && v.getPersistentDataContainer().has(item))) left++;
            check(left == 0, "the build previews go away when nobody is building (" + left + " left)");
            play();
        });
    }

    // ------------------------------------------------------------------ playing: gadgets, owner breaking

    private void play() {
        Game bw = JaceWorlds.get().game("bedwars");
        bw.play(p, mapD, null, com.jace.worlds.BotLevel.EASY);
        waitFor(() -> p.getWorld().getName().startsWith("jgame_") && p.getGameMode() == GameMode.SURVIVAL
                && p.getInventory().contains(Material.WOODEN_SWORD), 1800, ok -> {
            check(ok, "Play with easy bots starts a game (" + p.getWorld().getName() + ", " + p.getGameMode() + ")");
            if (!ok) { JaceWorlds.get().toLobby(p); at(40, this::respawn); return; }
            p.setInvulnerable(true);
            at(40, this::gadgets);
        });
    }

    private ItemStack tagged(Material m, String id) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.getPersistentDataContainer().set(item, PersistentDataType.STRING, id);
        it.setItemMeta(meta);
        return it;
    }

    private void use(ItemStack it, Block clicked) {
        p.getInventory().setItemInMainHand(it);
        Bukkit.getPluginManager().callEvent(new PlayerInteractEvent(p, clicked == null ? Action.RIGHT_CLICK_AIR : Action.RIGHT_CLICK_BLOCK,
                it, clicked, BlockFace.UP, EquipmentSlot.HAND));
    }

    private int count(Location at, int r, java.util.function.Predicate<Material> what) {
        int n = 0;
        World w = at.getWorld();
        for (int x = -r; x <= r; x++) for (int y = -12; y <= 12; y++) for (int z = -r; z <= r; z++)
            if (what.test(w.getBlockAt(at.getBlockX() + x, at.getBlockY() + y, at.getBlockZ() + z).getType())) n++;
        return n;
    }

    private void gadgets() {
        World w = p.getWorld();
        var bt = p.getScoreboard().getEntryTeam(p.getName());
        check(bt != null && bt.getOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE) == org.bukkit.scoreboard.Team.OptionStatus.FOR_OTHER_TEAMS,
                "teammates can't push each other (" + (bt == null ? "no team" : bt.getOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE)) + ")");
        Location home = p.getLocation().clone();
        Block floor = home.getBlock().getRelative(BlockFace.DOWN);
        // Aim at the middle of the map for the bridge egg.
        Location mid = w.getSpawnLocation();
        Vector dir = mid.toVector().subtract(home.toVector()).setY(0);
        if (dir.lengthSquared() < 4) dir = new Vector(1, 0, 0);
        Location aim = home.clone().setDirection(dir.normalize().setY(-0.08));
        p.teleport(aim);
        int wool = count(home, 34, m -> m.name().endsWith("_WOOL"));
        int e0 = eggs;
        at(2, () -> use(tagged(Material.EGG, "bridgeegg"), null));
        at(60, () -> {
            check(eggs > e0, "the bridge egg is thrown");
            int now = count(home, 34, m -> m.name().endsWith("_WOOL"));
            check(now - wool >= 5, "the bridge egg lays a wool bridge (" + (now - wool) + " blocks)");
        });
        // Fireball: a block a player placed breaks, the map under it doesn't. Spots by spawns and generators are
        // kept clear by the game, so try a few until one takes the block.
        Block[] target = new Block[1];
        Material[] underWas = new Material[1];
        at(70, () -> {
            p.setGameMode(GameMode.SURVIVAL);
            int[][] tries = {{6, 0}, {-6, 0}, {0, 6}, {0, -6}, {5, 5}, {-5, 5}, {5, -5}, {-5, -5}, {8, 0}, {0, 8}, {-8, 0}, {0, -8}};
            for (int[] t : tries) {
                Block b = floor.getRelative(t[0], 1, t[1]);
                Block u = b.getRelative(BlockFace.DOWN);
                if (!b.getType().isAir() || u.getType().isAir()) continue;
                b.setType(Material.RED_WOOL);
                BlockPlaceEvent pe = new BlockPlaceEvent(b, b.getState(), u, new ItemStack(Material.RED_WOOL), p, true, EquipmentSlot.HAND);
                Bukkit.getPluginManager().callEvent(pe);
                if (pe.isCancelled()) { b.setType(Material.AIR); getLogger().info("BWTEST (placing at " + t[0] + "," + t[1] + " was not allowed)"); continue; }
                target[0] = b;
                underWas[0] = u.getType();
                break;
            }
            check(target[0] != null, "a player can place a block on their island to test the fireball");
            if (target[0] == null) return;
            Fireball fb = w.spawn(target[0].getLocation().add(0.5, 4, 0.5), Fireball.class, f -> {
                f.setDirection(new Vector(0, -1, 0));
                f.setYield(2f);
                f.setShooter(p);
                f.getPersistentDataContainer().set(item, PersistentDataType.STRING, "fireball");
            });
            getLogger().info("BWTEST fireball at " + fb.getLocation().toVector() + ", target " + target[0].getType() + ", under " + underWas[0]);
            at(10, () -> getLogger().info("BWTEST fireball after half a second: " + (fb.isValid() ? "flying at " + fb.getLocation().toVector() : "gone")));
        });
        at(110, () -> {
            if (target[0] == null) return;
            Block under = target[0].getRelative(BlockFace.DOWN);
            check(target[0].getType() == Material.AIR, "a fireball breaks blocks players placed (" + target[0].getType() + ")");
            check(under.getType() == underWas[0], "a fireball doesn't break the map itself (" + underWas[0] + " is now " + under.getType() + ")");
        });
        // Fire charge from the hotbar is thrown as a fireball.
        int f0 = fireballs;
        at(115, () -> use(tagged(Material.FIRE_CHARGE, "fireball"), null));
        at(118, () -> check(fireballs > f0, "right-clicking a fire charge throws a fireball"));
        // Snow golem, and no snow on the ground.
        at(140, () -> { p.teleport(home); use(tagged(Material.SNOW_GOLEM_SPAWN_EGG, "snowgolem"), floor); });
        at(145, () -> {
            long golems = w.getNearbyEntities(home, 6, 6, 6).stream().filter(en -> en instanceof Snowman).count();
            check(golems >= 1, "the snow golem egg makes a snow golem (" + golems + ")");
        });
        at(260, () -> check(count(home, 10, m -> m == Material.SNOW) == 0, "the snow golem leaves no snow on the ground"));
        // Pop-up tower.
        Block towerAt = floor.getRelative(-3, 0, 0);
        int[] ladders = new int[1];
        at(270, () -> { ladders[0] = count(home, 8, m -> m == Material.LADDER); use(tagged(Material.CHEST, "tower"), towerAt); });
        at(350, () -> {
            int n = count(home, 8, m -> m == Material.LADDER) - ladders[0];
            check(n >= 3, "the pop-up tower builds a tower with ladders (" + n + " ladders)");
        });
        // Lucky chest: placed, then it pops after a second.
        Block chest = floor.getRelative(0, 1, 3);
        at(360, () -> {
            ItemStack lucky = tagged(Material.CHEST, "luckychest");
            p.getInventory().setItemInMainHand(lucky);
            chest.setType(Material.CHEST);
            Bukkit.getPluginManager().callEvent(new BlockPlaceEvent(chest, chest.getState(), chest.getRelative(BlockFace.DOWN), lucky, p, true, EquipmentSlot.HAND));
        });
        at(395, () -> check(chest.getType() == Material.AIR, "a lucky chest opens by itself (" + chest.getType() + ")"));
        // Owners in creative can break the map; players can't.
        Block mapBlock = floor.getRelative(0, 0, -2);
        at(400, () -> {
            Material was = mapBlock.getType();
            BlockBreakEvent survival = new BlockBreakEvent(mapBlock, p);
            Bukkit.getPluginManager().callEvent(survival);
            check(was == Material.AIR || survival.isCancelled(), "a player can't break the map itself (" + was + ")");
            p.setGameMode(GameMode.CREATIVE);
            BlockBreakEvent owner = new BlockBreakEvent(mapBlock, p);
            Bukkit.getPluginManager().callEvent(owner);
            check(!owner.isCancelled(), "an owner in creative can break blocks players didn't place");
            p.setGameMode(GameMode.SURVIVAL);
        });
        at(420, () -> {
            p.setInvulnerable(false);
            JaceWorlds.get().toLobby(p);
        });
        at(480, this::respawn);
    }

    // ------------------------------------------------------------------ Survival respawn

    private void respawn() {
        World s = Bukkit.getWorld("world");
        if (s == null) { check(false, "the Survival world is there"); at(20, this::replays); return; }
        JaceWorlds.get().send(p, s.getSpawnLocation().add(0.5, 1, 0.5));
        at(80, () -> {
            check(p.getWorld().equals(s), "went to Survival for the respawn test (" + p.getWorld().getName() + ")");
            p.setHealth(0);
        });
        at(99, () -> watchMoves = true);
        at(140, () -> { if (p.isDead()) { getLogger().info("BWTEST (the stand-in didn't press Respawn, doing it for them)"); p.spigot().respawn(); } });
        at(240, () -> {
            double d = p.getWorld().equals(s) ? Math.hypot(p.getLocation().getX() - s.getSpawnLocation().getX(), p.getLocation().getZ() - s.getSpawnLocation().getZ()) : -1;
            check(!p.isDead() && p.getWorld().equals(s) && d > 50, "dying in Survival sends you to a random spot, not spawn (" + Math.round(d) + " blocks from spawn, " + p.getWorld().getName() + ")");
            watchMoves = false;
            JaceWorlds.get().toLobby(p);
        });
        at(300, this::replays);
    }

    // ------------------------------------------------------------------ the hard vs easy matches and replays

    private void replays() {
        int[] waited = {0};
        waitFor(() -> {
            if (waited[0]++ % 120 == 0) console("bw botinfo");
            return winners.containsKey("TestA") && winners.containsKey("TestB");
        }, 20 * 60 * 9, ok -> {
            check(ok, "both hard-vs-easy bot matches ended (" + winners + ")");
            check("red".equalsIgnoreCase(winners.get("TestA")), "hard bots beat easy bots (hard was Red on TestA, winner " + winners.get("TestA") + ")");
            check("blue".equalsIgnoreCase(winners.get("TestB")), "hard bots beat easy bots (hard was Blue on TestB, winner " + winners.get("TestB") + ")");
            at(60, this::watch);
        });
    }

    @SuppressWarnings("unchecked")
    private void watch() {
        File dir = new File(JaceWorlds.get().getDataFolder(), "replays");
        File[] files = dir.listFiles((d, f) -> f.endsWith(".jreplay"));
        check(files != null && files.length >= 2, "finished games are saved as replays (" + (files == null ? 0 : files.length) + ")");
        String id = null;
        try {
            Field rf = JaceWorlds.class.getDeclaredField("replays");
            rf.setAccessible(true);
            Object rp = rf.get(JaceWorlds.get());
            Method list = rp.getClass().getDeclaredMethod("list");
            list.setAccessible(true);
            for (Object info : (List<Object>) list.invoke(rp)) {
                Method mid = info.getClass().getDeclaredMethod("mapId");
                Method rid = info.getClass().getDeclaredMethod("id");
                mid.setAccessible(true);
                rid.setAccessible(true);
                if (mapA.id().equals(mid.invoke(info))) { id = (String) rid.invoke(info); break; }
            }
        } catch (Exception ex) {
            check(false, "could read the replay list: " + ex);
        }
        check(id != null, "the TestA match has a replay");
        if (id == null) { done(); return; }
        cmd("replay " + id);
        at(120, () -> {
            check(Replays.isReplayWorld(p.getWorld()), "/replay <id> opens the replay (" + p.getWorld().getName() + ")");
            long people = p.getWorld().getEntities().stream().filter(en -> en instanceof Mannequin).count();
            check(people >= 2, "the replay shows the players (" + people + ")");
            boolean controls = false;
            for (ItemStack it : p.getInventory().getContents())
                if (it != null && it.hasItemMeta() && !it.getItemMeta().getPersistentDataContainer().getKeys().isEmpty()) controls = true;
            check(controls, "the replay gives you play, pause and skip buttons");
            cmd("replay leave");
        });
        at(200, () -> {
            check("lobby".equals(JaceWorlds.get().place(p.getWorld())), "/replay leave takes you back to the lobby (" + p.getWorld().getName() + ")");
            done();
        });
    }

    // ------------------------------------------------------------------ helpers

    private void done() {
        at(20, () -> getLogger().info("BWTEST DONE " + passes + " passed, " + fails.size() + " failed" + (fails.isEmpty() ? "" : ": " + String.join(" | ", fails))));
    }

    private void waitFor(BooleanSupplier cond, int maxTicks, Consumer<Boolean> then) {
        int[] waited = {0};
        Bukkit.getScheduler().runTaskTimer(this, task -> {
            boolean ok;
            try { ok = cond.getAsBoolean(); } catch (Exception ex) { ok = false; }
            if (ok || (waited[0] += 10) >= maxTicks) {
                task.cancel();
                then.accept(ok);
            }
        }, 10L, 10L);
    }

    private void at(int tick, Runnable r) {
        Bukkit.getScheduler().runTaskLater(this, () -> {
            try { r.run(); } catch (Exception ex) { check(false, "step threw " + ex); getLogger().log(java.util.logging.Level.WARNING, "BWTEST step failed", ex); }
        }, Math.max(1, tick));
    }

    private void cmd(String c) {
        if (!p.isOnline()) { check(false, "the stand-in player is still online for: /" + c); return; }
        getLogger().info("BWTEST /" + c);
        p.performCommand(c);
    }

    /** Like typing it in chat (goes through the command event, which the bot commands listen to). */
    private void chat(String c) {
        if (!p.isOnline()) { check(false, "the stand-in player is still online for: " + c); return; }
        getLogger().info("BWTEST " + c);
        p.chat(c);
    }

    private void console(String c) {
        getLogger().info("BWTEST console: /" + c);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c);
    }

    private void check(boolean ok, String what) {
        if (ok) passes++; else fails.add(what);
        getLogger().info("BWTEST " + (ok ? "PASS " : "FAIL ") + what);
    }

    @SuppressWarnings("unused")
    private static Plugin plugin(String name) { return Bukkit.getPluginManager().getPlugin(name); }
}
