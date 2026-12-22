package com.jace.justice;

import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.data.PlayerData;
import com.jace.worlds.JaceWorlds;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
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
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerGameModeChangeEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.generator.ChunkGenerator;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionAttachment;
import org.bukkit.permissions.PermissionAttachmentInfo;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.util.BoundingBox;

import java.math.BigInteger;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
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
    /** Admins looking around with /jailworld, and the game mode they had before. */
    private final Map<UUID, GameMode> visitors = new HashMap<>();
    /** Takes away every permission a jailed player still has from other plugins. */
    private final Map<UUID, PermissionAttachment> locks = new HashMap<>();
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
        jail(id, name, BigInteger.valueOf(coal), reason, by, 0);
    }

    /** until: when they're let out even without the coal (0 = only by mining). */
    void jail(UUID id, String name, BigInteger coal, String reason, String by, long until) {
        Store.Jail j = plugin.store().jails.get(id);
        if (j == null) {
            j = new Store.Jail();
            j.id = id;
            plugin.store().jails.put(id, j);
        }
        plugin.store().freed.remove(id);
        plugin.store().laterUnbans.remove(Store.LaterUnban.key("jail", id, 0));
        j.since = System.currentTimeMillis();
        j.name = name; j.needed = coal; j.mined = 0; j.reason = reason == null ? "" : reason; j.by = by; j.until = until;
        Player p = plugin.online(id);
        strip(j, p);
        plugin.store().save();
        if (p != null) {
            p.setGameMode(GameMode.SURVIVAL);
            p.showTitle(Title.title(Msg.MM.deserialize("<red>You're in jail"),
                    Msg.MM.deserialize("<gray>Mine <white>" + Coal.text(coal) + "</white> coal to get out"),
                    Title.Times.times(Duration.ofMillis(300), Duration.ofSeconds(4), Duration.ofMillis(800))));
            p.sendMessage(plugin.notices().jail(j, p.getName()));
            send(p);
        }
    }

    boolean release(UUID id, String why) {
        return release(id, why, null);
    }

    /** Lets them out and gives back their rank and permissions. notice: what they see (null: a short line). False if they weren't jailed. */
    boolean release(UUID id, String why, Component notice) {
        Store.Jail j = plugin.store().jails.remove(id);
        if (j == null) return false;
        restore(j);
        Player p = plugin.online(id);
        if (p == null && j.holder != null) {
            Player h = Bukkit.getPlayer(j.holder);
            if (h != null && isJail(h.getWorld())) p = h;
        }
        if (p != null) {
            if (notice != null) p.sendMessage(notice);
            else Msg.send(p, "<green>You're out of jail" + (why == null || why.isEmpty() ? "!" : ": <white><w></white>"), Msg.p("w", why == null ? "" : why));
            toLobby(p);
        } else {
            plugin.store().freed.add(id);
            if (j.holder != null) plugin.store().freed.add(j.holder);
        }
        plugin.store().save();
        return true;
    }

    // ---- taking away and giving back rank and permissions ------------------------------------

    /** Saves their rank, extra ranks, permissions and op on the jail, then takes them all away. */
    private void strip(Store.Jail j, Player p) {
        if (j.stripped) {
            if (p != null) lock(p);
            return;
        }
        UUID real = p != null ? p.getUniqueId() : JaceCore.get().data().find(j.id) != null ? j.id : null;
        if (real == null) return; // a nick that isn't online: done when they're next on as it
        PlayerData d = JaceCore.get().data().get(real);
        OfflinePlayer op = Bukkit.getOfflinePlayer(real);
        j.holder = real;
        j.oldRank = d.rank == null ? "" : d.rank;
        j.oldExtra = new ArrayList<>(d.extraRanks);
        j.oldPerms = new ArrayList<>(d.permissions);
        j.oldOpFromRank = d.opFromRank;
        j.oldOp = op.isOp();
        j.stripped = true;
        d.rank = "";
        d.extraRanks.clear();
        d.permissions.clear();
        d.opFromRank = false;
        d.changed();
        JaceCore.get().data().save(d);
        if (op.isOp()) op.setOp(false);
        plugin.store().save();
        Player online = Bukkit.getPlayer(real);
        if (online != null) {
            try { Hooks.ranks.changed(online); } catch (RuntimeException e) { plugin.getLogger().warning("Couldn't update " + online.getName() + "'s rank: " + e); }
            lock(online);
            online.updateCommands();
        }
        plugin.getLogger().info("Took " + (j.name == null ? real : j.name) + "'s rank and permissions for jail"
                + (j.oldRank.isEmpty() ? "" : " (rank " + j.oldRank + ")") + (j.oldOp ? ", and op" : "") + ". They come back when they're let out.");
    }

    /** Gives back exactly what jail took. Works when they're offline too. */
    private void restore(Store.Jail j) {
        if (!j.stripped || j.holder == null) return;
        PlayerData d = JaceCore.get().data().get(j.holder);
        d.rank = j.oldRank == null ? "" : j.oldRank;
        d.extraRanks.clear();
        d.extraRanks.addAll(j.oldExtra);
        d.permissions.clear();
        d.permissions.addAll(j.oldPerms);
        d.opFromRank = j.oldOpFromRank;
        d.changed();
        JaceCore.get().data().save(d);
        OfflinePlayer op = Bukkit.getOfflinePlayer(j.holder);
        if (j.oldOp && !op.isOp()) op.setOp(true);
        UUID holder = j.holder;
        j.stripped = false;
        j.holder = null;
        Player online = Bukkit.getPlayer(holder);
        if (online != null) {
            unlock(online);
            try { Hooks.ranks.changed(online); } catch (RuntimeException e) { plugin.getLogger().warning("Couldn't update " + online.getName() + "'s rank: " + e); }
            online.updateCommands();
        }
    }

    /** Permissions everyone has anyway (like ones a plugin gives to all players) stay. */
    private static boolean everyone(String perm) {
        Permission p = Bukkit.getPluginManager().getPermission(perm);
        return p != null && (p.getDefault() == PermissionDefault.TRUE || p.getDefault() == PermissionDefault.NOT_OP);
    }

    /** True if they still have a permission jail should have taken. */
    private boolean leaky(Player p) {
        PermissionAttachment mine = locks.get(p.getUniqueId());
        for (PermissionAttachmentInfo info : p.getEffectivePermissions()) {
            if (info.getValue() && info.getAttachment() != mine && !everyone(info.getPermission())) return true;
        }
        return false;
    }

    /** Turns off every permission they have that everyone doesn't have. */
    void lock(Player p) {
        unlock(p);
        List<String> off = new ArrayList<>();
        for (PermissionAttachmentInfo info : p.getEffectivePermissions()) {
            if (info.getValue() && !everyone(info.getPermission())) off.add(info.getPermission());
        }
        if (off.isEmpty()) return;
        PermissionAttachment a = p.addAttachment(plugin);
        for (String perm : off) a.setPermission(perm, false);
        locks.put(p.getUniqueId(), a);
    }

    void unlock(Player p) {
        PermissionAttachment a = locks.remove(p.getUniqueId());
        if (a != null) {
            try { p.removeAttachment(a); } catch (IllegalArgumentException gone) { /* already gone */ }
        }
    }

    /** /jailworld: an admin looks around the jail as a spectator, without being jailed. Again to leave. */
    void visit(Player p) {
        if (jailed(p)) { Msg.error(p, "You're in jail yourself."); return; }
        if (isJail(p.getWorld())) {
            GameMode old = visitors.remove(p.getUniqueId());
            toLobby(p);
            if (old != null) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline()) p.setGameMode(old); }, 20L);
            Msg.ok(p, "You left the jail.");
            return;
        }
        World w = world();
        if (w == null) { Msg.error(p, "The jail world couldn't be made."); return; }
        visitors.put(p.getUniqueId(), p.getGameMode());
        moving.add(p.getUniqueId());
        p.teleportAsync(new Location(w, 0.5, MINE_TOP + 3, 0.5, 0f, 60f)).whenComplete((ok, err) -> Bukkit.getScheduler().runTask(plugin, () -> {
            moving.remove(p.getUniqueId());
            if (!Boolean.TRUE.equals(ok)) { visitors.remove(p.getUniqueId()); Msg.error(p, "Couldn't get you to the jail."); return; }
            p.setGameMode(GameMode.SPECTATOR);
            Msg.ok(p, "You're looking around the jail. You're not jailed. Type /jailworld again to leave.");
        }));
    }

    boolean visiting(Player p) {
        return visitors.containsKey(p.getUniqueId());
    }

    /** Commands a jailed player can still use: none, unless the config lists some. */
    List<String> allowedCommands() {
        List<String> l = new ArrayList<>();
        for (String c : plugin.getConfig().getStringList("jail.commands-allowed")) l.add(c.toLowerCase(Locale.ROOT).replace("/", ""));
        return l;
    }

    boolean canAppeal() {
        return allowedCommands().contains("appeal");
    }

    /** ", or /appeal" when jailed players can use /appeal. */
    String appealHint() {
        return canAppeal() ? ", or /appeal" : "";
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
        strip(of(p), p);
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
        plugin.store().freed.remove(p.getUniqueId());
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
        Store.Jail j = of(p);
        if (j != null) {
            strip(j, p);
            if (!in) send(p);
            return;
        }
        // Their account was stripped for a jail that belongs to a nick they're not on now: give it back for now.
        for (Store.Jail other : plugin.store().jails.values()) {
            if (other.stripped && p.getUniqueId().equals(other.holder)) {
                restore(other);
                plugin.store().save();
            }
        }
        if (in && !visiting(p) && (inmates.contains(p.getUniqueId()) || plugin.store().freed.contains(p.getUniqueId()) || !p.hasPermission("jacejustice.admin"))) {
            toLobby(p);
        } else if (plugin.store().freed.remove(p.getUniqueId())) {
            plugin.store().save();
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
            if (j == null) continue;
            if (p.getGameMode() != GameMode.SURVIVAL) p.setGameMode(GameMode.SURVIVAL);
            if (p.isOp()) p.setOp(false);
            if (j.stripped && leaky(p)) lock(p);
            if (isJail(p.getWorld())) {
                p.sendActionBar(Msg.MM.deserialize("<gray>Coal: <white>" + Coal.text(j.mined) + "</white>/<white>" + Coal.text(j.needed) + "</white>"
                        + (canAppeal() ? "  <dark_gray>|</dark_gray>  /appeal" : "")));
            }
        }
    }

    // ---- staff commands ---------------------------------------------------------------------

    void status(CommandSender s, Store.Jail j) {
        Msg.send(s, "<white><n></white> has mined <white>" + Coal.text(j.mined) + "</white> of <white>" + Coal.text(j.needed) + "</white> coal."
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
        if (j.mined < Long.MAX_VALUE) j.mined++;
        if (j.done()) {
            Bukkit.getScheduler().runTask(plugin, () -> release(j.id, "you mined all " + Coal.text(j.needed) + " coal"));
        } else {
            if (j.mined % 8 == 0) plugin.store().save();
            p.sendActionBar(Msg.MM.deserialize("<gray>Coal: <white>" + Coal.text(j.mined) + "</white>/<white>" + Coal.text(j.needed) + "</white>"));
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
            Msg.error(p, "You're in jail. Mine your coal to get out" + appealHint() + ".");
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
            Msg.send(p, "<red>You're still in jail. <gray>Mine <white>" + Coal.text(j.left()) + "</white> more coal" + appealHint() + ".");
        }, 10L);
    }

    /** No creative (or any mode but survival) while jailed. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGameMode(PlayerGameModeChangeEvent e) {
        if (e.getNewGameMode() != GameMode.SURVIVAL && jailed(e.getPlayer())) {
            e.setCancelled(true);
            Msg.error(e.getPlayer(), "You can't change game mode in jail.");
        }
    }

    /** Jailed players don't even see the commands they can't use. */
    @EventHandler
    public void onCommandList(PlayerCommandSendEvent e) {
        if (!jailed(e.getPlayer())) return;
        List<String> ok = allowedCommands();
        e.getCommands().removeIf(c -> {
            String label = c.toLowerCase(Locale.ROOT);
            int colon = label.indexOf(':');
            return !ok.contains(colon >= 0 ? label.substring(colon + 1) : label);
        });
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        locks.remove(e.getPlayer().getUniqueId());
        GameMode old = visitors.remove(e.getPlayer().getUniqueId());
        if (old != null) e.getPlayer().setGameMode(old);
        moving.remove(e.getPlayer().getUniqueId());
        inmates.remove(e.getPlayer().getUniqueId());
        plugin.store().save();
    }

    static Component plain(String s) {
        return Component.text(s);
    }
}
