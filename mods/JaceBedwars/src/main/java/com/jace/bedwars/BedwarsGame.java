package com.jace.bedwars;

import com.jace.core.Msg;
import com.jace.worlds.Game;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.OwnTeleport;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Bedwars as a Jace Worlds game. Every round is an {@link Arena} on a fresh copy of the map. */
final class BedwarsGame implements Game, OwnTeleport, Listener {
    private final JaceBedwars plugin;
    private final Setup setup;
    private final Map<String, Arena> arenas = new HashMap<>();   // by copy world name
    private final Map<UUID, Long> fireballCooldown = new HashMap<>();
    private int counter;

    BedwarsGame(JaceBedwars plugin, Setup setup) {
        this.plugin = plugin;
        this.setup = setup;
    }

    // ---------------------------------------------------------------- Game

    @Override public String id() { return "bedwars"; }
    @Override public String beatHow() { return "win a game on it (Test play starts one against Easy bots)"; }
    @Override public void test(Player p, GameMap map) { play(p, map, null, com.jace.worlds.BotLevel.EASY); }
    @Override public String name() { return "Bedwars"; }
    @Override public Material icon() { return Material.RED_BED; }
    @Override public String description() { return "<gray>Protect your bed, break theirs.\n<gray>Last team standing wins!"; }

    @Override
    public java.util.Map<java.util.UUID, Integer> wins() {
        java.util.Map<java.util.UUID, Integer> out = new java.util.HashMap<>();
        for (var e : plugin.stats().top("wins", Integer.MAX_VALUE)) out.put(e.id(), e.value());
        return out;
    }

    @Override
    public int playing() {
        int n = 0;
        for (Arena a : arenas.values()) n += a.size();
        return n;
    }

    @Override
    public java.util.List<String> leaderboard() {
        java.util.List<String> out = new java.util.ArrayList<>();
        out.add("<red><bold>BEDWARS</bold></red> <gray>Top Wins");
        var top = plugin.stats().top("wins", 10);
        String[] medal = {"<gold>", "<white>", "<#cd7f32>"};
        for (int i = 0; i < top.size(); i++) {
            var e = top.get(i);
            out.add((i < 3 ? medal[i] : "<gray>") + (i + 1) + ". <white>" + e.name() + " <dark_gray>- <yellow>" + e.value());
        }
        if (top.isEmpty()) out.add("<gray>No wins yet. Be the first!");
        return out;
    }

    @Override
    public String status() {
        int n = playing();
        return n == 0 ? "" : "<green>" + n + " playing";
    }

    @Override
    public List<String> mapInfo(GameMap map) {
        List<String> l = new ArrayList<>();
        int teams = Setup.completeTeams(map).size();
        int size = Setup.teamSize(map);
        l.add("<gray>" + teams + " islands <dark_gray>(" + (teams == 2 ? "1v1 to 4v4" : "Solo and Doubles") + ")");
        for (Arena a : arenas.values()) {
            if (a.map.id().equals(map.id()) && a.joinable()) {
                l.add("<green>" + a.size() + "/" + a.max() + " waiting - join now!");
                break;
            }
        }
        return l;
    }

    // ---------------------------------------------------------------- the game menu: mode, bots, maps

    @Override public List<com.jace.worlds.PlayMode> modes() { return java.util.Arrays.stream(Mode.values()).map(m -> m.play).toList(); }
    @Override public boolean hasBots() { return true; }
    @Override public boolean pvp() { return true; }
    @Override public boolean fits(GameMap map, com.jace.worlds.PlayMode mode) { Mode m = Mode.of(mode); return m == null || m.fits(map); }

    @Override
    public int playing(com.jace.worlds.PlayMode mode) {
        Mode m = Mode.of(mode);
        int n = 0;
        for (Arena a : arenas.values()) if (a.mode == m) n += a.size();
        return n;
    }

    @Override
    public void play(Player p, GameMap map, com.jace.worlds.PlayMode playMode, com.jace.worlds.BotLevel bots) {
        Mode mode = Mode.of(playMode);
        if (mode != null && !mode.fits(map)) {
            Msg.error(p, mode.teams == 2 ? "That map is for Solo and Doubles. Pick a 2-island map for " + mode.nice + "."
                    : "That map only has 2 islands. Pick a bigger map for " + mode.nice + ".");
            return;
        }
        if (Setup.completeTeams(map).size() < 2) {
            Msg.error(p, "That map isn't set up for Bedwars yet (it needs 2 teams).");
            return;
        }
        Arena current = arenaOf(p);
        if (current != null) current.remove(p);
        Arena a = null;
        if (bots == null || bots == com.jace.worlds.BotLevel.NONE) {
            for (Arena x : arenas.values()) {
                if (x.map.id().equals(map.id()) && x.mode == mode && x.joinable() && x.combatFits(p) && (a == null || x.size() > a.size())) a = x;
            }
        }
        if (a == null) a = newArena(map, mode);
        if (a == null) {
            Msg.error(p, "Couldn't set up a round on that map. Tell staff!");
            return;
        }
        if (bots != null && bots != com.jace.worlds.BotLevel.NONE) a.startWithBotsWhenReady(Bot.Level.of(bots));
        Msg.send(p, "<green>Joining Bedwars <white><m></white> on <white><n></white>" + (bots != null && bots != com.jace.worlds.BotLevel.NONE ? " with " + bots.nice() + " bots" : "") + "...",
                Msg.p("m", mode == null ? "" : mode.nice), Msg.p("n", map.name()));
        a.join(p);
    }

    @Override
    public GameMap quickPick(List<GameMap> maps, com.jace.worlds.PlayMode playMode, com.jace.worlds.BotLevel bots) {
        Mode mode = Mode.of(playMode);
        if (bots == null || bots == com.jace.worlds.BotLevel.NONE) {
            Arena best = null;
            for (Arena a : arenas.values()) {
                if (!a.joinable() || a.mode != mode || maps.stream().noneMatch(m -> m.id().equals(a.map.id()))) continue;
                if (best == null || a.size() > best.size()) best = a;
            }
            if (best != null) return best.map;
        }
        List<GameMap> ok = maps.stream().filter(m -> mode == null ? Setup.completeTeams(m).size() >= 2 : mode.fits(m)).toList();
        return ok.isEmpty() ? null : ok.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(ok.size()));
    }

    @Override
    public List<String> stats(Player p) {
        Stats st = plugin.stats();
        java.util.UUID id = p.getUniqueId();
        int wins = st.get(id, "wins"), games = st.get(id, "games"), kills = st.get(id, "kills"), finals = st.get(id, "finals"),
                beds = st.get(id, "beds"), deaths = st.get(id, "deaths");
        if (games == 0) return List.of();
        return List.of("<gray>Wins: <white>" + wins + " <dark_gray>(" + Math.round(100.0 * wins / games) + "% of " + games + " games)",
                "<gray>Kills: <white>" + kills, "<gray>Final kills: <white>" + finals, "<gray>Beds broken: <white>" + beds,
                "<gray>Deaths: <white>" + deaths, "<gray>K/D: <white>" + String.format(java.util.Locale.ROOT, "%.2f", (kills + finals) / (double) Math.max(1, deaths)));
    }

    /** Quick Play: the waiting round with the most players, else a random map. */
    @Override
    public GameMap quickPick(List<GameMap> maps) {
        Arena best = null;
        for (Arena a : arenas.values()) {
            if (!a.joinable() || maps.stream().noneMatch(m -> m.id().equals(a.map.id()))) continue;
            if (best == null || a.size() > best.size()) best = a;
        }
        if (best != null) return best.map;
        List<GameMap> ok = maps.stream().filter(m -> Setup.completeTeams(m).size() >= 2).toList();
        return ok.isEmpty() ? null : ok.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(ok.size()));
    }

    @Override public List<String> problems(GameMap map) { return Setup.problems(map); }
    @Override public void startEditing(Player p, GameMap map) { setup.startEditing(p, map); }
    @Override public void leave(Player p) { setup.stopEditing(p); }

    @Override
    public void play(Player p, GameMap map) {
        if (Setup.completeTeams(map).size() < 2) {
            Msg.error(p, "That map isn't set up for Bedwars yet (it needs 2 teams).");
            return;
        }
        Arena current = arenaOf(p);
        if (current != null) current.remove(p);
        Arena a = null;
        for (Arena x : arenas.values()) {
            if (x.map.id().equals(map.id()) && x.joinable() && x.combatFits(p) && (a == null || x.size() > a.size())) a = x;
        }
        if (a == null) a = newArena(map, null);
        if (a == null) {
            Msg.error(p, "Couldn't set up a round on that map. Tell staff!");
            return;
        }
        Msg.send(p, "<green>Joining Bedwars on <white><n></white>...", Msg.p("n", map.name()));
        a.join(p);
    }

    // ---------------------------------------------------------------- arenas

    /** A fresh round on a new copy of the map, or null if the copy failed. */
    Arena newArena(GameMap map, Mode mode) {
        World w = JaceWorlds.get().maps().copyForGame(map, "bw_" + map.id() + "_" + (++counter));
        if (w == null) return null;
        Arena a = new Arena(plugin, this, map, w, mode);
        arenas.put(w.getName(), a);
        return a;
    }

    @Override
    public boolean joinWith(Player member, Player leader) {
        Arena a = arenaOf(leader);
        if (a == null) return false;
        Arena current = arenaOf(member);
        if (current == a) return true;
        if (current != null) current.remove(member);
        return a.joinFollowing(member);
    }

    Arena arenaOf(Player p) {
        for (Arena a : arenas.values()) if (a.has(p)) return a;
        return null;
    }

    Arena arenaIn(World w) {
        return w == null ? null : arenas.get(w.getName());
    }

    List<Arena> arenas() {
        return new ArrayList<>(arenas.values());
    }

    void forget(Arena a) {
        arenas.values().remove(a);
    }

    void closeAll() {
        for (Arena a : arenas()) a.close();
    }

    /** The arena this player is in, only if they're in its world right now. */
    private Arena here(Player p) {
        Arena a = arenaIn(p.getWorld());
        return a != null && a.has(p) ? a : null;
    }

    // ---------------------------------------------------------------- leaving

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Arena a = arenaIn(e.getFrom());
        if (a != null && !com.jace.worlds.GamePause.keepSpot(a, e.getPlayer())) a.remove(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onQuit(PlayerQuitEvent e) {
        Arena a = arenaOf(e.getPlayer());
        if (a != null && !com.jace.worlds.GamePause.keepSpot(a, e.getPlayer())) a.remove(e.getPlayer());
    }

    // ---------------------------------------------------------------- damage and death

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        Entity ent = e.getEntity();
        Arena world = arenaIn(ent.getWorld());
        if (world == null) return;
        if (!(ent instanceof Player p)) {
            Bot skinOf = world.botBySkin(ent);
            if (skinOf != null) {
                // Hits on the player-looking skin go to the bot's real body.
                e.setCancelled(true);
                if (e instanceof EntityDamageByEntityEvent by && skinOf.alive() && world.phase() == Arena.Phase.PLAYING)
                    skinOf.body.damage(e.getDamage(), by.getDamager());
                return;
            }
            Bot bot = world.botOf(ent);
            if (bot != null) {
                // Bots: no friendly fire, and they hit back.
                if (e instanceof EntityDamageByEntityEvent by) {
                    Player attacker = attacker(by.getDamager());
                    Bot otherBot = world.botOf(by.getDamager());
                    if (attacker != null && (!world.playing(attacker) || world.teamOf(attacker) == bot.team)) { e.setCancelled(true); return; }
                    if (otherBot != null && otherBot.team == bot.team) { e.setCancelled(true); return; }
                    if (attacker != null) bot.hurtBy(attacker);
                    if (otherBot != null) { bot.lastBotHit = otherBot; bot.lastBotHitAt = System.currentTimeMillis(); bot.hurtBy(otherBot.body); }
                }
                if (world.phase() != Arena.Phase.PLAYING) e.setCancelled(true);
                return;
            }
            if (ent.getPersistentDataContainer().has(plugin.key())) e.setCancelled(true);   // shopkeepers
            return;
        }
        Arena a = here(p);
        if (a == null) return;
        if (!a.playing(p)) {
            e.setCancelled(true);
            if (e.getCause() == EntityDamageEvent.DamageCause.VOID) p.teleportAsync(a.waiting());
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            e.setCancelled(true);
            a.die(p);
            return;
        }
        if (e instanceof EntityDamageByEntityEvent by) {
            Bot bot = a.botOf(by.getDamager());
            if (bot != null) {
                if (bot.team == a.teamOf(p)) { e.setCancelled(true); return; }
                a.hitBy(p, by.getDamager().getUniqueId());
            }
            Player attacker = attacker(by.getDamager());
            if (attacker != null && attacker != p) {
                if (!a.has(attacker) || !a.playing(attacker) || a.sameTeam(p, attacker)) {
                    e.setCancelled(true);
                    return;
                }
                a.hit(p, attacker);
            }
        }
        if (e.isCancelled()) return;
        if (p.getHealth() - e.getFinalDamage() <= 0) {
            e.setCancelled(true);
            a.die(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBotHurt(EntityDamageEvent e) {
        Arena a = arenaIn(e.getEntity().getWorld());
        if (a == null) return;
        Bot bot = a.botOf(e.getEntity());
        if (bot != null) bot.hurtAnimation();
    }

    void syncBots() {
        for (Arena a : arenas.values()) a.syncBots();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBotDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        Arena a = arenaIn(e.getEntity().getWorld());
        if (a == null) return;
        Bot bot = a.botOf(e.getEntity());
        if (bot == null) return;
        e.getDrops().clear();
        e.setDroppedExp(0);
        a.botDied(bot, e.getEntity().getKiller());
    }

    @EventHandler(ignoreCancelled = true)
    public void onBotTarget(org.bukkit.event.entity.EntityTargetEvent e) {
        Arena a = arenaIn(e.getEntity().getWorld());
        Bot b = a == null ? null : a.botOf(e.getEntity());
        if (b != null && !b.ownSkin(e.getTarget())) e.setCancelled(true);   // bots pick their own fights (see Bot.keepAwake)
    }

    @EventHandler(ignoreCancelled = true)
    public void onBotBurn(org.bukkit.event.entity.EntityCombustEvent e) {
        Arena a = arenaIn(e.getEntity().getWorld());
        if (a != null && a.botOf(e.getEntity()) != null && !(e instanceof org.bukkit.event.entity.EntityCombustByBlockEvent)) e.setCancelled(true);
    }

    private static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        if (damager instanceof TNTPrimed t && t.getSource() instanceof Player p) return p;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Arena a = here(e.getPlayer());
        if (a == null) return;
        e.setCancelled(true);
        e.getDrops().clear();
        a.die(e.getPlayer());
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getBlockY() == e.getFrom().getBlockY()) return;
        Player p = e.getPlayer();
        Arena a = here(p);
        if (a == null || e.getTo().getY() >= a.voidY()) return;
        if (a.playing(p)) a.die(p);
        else if (a.phase() != Arena.Phase.PLAYING) p.teleportAsync(a.waiting());
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (arenaIn(e.getEntity().getWorld()) != null) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- blocks

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Arena a = arenaIn(e.getBlock().getWorld());
        if (a == null) return;
        Player p = e.getPlayer();
        if (!a.has(p) || !a.playing(p)) {
            if (p.getGameMode() == org.bukkit.GameMode.CREATIVE && p.hasPermission("jacebedwars.owner")) { a.placed(e.getBlockPlaced()); return; }
            e.setCancelled(true);
            return;
        }
        Block b = e.getBlockPlaced();
        if (a.protectedSpot(b.getLocation())) {
            e.setCancelled(true);
            Msg.error(p, "You can't build right here.");
            return;
        }
        if (b.getType() == Material.TNT) {
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (b.getType() != Material.TNT) return;
                Arena.setRecorded(b, Material.AIR, true);
                b.getWorld().spawn(b.getLocation().add(0.5, 0, 0.5), TNTPrimed.class, t -> {
                    t.setFuseTicks(52);
                    t.setSource(p);
                });
            });
            return;
        }
        a.placed(b);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Arena a = arenaIn(e.getBlock().getWorld());
        if (a == null) return;
        Player p = e.getPlayer();
        Block b = e.getBlock();
        if (p.getGameMode() == org.bukkit.GameMode.CREATIVE && p.hasPermission("jacebedwars.owner")) {
            // Owners in creative can break anything (to fix a map mid-round); beds still count as broken.
            Team owner = a.bedOwner(b);
            if (owner != null && a.state(owner).bed) a.breakBedByOwner(p, owner);
            a.unplaced(b);
            e.setDropItems(false);
            return;
        }
        if (!a.has(p) || !a.playing(p)) {
            e.setCancelled(true);
            return;
        }
        Team owner = a.bedOwner(b);
        if (owner != null) {
            if (!a.breakBed(p, owner)) e.setCancelled(true);
            else e.setDropItems(false);
            return;
        }
        if (!a.placedByPlayer(b)) {
            e.setCancelled(true);
            Msg.error(p, "You can only break blocks players placed.");
            return;
        }
        a.unplaced(b);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        Arena a = arenaIn(e.getLocation().getWorld());
        if (a == null) return;
        filter(a, e.blockList());
        e.setYield(0);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        Arena a = arenaIn(e.getBlock().getWorld());
        if (a == null) return;
        filter(a, e.blockList());
        e.setYield(0);
    }

    private static void filter(Arena a, List<Block> blocks) {
        blocks.removeIf(b -> !a.placedByPlayer(b) || b.getType().name().endsWith("GLASS") || b.getType() == Material.OBSIDIAN || b.getType() == Material.END_STONE);
        for (Block b : blocks) a.unplaced(b);
    }

    // ---------------------------------------------------------------- items, shopkeepers, inventory

    /**
     * Right-clicking a bed with a block (sneaking or not) puts the block on the side of the bed you clicked, on top
     * if you clicked the top. Goes through the normal place checks (BlockPlaceEvent), so build rules still apply.
     */
    private boolean placeOnBed(Player p, Arena a, PlayerInteractEvent e) {
        ItemStack it = e.getItem();
        if (it == null || e.getHand() == null || !it.getType().isBlock() || it.getType().isAir() || plugin.itemId(it) != null
                || org.bukkit.Tag.BEDS.isTagged(it.getType()) || !(it.getType().isSolid() || it.getType() == Material.TNT)) return false;
        e.setCancelled(true);
        if (!a.has(p) || !a.playing(p)) return true;
        Block bed = e.getClickedBlock();
        Block target = bed.getRelative(e.getBlockFace());
        if (!target.getType().isAir() && !target.isReplaceable()) return true;
        boolean blocked = !target.getWorld().getNearbyEntities(org.bukkit.util.BoundingBox.of(target),
                en -> en instanceof org.bukkit.entity.LivingEntity && !(en instanceof org.bukkit.entity.ArmorStand) && !en.isDead()).isEmpty();
        if (blocked) return true;
        org.bukkit.block.BlockState before = target.getState();
        target.setType(it.getType(), true);
        BlockPlaceEvent ev = new BlockPlaceEvent(target, before, bed, it, p, true, e.getHand());
        Bukkit.getPluginManager().callEvent(ev);
        if (ev.isCancelled() || !ev.canBuild()) {
            before.update(true, false);
            return true;
        }
        if (p.getGameMode() != org.bukkit.GameMode.CREATIVE) it.setAmount(it.getAmount() - 1);
        target.getWorld().playSound(target.getLocation().add(0.5, 0.5, 0.5), target.getBlockData().getSoundGroup().getPlaceSound(), 1f, 0.8f);
        p.swingHand(e.getHand());
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        Arena a = arenaIn(p.getWorld());
        if (a == null) return;
        if (e.getAction() == Action.RIGHT_CLICK_BLOCK && e.getClickedBlock() != null && e.getClickedBlock().getType().name().endsWith("_BED")) {
            e.setUseInteractedBlock(Event.Result.DENY);   // no sleeping or setting spawn
            if (placeOnBed(p, a, e)) return;
        }
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        String id = plugin.itemId(e.getItem());
        if ("leave".equals(id)) {
            e.setCancelled(true);
            JaceWorlds.get().toLobby(p);
        } else if ("vsbots".equals(id)) {
            e.setCancelled(true);
            if (!a.has(p)) return;
            com.jace.worlds.Menu m = new com.jace.worlds.Menu(3, "<dark_gray>Play vs Bots");
            Material[] icons = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD};
            String[] about = {"<gray>Slow, and they wait a while\n<gray>before coming for your bed.",
                    "<gray>A fair fight.", "<gray>Fast bridgers that rush\n<gray>your bed early. Good luck!"};
            int slot = 11;
            for (Bot.Level lv : Bot.Level.values()) {
                m.button(slot, com.jace.worlds.Menu.item(icons[lv.ordinal()], "<green><bold>" + lv.nice(), about[lv.ordinal()].split("\n")), c -> {
                    p.closeInventory();
                    if (a.phase() == Arena.Phase.WAITING || a.phase() == Arena.Phase.COUNTDOWN) a.startWithBots(lv);
                });
                slot += 2;
            }
            m.open(p);
        } else if ("solo".equals(id)) {
            e.setCancelled(true);
            if (!a.has(p)) return;
            if (!a.startPractice()) Msg.error(p, "Try it solo works when you're the only one here. Use <white>Play vs Bots</white> with friends.");
        } else if ("fireball".equals(id) && a.playing(p)) {
            e.setCancelled(true);
            long now = System.currentTimeMillis();
            if (now - fireballCooldown.getOrDefault(p.getUniqueId(), 0L) < 500) return;
            fireballCooldown.put(p.getUniqueId(), now);
            ItemStack it = e.getItem();
            it.setAmount(it.getAmount() - 1);
            Fireball fb = p.launchProjectile(Fireball.class);
            plugin.gadgets().marked(fb);
            fb.setYield(2f);
            fb.setIsIncendiary(false);
            fb.setVelocity(p.getLocation().getDirection().multiply(1.4));
        }
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityUse(PlayerInteractEntityEvent e) {
        String kind = e.getRightClicked().getPersistentDataContainer().get(plugin.key(), PersistentDataType.STRING);
        if (kind == null) return;
        e.setCancelled(true);
        if (e.getHand() != org.bukkit.inventory.EquipmentSlot.HAND) return;   // fires once per hand
        Player p = e.getPlayer();
        Arena a = here(p);
        if (a == null || !a.playing(p)) return;
        if (kind.equals("shop")) Shop.open(a, p); else if (kind.equals("upgrades")) Shop.upgrades(a, p);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Arena a = here(e.getPlayer());
        if (a == null) return;
        Material m = e.getItemDrop().getItemStack().getType();
        String n = m.name();
        if (!a.playing(e.getPlayer()) || n.endsWith("_SWORD") || n.endsWith("_PICKAXE") || n.endsWith("_AXE") || m == Material.SHEARS
                || plugin.itemId(e.getItemDrop().getItemStack()) != null && !"fireball".equals(plugin.itemId(e.getItemDrop().getItemStack()))) {
            e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onClick(InventoryClickEvent e) {
        if (e.getWhoClicked() instanceof Player p && here(p) != null && e.getSlotType() == InventoryType.SlotType.ARMOR) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        if (arenaIn(e.getWhoClicked().getWorld()) != null) e.setCancelled(true);
    }

    /** Used by /bw start. */
    Arena arenaFor(Player p, Location fallback) {
        Arena a = arenaOf(p);
        return a != null ? a : arenaIn(fallback.getWorld());
    }
}
