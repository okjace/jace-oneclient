package com.jace.justice;

import com.jace.core.Msg;
import com.jace.worlds.JaceWorlds;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.World;
import org.bukkit.WorldCreator;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.CreatureSpawnEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.ItemSpawnEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

import java.time.Duration;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;

/** The jail: a room in its own world with a coal mine. Mine the coal you owe and you're let out. */
final class JailManager implements Listener {

    // The room: walls at x/z = ±R, floor at FLOOR, ceiling at FLOOR + H. The mine is a block of
    // stone and coal ore in the middle.
    static final int R = 12, FLOOR = 64, H = 9, MINE = 5, MINE_TOP = FLOOR + 4;

    private final JaceJustice plugin;
    private final NamespacedKey toolKey;
    private final Set<UUID> moving = new HashSet<>();
    /** Players Jace Justice put in the jail (staff who walk in on their own aren't sent out). */
    private final Set<UUID> inmates = new HashSet<>();
    private World world;

    JailManager(JaceJustice plugin) {
        this.plugin = plugin;
        this.toolKey = new NamespacedKey(plugin, "jail_pickaxe");
    }

    static final class Void extends ChunkGenerator {
        @Override
        public Location getFixedSpawnLocation(World world, java.util.Random random) {
            return new Location(world, 0.5, FLOOR + 1, -R + 1.5);
        }
    }

    String worldName() {
        return plugin.getConfig().getString("jail.world", "jace_jail");
    }

    World world() {
        if (world == null || Bukkit.getWorld(world.getUID()) == null) {
            world = Bukkit.getWorld(worldName());
            if (world == null) {
                world = new WorldCreator(worldName()).generator(new Void()).generateStructures(false).createWorld();
            }
            if (world != null) {
                world.setSpawnLocation(spawn(world));
                world.setTime(6000);
                world.setStorm(false);
                if (world.getBlockAt(R, FLOOR + 2, R).getType() != Material.DEEPSLATE_TILES) build(world);
            }
        }
        return world;
    }

    boolean isJail(World w) {
        return w != null && w.getName().equals(worldName());
    }

    Location spawn(World w) {
        return new Location(w, 0.5, FLOOR + 1, -R + 1.5, 0f, 0f);
    }

    void build(World w) {
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            w.getBlockAt(x, FLOOR - 1, z).setType(Material.BEDROCK, false);
            boolean wall = Math.abs(x) == R || Math.abs(z) == R;
            w.getBlockAt(x, FLOOR, z).setType(wall ? Material.DEEPSLATE_TILES : Material.POLISHED_DEEPSLATE, false);
            for (int y = FLOOR + 1; y < FLOOR + H; y++) {
                w.getBlockAt(x, y, z).setType(wall ? (y == FLOOR + 3 && (x + z) % 4 == 0 ? Material.IRON_BARS : Material.DEEPSLATE_TILES) : Material.AIR, false);
            }
            boolean light = !wall && Math.floorMod(x, 4) == 0 && Math.floorMod(z, 4) == 0;
            w.getBlockAt(x, FLOOR + H, z).setType(light ? Material.SEA_LANTERN : Material.DEEPSLATE_TILES, false);
            w.getBlockAt(x, FLOOR + H + 1, z).setType(Material.BEDROCK, false);
        }
        for (int x = -R; x <= R; x++) for (int z = -R; z <= R; z++) {
            if (Math.abs(x) == R || Math.abs(z) == R) {
                for (int y = FLOOR; y <= FLOOR + H; y++) {
                    Block b = w.getBlockAt(x, y, z);
                    if (b.getType() == Material.IRON_BARS) b.setType(Material.DEEPSLATE_TILES, false);
                }
            }
        }
        fillMine(w);
        plugin.getLogger().info("Built the jail in " + w.getName());
    }

    void fillMine(World w) {
        for (int x = -MINE; x <= MINE; x++) for (int z = -MINE; z <= MINE; z++) for (int y = FLOOR + 1; y <= MINE_TOP; y++) {
            Block b = w.getBlockAt(x, y, z);
            if (b.getType() == Material.AIR || b.getType() == Material.STONE) b.setType(rock(), false);
        }
    }

    private Material rock() {
        double chance = plugin.getConfig().getDouble("jail.coal-chance", 0.35);
        return ThreadLocalRandom.current().nextDouble() < chance ? Material.COAL_ORE : Material.STONE;
    }

    static boolean inMine(Block b) {
        return Math.abs(b.getX()) <= MINE && Math.abs(b.getZ()) <= MINE && b.getY() > FLOOR && b.getY() <= MINE_TOP;
    }

    static boolean coal(Material m) {
        return m == Material.COAL_ORE || m == Material.DEEPSLATE_COAL_ORE;
    }

    // ---- jailing ----------------------------------------------------------------------------

    void jail(UUID id, String name, int coal, String reason, String by) {
        jail(id, name, coal, reason, by, 0);
    }

    /** until: when they're let out even without the coal (0 = only by mining). */
    void jail(UUID id, String name, int coal, String reason, String by, long until) {
        Store.Jail j = plugin.store().jails.get(id);
        if (j == null) {
            j = new Store.Jail();
            j.id = id;
            j.since = System.currentTimeMillis();
            plugin.store().jails.put(id, j);
        }
        j.name = name; j.needed = coal; j.mined = 0; j.reason = reason == null ? "" : reason; j.by = by; j.until = until;
        plugin.store().save();
        Player p = plugin.online(id);
        if (p != null) {
            p.showTitle(Title.title(Msg.MM.deserialize("<red>You're in jail"),
                    Msg.MM.deserialize("<gray>Mine <white>" + coal + "</white> coal to get out"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(800))));
            p.sendMessage(plugin.notices().jail(j, p.getName()));
            send(p);
        }
    }

    /** Lets them out. Returns false if they weren't jailed. */
    boolean release(UUID id, String why) {
        Store.Jail j = plugin.store().jails.remove(id);
        if (j == null) return false;
        plugin.store().save();
        Player p = plugin.online(id);
        if (p != null) {
            Msg.send(p, "<green>You're out of jail" + (why == null || why.isEmpty() ? "!" : ": <white><w></white>"), Msg.p("w", why == null ? "" : why));
            toLobby(p);
        }
        return true;
    }

    Store.Jail of(Player p) {
        return plugin.store().jails.get(JusticeApi.identity(p));
    }

    boolean jailed(Player p) {
        return of(p) != null;
    }

    private void send(Player p) {
        World w = world();
        if (w == null) {
            plugin.getLogger().severe("Couldn't make the jail world, so " + p.getName() + " can't be sent there.");
            return;
        }
        if (isJail(p.getWorld())) {
            arrive(p);
            return;
        }
        moving.add(p.getUniqueId());
        p.teleportAsync(spawn(w)).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            moving.remove(p.getUniqueId());
            if (Boolean.TRUE.equals(ok)) Bukkit.getScheduler().runTaskLater(plugin, () -> arrive(p), 2L);
        }));
    }

    private void arrive(Player p) {
        if (!p.isOnline() || !isJail(p.getWorld()) || !jailed(p)) return;
        inmates.add(p.getUniqueId());
        p.setGameMode(GameMode.SURVIVAL);
        p.setAllowFlight(false);
        p.setFlying(false);
        p.getInventory().clear();
        p.getInventory().setItem(0, pickaxe());
        p.getInventory().setHeldItemSlot(0);
        p.setFoodLevel(20);
        p.setHealth(Math.min(p.getHealth(), p.getAttribute(org.bukkit.attribute.Attribute.MAX_HEALTH).getValue()));
    }

    private void toLobby(Player p) {
        inmates.remove(p.getUniqueId());
        moving.add(p.getUniqueId());
        if (isJail(p.getWorld())) p.getInventory().clear();
        JaceWorlds.get().toLobby(p);
        Bukkit.getScheduler().runTaskLater(plugin, () -> moving.remove(p.getUniqueId()), 40L);
    }

    ItemStack pickaxe() {
        ItemStack it = new ItemStack(Material.STONE_PICKAXE);
        ItemMeta m = it.getItemMeta();
        m.displayName(Msg.MM.deserialize("<!italic><gray>Jail Pickaxe"));
        m.lore(List.of(Msg.MM.deserialize("<!italic><dark_gray>Mine coal ore to get out")));
        m.setUnbreakable(true);
        m.getPersistentDataContainer().set(toolKey, PersistentDataType.BYTE, (byte) 1);
        it.setItemMeta(m);
        return it;
    }

    /** Puts a jailed player in jail, and anyone in jail who isn't jailed (any more) back in the lobby. */
    void check(Player p) {
        if (!p.isOnline() || moving.contains(p.getUniqueId())) return;
        boolean in = isJail(p.getWorld());
        if (jailed(p)) {
            if (!in) send(p);
        } else if (in && (inmates.contains(p.getUniqueId()) || !p.hasPermission("jacejustice.admin"))) {
            toLobby(p);
        }
    }

    void tick() {
        long now = System.currentTimeMillis();
        for (Store.Jail j : new java.util.ArrayList<>(plugin.store().jails.values())) {
            if (j.until > 0 && j.until <= now) release(j.id, "your jail time is up");
        }
        for (Player p : Bukkit.getOnlinePlayers()) {
            check(p);
            Store.Jail j = of(p);
            if (j != null && isJail(p.getWorld())) {
                p.sendActionBar(Msg.MM.deserialize("<gray>Coal: <white>" + j.mined + "</white>/<white>" + j.needed + "</white>  <dark_gray>|</dark_gray>  /appeal"));
            }
        }
    }

    // ---- staff commands ---------------------------------------------------------------------

    void status(CommandSender s, Store.Jail j) {
        Msg.send(s, "<white><n></white> has mined <white>" + j.mined + "</white> of <white>" + j.needed + "</white> coal."
                + (j.until > 0 ? " <gray>Out in <white>" + Msg.formatDuration(Math.max(1000, j.until - System.currentTimeMillis())) + "</white> anyway.</gray>" : "")
                + (j.reason.isEmpty() ? "" : " <gray>Reason: <white><r></white></gray>"), Msg.p("n", j.name), Msg.p("r", j.reason));
    }

    // ---- what jailed players can and can't do ----------------------------------------------

    @EventHandler(priority = EventPriority.HIGH)
    public void onBreak(BlockBreakEvent e) {
        Block b = e.getBlock();
        if (!isJail(b.getWorld())) return;
        Player p = e.getPlayer();
        if (p.getGameMode() == GameMode.CREATIVE && p.hasPermission("jacejustice.admin") && !jailed(p)) return;
        if (!inMine(b)) {
            e.setCancelled(true);
            return;
        }
        e.setCancelled(false);
        e.setDropItems(false);
        e.setExpToDrop(0);
        boolean wasCoal = coal(b.getType());
        regrow(b, plugin.getConfig().getInt("jail.regrow-seconds", 20));
        Store.Jail j = of(p);
        if (j == null || !wasCoal) return;
        j.mined++;
        if (j.mined >= j.needed) {
            Bukkit.getScheduler().runTask(plugin, () -> release(j.id, "you mined all " + j.needed + " coal"));
        } else {
            if (j.mined % 8 == 0) plugin.store().save();
            p.sendActionBar(Msg.MM.deserialize("<gray>Coal: <white>" + j.mined + "</white>/<white>" + j.needed + "</white>"));
        }
    }

    private void regrow(Block b, int seconds) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!b.getType().isAir()) return;
            BoundingBox box = BoundingBox.of(b);
            for (Player p : b.getWorld().getPlayers()) {
                if (p.getBoundingBox().overlaps(box)) {
                    regrow(b, 5);
                    return;
                }
            }
            b.setType(rock(), false);
        }, Math.max(1, seconds) * 20L);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onPlace(BlockPlaceEvent e) {
        if (isJail(e.getBlock().getWorld()) && !(e.getPlayer().getGameMode() == GameMode.CREATIVE
                && e.getPlayer().hasPermission("jacejustice.admin") && !jailed(e.getPlayer()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if (isJail(e.getPlayer().getWorld()) && jailed(e.getPlayer())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (isJail(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onItem(ItemSpawnEvent e) {
        if (isJail(e.getLocation().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (e.getEntity() instanceof Player && isJail(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (isJail(e.getEntity().getWorld())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSpawn(CreatureSpawnEvent e) {
        if (isJail(e.getLocation().getWorld())) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onTeleport(PlayerTeleportEvent e) {
        Player p = e.getPlayer();
        if (moving.contains(p.getUniqueId()) || !jailed(p)) return;
        if (isJail(e.getFrom().getWorld()) && !isJail(e.getTo().getWorld())) {
            e.setCancelled(true);
            Msg.error(p, "You're in jail. Mine your coal to get out, or /appeal.");
        }
    }

    @EventHandler
    public void onRespawn(PlayerRespawnEvent e) {
        if (jailed(e.getPlayer()) && world() != null) e.setRespawnLocation(spawn(world()));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // After Jace Worlds has sent them to the lobby (it waits 3 ticks).
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            Store.Jail j = of(p);
            if (j == null) return;
            check(p);
            Msg.send(p, "<red>You're still in jail. <gray>Mine <white>" + Math.max(0, j.needed - j.mined) + "</white> more coal, or /appeal.");
        }, 10L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        moving.remove(e.getPlayer().getUniqueId());
        inmates.remove(e.getPlayer().getUniqueId());
        plugin.store().save();
    }

    static Component plain(String s) {
        return Component.text(s);
    }
}
