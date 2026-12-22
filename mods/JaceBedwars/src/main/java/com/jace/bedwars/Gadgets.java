package com.jace.bedwars;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.GameRule;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.block.data.type.Ladder;
import org.bukkit.entity.Egg;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Fireball;
import org.bukkit.entity.IronGolem;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.entity.Silverfish;
import org.bukkit.entity.Snowman;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.block.EntityBlockFormEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.ProjectileHitEvent;
import org.bukkit.event.player.PlayerBucketEmptyEvent;
import org.bukkit.event.player.PlayerEggThrowEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.EquipmentSlot;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitRunnable;
import org.bukkit.util.Vector;

/**
 * The newer shop items and rules: fireballs that break blocks, bridge eggs, lucky chests, snow and iron golems,
 * pop-up towers, water, and teammates sharing what drops at their generator.
 */
final class Gadgets implements Listener {
    private final JaceBedwars plugin;
    private final BedwarsGame game;
    private final Map<UUID, Long> cooldown = new HashMap<>();

    Gadgets(JaceBedwars plugin, BedwarsGame game) {
        this.plugin = plugin;
        this.game = game;
    }

    private boolean cooled(Player p, long ms) {
        long now = System.currentTimeMillis();
        if (now - cooldown.getOrDefault(p.getUniqueId(), 0L) < ms) return false;
        cooldown.put(p.getUniqueId(), now);
        return true;
    }

    private static void takeOne(Player p, EquipmentSlot hand) {
        if (p.getGameMode() == GameMode.CREATIVE) return;
        ItemStack it = p.getInventory().getItem(hand);
        it.setAmount(it.getAmount() - 1);
    }

    // ---------------------------------------------------------------- fireballs

    /** Called when a player throws a fireball, so it breaks blocks when it lands. */
    void marked(Fireball fb) {
        fb.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, "fireball");
    }

    /**
     * Map copies have mob griefing off (so nothing else breaks the map), and Minecraft only lets fireballs break blocks
     * when it's on. So we make the explosion ourselves with it on for that moment; the explode filter in
     * {@link BedwarsGame} still only lets blocks players placed break (not glass, end stone or obsidian).
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onFireballHit(ProjectileHitEvent e) {
        if (!(e.getEntity() instanceof Fireball fb)) return;
        Arena a = game.arenaIn(fb.getWorld());
        if (a == null || !"fireball".equals(fb.getPersistentDataContainer().get(plugin.key(), PersistentDataType.STRING))) return;
        e.setCancelled(true);
        explode(fb, a);
    }

    void explode(Fireball fb, Arena a) {
        if (!fb.isValid()) return;
        World w = fb.getWorld();
        Location at = fb.getLocation();
        float power = fb.getYield() <= 0 ? 2f : fb.getYield();
        Boolean before = w.getGameRuleValue(GameRule.MOB_GRIEFING);
        w.setGameRule(GameRule.MOB_GRIEFING, true);
        try {
            w.createExplosion(at, power, false, true, fb);
        } finally {
            w.setGameRule(GameRule.MOB_GRIEFING, before != null && before);
        }
        fb.remove();
    }

    // ---------------------------------------------------------------- right-click items

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() != Action.RIGHT_CLICK_AIR && e.getAction() != Action.RIGHT_CLICK_BLOCK) return;
        Player p = e.getPlayer();
        Arena a = game.arenaIn(p.getWorld());
        if (a == null || e.getHand() == null) return;
        String id = plugin.itemId(e.getItem());
        if (id == null) return;
        switch (id) {
            case "bridgeegg" -> {
                e.setCancelled(true);
                if (!a.playing(p) || !cooled(p, 400)) return;
                takeOne(p, e.getHand());
                Egg egg = p.launchProjectile(Egg.class);
                egg.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, "bridgeegg");
                bridge(a, egg, a.teamOf(p));
                p.playSound(p.getLocation(), Sound.ENTITY_EGG_THROW, 1f, 1f);
            }
            case "snowgolem", "irongolem" -> {
                e.setCancelled(true);
                if (!a.playing(p) || e.getClickedBlock() == null || !cooled(p, 400)) return;
                Block at = e.getClickedBlock().getRelative(e.getBlockFace());
                if (!at.isPassable() || !at.getRelative(BlockFace.UP).isPassable()) { Msg.error(p, "No room for it there."); return; }
                takeOne(p, e.getHand());
                a.spawnGolem(at.getLocation().add(0.5, 0, 0.5), a.teamOf(p), id.equals("irongolem"), p);
            }
            case "tower" -> {
                e.setCancelled(true);
                if (!a.playing(p) || e.getClickedBlock() == null || !cooled(p, 600)) return;
                Block base = e.getClickedBlock().getRelative(e.getBlockFace() == BlockFace.DOWN ? BlockFace.UP : e.getBlockFace());
                takeOne(p, e.getHand());
                tower(a, base, p.getFacing(), a.teamOf(p));
            }
            default -> { }
        }
    }

    /** No chicks from bridge eggs. */
    @EventHandler
    public void onEgg(PlayerEggThrowEvent e) {
        if (game.arenaIn(e.getEgg().getWorld()) != null) e.setHatching(false);
    }

    /** The egg lays a path of wool two blocks under where it flies, for up to about 30 blocks. */
    private void bridge(Arena a, Egg egg, Team t) {
        if (t == null) return;
        new BukkitRunnable() {
            int ticks, laid;
            Location last = egg.getLocation();

            @Override
            public void run() {
                if (!egg.isValid() || ticks++ > 40 || laid > 32 || a.phase() != Arena.Phase.PLAYING) { cancel(); return; }
                Location now = egg.getLocation();
                // Fill every block between the last spot and this one, so a fast egg leaves no gaps.
                Vector step = now.toVector().subtract(last.toVector());
                int n = (int) Math.ceil(step.length() / 0.5);
                for (int i = 1; i <= n; i++) {
                    Location l = last.clone().add(step.clone().multiply(i / (double) n));
                    if (ticks < 3) continue;   // not right under the thrower
                    Block b = l.clone().subtract(0, 2, 0).getBlock();
                    if (!b.getType().isAir() || a.protectedSpot(b.getLocation()) || b.getY() < a.voidY() + 5) continue;
                    a.botPlace(b, t);
                    laid++;
                }
                if (ticks % 2 == 0) egg.getWorld().playSound(now, Sound.BLOCK_WOOL_PLACE, 0.6f, 1.2f);
                last = now;
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    /** A little tower: walls of team wool around a ladder, built in a second. */
    private void tower(Arena a, Block base, BlockFace facing, Team t) {
        if (t == null) return;
        BlockFace back = facing, left = turn(facing);
        List<Block> walls = new ArrayList<>();
        List<Block> ladders = new ArrayList<>();
        for (int y = 0; y < 6; y++) {
            for (int f = -1; f <= 1; f++) {
                for (int s = -1; s <= 1; s++) {
                    Block b = base.getRelative(back.getModX() * f + left.getModX() * s, y, back.getModZ() * f + left.getModZ() * s);
                    if (f == 0 && s == 0) { if (y < 5) ladders.add(b); continue; }
                    if (f == -1 && s == 0 && y < 2) continue;   // the way in, toward you
                    if (y == 5 && f != 0 && s != 0) continue;   // gaps in the top so you can see out
                    walls.add(b);
                }
            }
        }
        List<Runnable> steps = new ArrayList<>();
        for (Block b : walls) steps.add(() -> { if (b.getType().isAir() && !a.protectedSpot(b.getLocation())) a.botPlace(b, t); });
        for (Block b : ladders) steps.add(() -> {
            if (!b.getType().isAir() || a.protectedSpot(b.getLocation())) return;
            org.bukkit.block.data.BlockData was = b.getBlockData();
            b.setType(Material.LADDER, false);
            if (b.getBlockData() instanceof Ladder l) { l.setFacing(back.getOppositeFace()); b.setBlockData(l, false); }
            com.jace.worlds.Replays.changed(b, was);
            a.placed(b);
        });
        new BukkitRunnable() {
            int i;

            @Override
            public void run() {
                for (int k = 0; k < 4 && i < steps.size(); k++, i++) steps.get(i).run();
                base.getWorld().playSound(base.getLocation(), Sound.BLOCK_WOOL_PLACE, 0.8f, 1f);
                if (i >= steps.size() || a.phase() != Arena.Phase.PLAYING) cancel();
            }
        }.runTaskTimer(plugin, 1L, 1L);
    }

    private static BlockFace turn(BlockFace f) {
        return switch (f) { case NORTH -> BlockFace.EAST; case EAST -> BlockFace.SOUTH; case SOUTH -> BlockFace.WEST; default -> BlockFace.NORTH; };
    }

    // ---------------------------------------------------------------- lucky chests

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        if (!"luckychest".equals(plugin.itemId(e.getItemInHand()))) return;
        Arena a = game.arenaIn(e.getBlock().getWorld());
        if (a == null) return;
        Block b = e.getBlockPlaced();
        Player p = e.getPlayer();
        b.getWorld().playSound(b.getLocation(), Sound.BLOCK_CHEST_LOCKED, 1f, 1.2f);
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (b.getType() != Material.CHEST) return;
            a.unplaced(b);
            Arena.setRecorded(b, Material.AIR, true);
            Location at = b.getLocation().add(0.5, 0.5, 0.5);
            b.getWorld().spawnParticle(Particle.TOTEM_OF_UNDYING, at, 40, 0.3, 0.4, 0.3, 0.3);
            b.getWorld().playSound(at, Sound.BLOCK_CHEST_OPEN, 1f, 1f);
            if (p.isOnline() && a.playing(p)) luck(a, p, at);
        }, 20L);
    }

    /** What's in a lucky chest: mostly good things, sometimes a little bad luck. */
    void luck(Arena a, Player p, Location at) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        World w = at.getWorld();
        if (r.nextInt(100) < 72) {
            ItemStack[] prizes = switch (r.nextInt(11)) {
                case 0 -> new ItemStack[] {new ItemStack(Material.IRON_INGOT, 24), new ItemStack(Material.GOLD_INGOT, 6)};
                case 1 -> new ItemStack[] {new ItemStack(Material.DIAMOND, 3)};
                case 2 -> new ItemStack[] {new ItemStack(Material.EMERALD, 2)};
                case 3 -> new ItemStack[] {new ItemStack(Material.GOLDEN_APPLE, 2)};
                case 4 -> new ItemStack[] {Shop.entry("fireball").stack().apply(a.teamOf(p)).asQuantity(2)};
                case 5 -> new ItemStack[] {new ItemStack(Material.ENDER_PEARL)};
                case 6 -> new ItemStack[] {Shop.potion(PotionEffectType.SPEED, 45, 1, "Speed II Potion", org.bukkit.Color.AQUA)};
                case 7 -> new ItemStack[] {Shop.bridgeEgg(), Shop.bridgeEgg()};
                case 8 -> new ItemStack[] {new ItemStack(Material.TNT, 2)};
                case 9 -> new ItemStack[] {new ItemStack(a.teamOf(p).wool, 48)};
                default -> new ItemStack[] {Arena.unbreakable(new ItemStack(Material.BOW)), new ItemStack(Material.ARROW, 8)};
            };
            for (ItemStack it : prizes) p.getInventory().addItem(it).values().forEach(left -> w.dropItem(p.getLocation(), left));
            Msg.raw(p, "<gold><bold>Lucky!</bold> <gray>You got " + String.join(", ", java.util.Arrays.stream(prizes).map(Gadgets::nice).toList()) + ".");
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 1f, 1.4f);
            return;
        }
        switch (r.nextInt(5)) {
            case 0 -> {
                w.strikeLightningEffect(p.getLocation());
                p.damage(3);
                Msg.raw(p, "<red><bold>Unlucky!</bold> <gray>Zap!");
            }
            case 1 -> {
                p.setVelocity(new Vector(0, 1.1, 0));
                Msg.raw(p, "<red><bold>Unlucky!</bold> <gray>Wheee!");
            }
            case 2 -> {
                p.addPotionEffect(new PotionEffect(PotionEffectType.SLOWNESS, 20 * 8, 1));
                Msg.raw(p, "<red><bold>Unlucky!</bold> <gray>Slowness for a bit.");
            }
            case 3 -> {
                for (int i = 0; i < 3; i++) {
                    Silverfish s = w.spawn(at, Silverfish.class, x -> { x.setPersistent(false); x.setTarget(p); });
                    Bukkit.getScheduler().runTaskLater(plugin, s::remove, 20L * 20);
                }
                Msg.raw(p, "<red><bold>Unlucky!</bold> <gray>Bugs!");
            }
            default -> Msg.raw(p, "<yellow>The chest was empty. Better luck next time!");
        }
        p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 0.8f);
    }

    private static String nice(ItemStack it) {
        String name = it.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        if (it.getType().name().endsWith("_WOOL")) name = "wool";
        if (it.getType() == Material.IRON_INGOT) name = "iron";
        if (it.getType() == Material.GOLD_INGOT) name = "gold";
        if (it.getType() == Material.FIRE_CHARGE) name = "fireball";
        if (it.getType() == Material.EGG) name = "bridge egg";
        if (it.getType() == Material.POTION) name = "speed potion";
        return it.getAmount() + " " + name;
    }

    // ---------------------------------------------------------------- golems

    /** Golems only go after the other teams (and never the snow on the ground). */
    @EventHandler(ignoreCancelled = true)
    public void onGolemTarget(EntityTargetEvent e) {
        Arena a = game.arenaIn(e.getEntity().getWorld());
        if (a == null) return;
        Team t = a.golemTeam(e.getEntity());
        if (t == null) return;
        if (e.getTarget() == null) return;
        if (!(e.getTarget() instanceof LivingEntity target) || !a.enemyOf(t, target)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onSnow(EntityBlockFormEvent e) {
        if (e.getEntity() instanceof Snowman && game.arenaIn(e.getBlock().getWorld()) != null) e.setCancelled(true);
    }

    /** No hurting your own team's golems, and their snowballs and punches don't hurt their own team. */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onGolemDamage(EntityDamageByEntityEvent e) {
        Arena a = game.arenaIn(e.getEntity().getWorld());
        if (a == null) return;
        Entity by = e.getDamager();
        Entity source = by instanceof Projectile pr && pr.getShooter() instanceof Entity s ? s : by;
        Team golemOfVictim = a.golemTeam(e.getEntity());
        Bot hitBot = a.botOf(e.getEntity());
        if (hitBot != null && a.golemTeam(source) != null && a.golemTeam(source) != hitBot.team && source instanceof LivingEntity le) hitBot.hurtBy(le);
        if (golemOfVictim != null) {
            Team attacker = source instanceof Player p ? a.teamOf(p) : a.botOf(source) != null ? a.botOf(source).team : a.golemTeam(source);
            if (attacker == golemOfVictim || (source instanceof Player p && !a.playing(p))) e.setCancelled(true);
            return;
        }
        Team golemOfAttacker = a.golemTeam(source);
        if (golemOfAttacker == null) return;
        Entity victim = e.getEntity();
        Bot skin = a.botBySkin(victim);
        if (skin != null) victim = skin.body;
        if (victim instanceof LivingEntity le && !a.enemyOf(golemOfAttacker, le)) e.setCancelled(true);
        else if (victim instanceof Player p && a.playing(p)) a.hitBy(p, source.getUniqueId());
    }

    // ---------------------------------------------------------------- water

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onWater(PlayerBucketEmptyEvent e) {
        Arena a = game.arenaIn(e.getBlock().getWorld());
        if (a == null) return;
        Player p = e.getPlayer();
        if (!a.playing(p) || a.protectedSpot(e.getBlock().getLocation())) { e.setCancelled(true); return; }
        // The bucket is used up, like in most Bedwars games.
        Bukkit.getScheduler().runTask(plugin, () -> {
            for (EquipmentSlot s : new EquipmentSlot[] {EquipmentSlot.HAND, EquipmentSlot.OFF_HAND}) {
                ItemStack it = p.getInventory().getItem(s);
                if (it.getType() == Material.BUCKET) { p.getInventory().setItem(s, null); break; }
            }
        });
    }

    // ---------------------------------------------------------------- sharing at the generator

    /**
     * When someone picks up iron, gold or emeralds at their team's generator, teammates standing on it get the same
     * (so a team isn't fighting over its own generator).
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Arena a = game.arenaIn(p.getWorld());
        if (a == null || !a.playing(p)) return;
        Item item = e.getItem();
        if (!a.isGenDrop(item)) return;
        Team t = a.teamOf(p);
        Location gen = a.genOf(t);
        if (gen == null || gen.distanceSquared(item.getLocation()) > 2.5 * 2.5) return;
        a.shareGen(t, item.getItemStack().getType(), item.getItemStack().getAmount() - e.getRemaining(), p, null, gen);
    }

    /** Golems and silverfish from lucky chests don't drop anything. */
    @EventHandler
    public void onDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        if (game.arenaIn(e.getEntity().getWorld()) == null) return;
        if (e.getEntity() instanceof IronGolem || e.getEntity() instanceof Snowman || e.getEntity() instanceof Silverfish) {
            e.getDrops().clear();
            e.setDroppedExp(0);
        }
    }
}
