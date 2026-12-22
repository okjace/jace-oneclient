package com.jace.bedwars;

import com.destroystokyo.paper.entity.Pathfinder;
import com.jace.core.Msg;
import com.jace.worlds.BotLevel;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.BlockFace;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.util.Vector;

/**
 * A Bedwars bot that plays like a person: it looks like a player (a mannequin with a skin), collects iron and gold
 * at its generator, buys blocks, swords and armor, covers its bed, bridges to enemy beds, breaks through their
 * defense and fights. Underneath is an invisible zombie that does the walking (Minecraft's pathfinding).
 */
final class Bot {
    enum Level {
        // Hard used to be faster at everything, which made it rush with a wooden sword and fall off its own
        // bridges, so it lost to Easy. Now harder bots bridge faster but safely, gear up first and fight better.
        EASY(0.21, 8, 6, 3, 75, 0.25, 0.10, 0),
        NORMAL(0.23, 12, 4, 2, 40, 0.6, 0.15, 1),
        HARD(0.25, 18, 3, 1, 25, 0.95, 0.21, 2);

        final double speed;
        final int sight;          // blocks: how far it notices enemies
        final int hitEvery;       // arena ticks (5 game ticks) between hits
        final int stepEvery;      // arena ticks between bridge blocks
        final int attackAfter;    // seconds into the round before rushers go for beds
        final double smart;       // chance to do the "good player" things (cover the bed, buy armor)
        final double bridgeSpeed; // blocks per game tick while bridging
        final int gearBeforeRush; // 0: rush with anything, 1: a stone sword first, 2: a stone sword and chain armor

        Level(double speed, int sight, int hitEvery, int stepEvery, int attackAfter, double smart, double bridgeSpeed, int gearBeforeRush) {
            this.bridgeSpeed = bridgeSpeed;
            this.gearBeforeRush = gearBeforeRush;
            this.speed = speed;
            this.sight = sight;
            this.hitEvery = hitEvery;
            this.stepEvery = stepEvery;
            this.attackAfter = attackAfter;
            this.smart = smart;
        }

        String nice() { return name().charAt(0) + name().substring(1).toLowerCase(Locale.ROOT); }

        static Level of(BotLevel b) {
            return switch (b) {
                case EASY -> EASY;
                case HARD -> HARD;
                default -> NORMAL;
            };
        }
    }

    private enum Goal { COLLECT, SHOP, COVER_BED, ATTACK, GO_HOME }

    static final String[] NAMES = {"NovaPlays", "PixelPanda", "BlazeRunner", "EchoMC", "RustyBuilds", "TurboTaco", "PebbleKid", "JaxTheGreat",
            "CometCraft", "SproutYT", "BoltBuilder", "MochiCat", "ZappyZed", "FrostByte", "LuckyLlama", "NightOwl_"};
    private static final String[] SKINS = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"};
    private static final Material[] SWORDS = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD, Material.DIAMOND_SWORD};
    private static final double[] SWORD_DAMAGE = {3.5, 4.5, 5.5, 6.5};
    private static final double[] ARMOR = {4, 8, 12};

    final Arena arena;
    final Team team;
    final Level level;
    final String name;
    private final String skinName;
    private final boolean slim;
    private final boolean rusher;
    Zombie body;
    Mannequin skin;
    boolean eliminated;
    /** The last bot that hit this one, and when (for "killed by" messages). */
    Bot lastBotHit;
    long lastBotHitAt;

    // What it "has", like a player's inventory.
    int iron, gold, diamonds, emeralds, blocks;
    private int swordTier, armorTier;

    private Goal goal = Goal.COLLECT;
    private int goalTicks, ticks, lastHit, lastStep, stuck, sideStep;
    private boolean bedCovered;
    private Location lastPos;
    private LivingEntity grudge;
    private int grudgeUntil;
    private boolean holdingBlocks;
    /** Set by staff with /gamemode: creative = can't be hurt and never runs out of blocks, adventure = no building, spectator = sits out. */
    org.bukkit.GameMode mode = org.bukkit.GameMode.SURVIVAL;
    /** Arena ticks left standing still (trolls like Freeze). */
    private int frozen;

    /** How staff commands (/gamemode, /tp, /trolls...) see this bot. */
    final com.jace.worlds.Bots.Bot handle = new com.jace.worlds.Bots.Bot() {
        @Override public String name() { return name; }
        @Override public LivingEntity body() { return alive() ? body : null; }
        @Override public String game() { return "Bedwars"; }
        @Override public org.bukkit.entity.Entity looks() { return skin != null && skin.isValid() ? skin : body; }
        @Override public boolean is(org.bukkit.entity.Entity e) { return e != null && (e.equals(body) || e.equals(skin)); }
        @Override public org.bukkit.GameMode gameMode() { return mode; }
        @Override public boolean gameMode(org.bukkit.GameMode m) { setMode(m); return true; }
        @Override public void teleport(Location to) { if (alive()) { stopMoving(); body.teleport(to); lastPos = to.clone(); } }
        @Override public void push(Vector v) { if (alive()) { stopMoving(); frozen = Math.max(frozen, 4); body.setVelocity(v); } }
        @Override public void freeze(int t) { if (alive()) { stopMoving(); frozen = Math.max(frozen, (t + 4) / 5); } }
    };

    private void stopMoving() {
        walkTo = null;
        if (body != null) body.getPathfinder().stopPathfinding();
    }

    void setMode(org.bukkit.GameMode m) {
        mode = m;
        applyMode();
    }

    private void applyMode() {
        if (body == null) return;
        boolean spec = mode == org.bukkit.GameMode.SPECTATOR;
        body.setInvulnerable(mode == org.bukkit.GameMode.CREATIVE || spec);
        body.setInvisible(spec);
        body.setCollidable(!spec);
        body.setGravity(!spec);
        if (spec) { stopMoving(); body.setVelocity(new Vector()); }
        if (skin != null && skin.isValid()) skin.setInvisible(spec);
        if (spec) body.setCustomNameVisible(false); else body.setCustomNameVisible(true);
        if (skin != null && skin.isValid()) skin.setCustomNameVisible(!spec);
        if (mode == org.bukkit.GameMode.CREATIVE) blocks = Math.max(blocks, 64);
    }

    /** Sitting out (spectator): not a target, doesn't think. */
    boolean sittingOut() {
        return mode == org.bukkit.GameMode.SPECTATOR;
    }

    private boolean builds() {
        return mode != org.bukkit.GameMode.ADVENTURE && mode != org.bukkit.GameMode.SPECTATOR;
    }

    Bot(Arena arena, Team team, Level level, int number, boolean rusher) {
        this.arena = arena;
        this.team = team;
        this.level = level;
        this.name = NAMES[Math.floorMod(arena.botSeed() + number, NAMES.length)];
        ThreadLocalRandom r = ThreadLocalRandom.current();
        this.skinName = SKINS[r.nextInt(SKINS.length)];
        this.slim = r.nextBoolean();
        this.rusher = rusher;
    }

    String display() {
        return "<" + team.mm + ">" + name + "</" + team.mm + "><dark_gray>[bot]</dark_gray>";
    }

    boolean alive() {
        return body != null && body.isValid() && !body.isDead();
    }

    // ---------------------------------------------------------------- spawning

    void spawn(Location at) {
        iron = gold = diamonds = emeralds = blocks = 0;
        swordTier = 0;                      // like players: the sword goes back to wood, armor stays
        goal = Goal.COLLECT;
        goalTicks = 0;
        grudge = null;
        body = at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setCanPickupItems(false);
            z.setSilent(true);
            z.setInvisible(false);   // old/Bedrock clients see this body; new clients see the skin
            z.setRemoveWhenFarAway(false);
            z.setPersistent(false);
            z.getPersistentDataContainer().set(JaceBedwars.get().key(), PersistentDataType.STRING, "bot");
            set(z, Attribute.MOVEMENT_SPEED, level.speed);
            set(z, Attribute.SPAWN_REINFORCEMENTS, 0);
            set(z, Attribute.FOLLOW_RANGE, 64);
            EntityEquipment eq = z.getEquipment();
            eq.clear();
            eq.setItemInMainHandDropChance(0);
        });
        Bukkit.getMobGoals().removeAllGoals(body);   // no zombie brain: ours does everything
        skin = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setProfile(ResolvableProfile.resolvableProfile()
                    .skinPatch(sp -> sp.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skinName))
                            .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC))
                    .build());
            m.setDescription(null);
            m.customName(Msg.parse("<" + team.mm + ">" + name));
            m.setCustomNameVisible(true);
            m.setImmovable(true);
            m.setGravity(false);
            m.setCollidable(false);
            m.setSilent(true);
            m.setPersistent(false);
            m.getPersistentDataContainer().set(JaceBedwars.get().key(), PersistentDataType.STRING, "botskin");
        });
        body.customName(skin.customName());
        body.setCustomNameVisible(true);
        gear();
        com.jace.core.Clients.showBot(JaceBedwars.get(), body, skin);
        lastPos = body.getLocation();
        stuck = 0;
        walkTo = null;
        frozen = 0;
        keepAwake();
        applyMode();
        com.jace.worlds.Bots.add(handle);
    }

    /**
     * Paper stops ticking mobs that are far from every player (entity activation range), which froze bots on big
     * maps. A mob that has a target keeps ticking, so the body "targets" its own skin (it has no brain to act on it).
     */
    private void keepAwake() {
        if (body != null && skin != null && skin.isValid() && body.getTarget() != skin) body.setTarget(skin);
    }

    /** Puts the current sword and armor on the body (stats) and the skin (looks). */
    private void gear() {
        if (body == null) return;
        set(body, Attribute.ATTACK_DAMAGE, SWORD_DAMAGE[swordTier]);
        set(body, Attribute.ARMOR, ARMOR[armorTier]);
        if (skin == null || !skin.isValid()) return;
        EntityEquipment eq = skin.getEquipment();
        eq.setHelmet(armor(Material.LEATHER_HELMET));
        eq.setChestplate(armor(Material.LEATHER_CHESTPLATE));
        eq.setLeggings(armor(switch (armorTier) { case 1 -> Material.CHAINMAIL_LEGGINGS; case 2 -> Material.IRON_LEGGINGS; default -> Material.LEATHER_LEGGINGS; }));
        eq.setBoots(armor(switch (armorTier) { case 1 -> Material.CHAINMAIL_BOOTS; case 2 -> Material.IRON_BOOTS; default -> Material.LEATHER_BOOTS; }));
        hold(holdingBlocks);
    }

    private void hold(boolean wool) {
        holdingBlocks = wool;
        if (skin == null || !skin.isValid()) return;
        skin.getEquipment().setItemInMainHand(wool && blocks > 0 ? new ItemStack(team.wool) : new ItemStack(SWORDS[swordTier]));
        com.jace.core.Clients.copyLooks(skin, body);
    }

    private ItemStack armor(Material m) {
        ItemStack it = Arena.unbreakable(new ItemStack(m));
        it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(team.leather); });
        return it;
    }

    private static void set(LivingEntity e, Attribute a, double v) {
        AttributeInstance i = e.getAttribute(a);
        if (i != null) i.setBaseValue(v);
    }

    void remove() {
        com.jace.worlds.Bots.remove(handle);
        if (body != null) body.remove();
        if (skin != null) skin.remove();
        body = null;
        skin = null;
    }

    /** Every game tick: the skin follows the invisible body. */
    private int viewTicks;

    void sync() {
        if (skin == null || !skin.isValid()) return;
        if (body == null || !body.isValid() || body.isDead()) { skin.remove(); skin = null; return; }
        if (++viewTicks % 10 == 0) com.jace.core.Clients.showBot(JaceBedwars.get(), body, skin);
        walk();
        Location b = body.getLocation(), s = skin.getLocation();
        if (b.distanceSquared(s) > 0.0004 || Math.abs(b.getYaw() - s.getYaw()) > 1 || Math.abs(b.getPitch() - s.getPitch()) > 1) skin.teleport(b);
        skin.setBodyYaw(body.getBodyYaw());
    }

    /** Bridging: where it's stepping to (a block it just put a floor under), moved a little every game tick. */
    private Location walkTo;
    private int walkTicks;

    private void walk() {
        if (walkTo == null || body == null) return;
        Location here = body.getLocation();
        Vector d = new Vector(walkTo.getX() - here.getX(), 0, walkTo.getZ() - here.getZ());
        double len = d.length();
        if (len < 0.06 || ++walkTicks > 30) { walkTo = null; body.setVelocity(new Vector(0, body.getVelocity().getY(), 0)); return; }
        d.multiply(Math.min(len, level.bridgeSpeed) / len);
        body.setVelocity(new Vector(d.getX(), body.getVelocity().getY(), d.getZ()));
    }

    boolean ownSkin(org.bukkit.entity.Entity e) {
        return skin != null && skin.equals(e);
    }

    void hurtAnimation() {
        if (skin != null && skin.isValid()) skin.playHurtAnimation(0);
    }

    private void swing() {
        body.swingMainHand();
        if (skin != null && skin.isValid()) skin.swingMainHand();
    }

    // ---------------------------------------------------------------- the brain (every arena tick = 5 game ticks)

    void tick(int seconds) {
        if (!alive()) return;
        ticks++;
        goalTicks++;
        Location here = body.getLocation();
        if (here.getY() < arena.voidY()) {
            body.setHealth(0);   // fell off: the death event handles respawning
            return;
        }
        if (ticks % 4 == 0) keepAwake();
        if (sittingOut()) return;
        if (frozen > 0) { frozen--; stopMoving(); return; }
        if (mode == org.bukkit.GameMode.CREATIVE && blocks < 32) blocks = 64;
        pickUp(here);

        // 1. Fight: whoever hit us, anyone close, or anyone near our bed.
        LivingEntity enemy = grudge != null && grudge.isValid() && !grudge.isDead() && ticks < grudgeUntil
                && grudge.getWorld().equals(here.getWorld()) && grudge.getLocation().distanceSquared(here) < 20 * 20 ? grudge : null;
        if (enemy == null) enemy = nearestEnemy(here, level.sight);
        if (enemy == null && !rusher) {
            Block bed = arena.bedBlock(team);
            if (bed != null) {
                LivingEntity raider = nearestEnemy(bed.getLocation(), 12);
                if (raider != null) enemy = raider;
            }
        }
        if (enemy != null && (goal != Goal.ATTACK || enemy.getLocation().distanceSquared(here) < 36)) {
            fight(enemy, here);
            return;
        }

        // 2. Work toward the goal; pick a new one now and then.
        if (goalTicks > (goal == Goal.ATTACK ? 4 * 120 : 4 * 40)) newGoal(seconds);   // attackers commit to the run
        switch (goal) {
            case COLLECT -> collect(seconds, here);
            case SHOP -> shop(seconds, here);
            case COVER_BED -> coverBed(seconds, here);
            case ATTACK -> attack(seconds, here);
            case GO_HOME -> {
                Location home = arena.spawnOf(team);
                if (home == null || home.distanceSquared(here) < 16) newGoal(seconds);
                else if (stuck > 40 && blocks <= 0) { goal = Goal.ATTACK; goalTicks = 0; stuck = 0; }   // cut off: go fight instead
                else if (stuck > 80) unstick(home);
                else go(home);
            }
        }
    }

    private void newGoal(int seconds) {
        goalTicks = 0;
        hold(false);
        if (wantsToBuy() != null) { goal = Goal.SHOP; return; }
        Block bed = arena.bedBlock(team);
        boolean careful = !rusher || ThreadLocalRandom.current().nextDouble() < level.smart * 0.5;
        if (!bedCovered && bed != null && blocks >= 12 && careful) { goal = Goal.COVER_BED; return; }
        // Rushers go as soon as they have enough blocks to bridge over; the others wait for a sword too.
        boolean geared = swordTier >= Math.min(1, level.gearBeforeRush) && armorTier >= Math.max(0, level.gearBeforeRush - 1);
        if (!geared && seconds > level.attackAfter * 4) geared = true;   // never wait forever
        boolean ready = (rusher ? blocks >= blockGoal() : blocks >= Math.min(blockGoal(), 16 + seconds / 10) && (swordTier >= 1 || seconds > level.attackAfter * 3)) && geared;
        if (ready && seconds >= (rusher ? level.attackAfter : level.attackAfter * 3)) { goal = Goal.ATTACK; return; }
        goal = Goal.COLLECT;
    }

    // ---------------------------------------------------------------- goals

    /** Stands on the team generator to collect iron and gold, then goes shopping. */
    private void collect(int seconds, Location here) {
        Location gen = arena.genOf(team);
        if (gen == null) { newGoal(seconds); return; }
        if (gen.distanceSquared(here) > 2.2) {
            if (!go(gen) || stuck > 40) unstick(gen);
            return;
        }
        body.getPathfinder().stopPathfinding();
        if (ticks % 8 == 0) body.lookAt(gen.clone().add(ThreadLocalRandom.current().nextDouble(-4, 4), 1.5, ThreadLocalRandom.current().nextDouble(-4, 4)));
        if (wantsToBuy() != null && iron + gold * 3 >= 12) { goal = Goal.SHOP; goalTicks = 0; }
        else if (goalTicks > (rusher ? 4 * 5 : 4 * 25)) newGoal(seconds);
    }

    private void shop(int seconds, Location here) {
        Location shop = arena.shopNear(team);
        String want = wantsToBuy();
        if (want == null) { newGoal(seconds); return; }
        if (shop == null) {   // a map without an Item Shop: buy anyway, so the bot doesn't stand around
            if (ticks % 3 == 0) buy(want);
            if (wantsToBuy() == null) newGoal(seconds);
            return;
        }
        // Stand in front of the shopkeeper (not on it); if the way is blocked for a while, buy from a little further.
        if (shop.distanceSquared(here) > (stuck > 10 ? 6 * 6 : 3.2 * 3.2)) {
            Location home = arena.spawnOf(team);
            Location front = home == null || home.toVector().subtract(shop.toVector()).setY(0).lengthSquared() < 0.01 ? shop
                    : shop.clone().add(home.toVector().subtract(shop.toVector()).setY(0).normalize().multiply(1.5));
            if ((!go(front) && blocks <= 0) || stuck > 40) unstick(front);
            return;
        }
        body.getPathfinder().stopPathfinding();
        body.lookAt(shop.clone().add(0, 1.6, 0));
        if (ticks % 3 != 0) return;   // takes a moment, like clicking through the shop
        buy(want);
        if (wantsToBuy() == null) newGoal(seconds);
    }

    /** Blocks it wants before rushing: enough to bridge most of the way to the nearest enemy bed. */
    private int blockGoal() {
        Location home = arena.spawnOf(team);
        Team t = home == null ? null : arena.closestEnemyBed(team, home);
        Block bed = t == null ? null : arena.bedBlock(t);
        if (bed == null) return 16;
        double d = Math.sqrt(Math.pow(bed.getX() - home.getX(), 2) + Math.pow(bed.getZ() - home.getZ(), 2));
        return (int) Math.max(16, Math.min(80, d * 0.75));
    }

    /** What it would buy now, or null if nothing (or it can't pay). */
    private String wantsToBuy() {
        if (blocks < 16 && iron >= 4) return "wool";
        if (rusher && blocks < blockGoal() && iron >= 4 && (swordTier >= 1 || iron >= 14)) return "wool";
        if (swordTier < 1 && iron >= 10) return "stone";
        if (armorTier < 1 && level.gearBeforeRush >= 2 && iron >= 24) return "chain";
        if (armorTier < 1 && iron >= 24 && ThreadLocalRandom.current().nextDouble() < 0.5 + level.smart / 2) return "chain";
        if (swordTier < 2 && gold >= 7) return "iron";
        if (armorTier < 2 && gold >= 12) return "ironarmor";
        if (swordTier < 3 && emeralds >= 4) return "diamond";
        if (blocks < 40 && iron >= 4 && iron > 20) return "wool";
        return null;
    }

    private void buy(String what) {
        switch (what) {
            case "wool" -> { iron -= 4; blocks += 16; }
            case "stone" -> { iron -= 10; swordTier = 1; }
            case "chain" -> { iron -= 24; armorTier = 1; }
            case "iron" -> { gold -= 7; swordTier = 2; }
            case "ironarmor" -> { gold -= 12; armorTier = 2; }
            case "diamond" -> { emeralds -= 4; swordTier = 3; }
            default -> { }
        }
        swing();
        gear();
    }

    /** Covers its own bed in wool, like players do. */
    private void coverBed(int seconds, Location here) {
        Block bed = arena.bedBlock(team);
        if (bed == null || blocks <= 0 || !builds()) { bedCovered = bed == null || bedCovered; newGoal(seconds); return; }
        List<Block> spots = coverSpots(bed);
        Block next = null;
        for (Block b : spots) if (b.isEmpty() && !arena.protectedSpot(b.getLocation())) { next = b; break; }
        if (next == null) { bedCovered = true; newGoal(seconds); return; }
        Location stand = bed.getLocation().add(0.5, 0, 0.5);
        if (stand.distanceSquared(here) > 3.5 * 3.5) { go(stand); return; }
        body.getPathfinder().stopPathfinding();
        if (ticks - lastStep < level.stepEvery) return;
        lastStep = ticks;
        if (next.getBoundingBox().overlaps(body.getBoundingBox())) return;   // don't build inside itself
        hold(true);
        body.lookAt(next.getLocation().add(0.5, 0.5, 0.5));
        swing();
        arena.botPlace(next, team);
        blocks--;
    }

    /** Blocks around and on top of both halves of a bed. */
    private static List<Block> coverSpots(Block bed) {
        List<Block> halves = new ArrayList<>(List.of(bed));
        Block other = Setup.otherHalf(bed);
        if (other != null) halves.add(other);
        List<Block> out = new ArrayList<>();
        for (Block h : halves) out.add(h.getRelative(BlockFace.UP));
        for (Block h : halves) {
            for (BlockFace f : new BlockFace[] {BlockFace.NORTH, BlockFace.EAST, BlockFace.SOUTH, BlockFace.WEST}) {
                Block n = h.getRelative(f);
                if (halves.stream().noneMatch(x -> x.equals(n)) && !out.contains(n)) out.add(n);
            }
        }
        return out;
    }

    /** Bridges to the closest enemy bed, digs through its cover and breaks it; then hunts whoever is left. */
    private void attack(int seconds, Location here) {
        Team target = arena.closestEnemyBed(team, here);
        if (target == null) {
            LivingEntity anyone = nearestEnemy(here, 500);
            if (anyone != null) go(anyone.getLocation()); else newGoal(seconds);
            return;
        }
        Block bed = arena.bedBlock(target);
        if (bed == null) return;
        Location bl = bed.getLocation().add(0.5, 0, 0.5);
        if (bl.distanceSquared(here) <= 3 * 3 && builds()) {
            body.getPathfinder().stopPathfinding();
            body.lookAt(bl);
            if (ticks - lastHit < level.hitEvery) return;
            lastHit = ticks;
            hold(false);
            swing();
            // Dig through the blocks on top first (players have to as well).
            for (Block b : coverSpots(bed)) {
                if (b.getRelative(BlockFace.DOWN).getBlockData() instanceof org.bukkit.block.data.type.Bed && arena.placedByPlayer(b)) {
                    arena.unplaced(b);
                    b.getWorld().playSound(b.getLocation(), org.bukkit.Sound.BLOCK_WOOL_BREAK, 1f, 1f);
                    Arena.setRecorded(b, Material.AIR, true);
                    return;
                }
            }
            arena.botBreakBed(this, target);
            goal = Goal.GO_HOME;
            goalTicks = 0;
            return;
        }
        if (blocks <= 0 && !go(bl)) { goal = Goal.GO_HOME; goalTicks = 0; }
        else if (blocks > 0) go(bl);
    }

    private void fight(LivingEntity enemy, Location here) {
        hold(false);
        double d = enemy.getLocation().distance(here);
        if (d <= 2.9) {
            body.getPathfinder().stopPathfinding();
            body.lookAt(enemy);
            if (ticks - lastHit >= level.hitEvery) {
                lastHit = ticks;
                swing();
                body.attack(enemy);
            } else if (ThreadLocalRandom.current().nextInt(3) == 0) {
                // Strafe a little, like a player.
                Vector side = enemy.getLocation().toVector().subtract(here.toVector()).setY(0).normalize().crossProduct(new Vector(0, 1, 0)).multiply(0.18);
                if (ThreadLocalRandom.current().nextBoolean()) side.multiply(-1);
                if (!here.clone().add(side.clone().multiply(4)).subtract(0, 1, 0).getBlock().isEmpty() && body.isOnGround()) body.setVelocity(side);
            }
            return;
        }
        go(enemy.getLocation());
    }

    /** Picks up iron, gold, diamonds and emeralds lying close by. */
    private void pickUp(Location here) {
        for (Item it : here.getWorld().getNearbyEntitiesByType(Item.class, here, 1.6)) {
            ItemStack s = it.getItemStack();
            int n = s.getAmount();
            switch (s.getType()) {
                case IRON_INGOT -> iron += n;
                case GOLD_INGOT -> gold += n;
                case DIAMOND -> diamonds += n;
                case EMERALD -> emeralds += n;
                default -> { continue; }
            }
            if (arena.isGenDrop(it)) {
                Location gen = arena.genOf(team);
                if (gen != null && gen.distanceSquared(it.getLocation()) < 2.5 * 2.5) arena.shareGen(team, s.getType(), n, null, this, gen);
            }
            it.remove();
        }
    }

    /** The nearest enemy player or bot within range (same height-ish). */
    private LivingEntity nearestEnemy(Location here, double range) {
        LivingEntity best = null;
        double bestD = range * range;
        for (LivingEntity e : arena.enemiesOf(team)) {
            if (!e.getWorld().equals(here.getWorld())) continue;
            if (Math.abs(e.getLocation().getY() - here.getY()) > 8 && range < 100) continue;
            double d = e.getLocation().distanceSquared(here);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }

    // ---------------------------------------------------------------- moving

    /** Walks there if there's a path, otherwise bridges toward it. Returns false if it can't get closer. */
    private boolean go(Location to) {
        Location here = body.getLocation();
        Pathfinder pf = body.getPathfinder();
        if (here.distanceSquared(lastPos) < 0.04 && walkTo == null) stuck++; else stuck = 0;
        lastPos = here;
        if (walkTo != null) return true;   // still stepping onto the last bridge block
        if (ticks % 2 == 0 && stuck < 6) {
            Pathfinder.PathResult r = pf.findPath(to);
            if (r != null && r.canReachFinalPoint() && r.getFinalPoint() != null && r.getFinalPoint().distanceSquared(to) < 4) {
                hold(false);
                pf.moveTo(r, 1.0);
                return true;
            }
        }
        if (pf.hasPath() && stuck < 6) return true;
        if (blocks <= 0 || !builds()) return false;
        bridge(to);
        return true;
    }

    /**
     * Can't get somewhere at home (a generator or shop behind a wall, a gap with no blocks): it finds its way there,
     * like a player would by going round. Only near its own base, so it never skips a fight or a bridge.
     */
    private void unstick(Location target) {
        Location home = arena.spawnOf(team);
        if (home == null || target == null || !target.getWorld().equals(home.getWorld()) || target.distanceSquared(home) > 40 * 40) return;
        Location to = arena.safe(target.clone());
        if (to == null) return;
        body.getPathfinder().stopPathfinding();
        walkTo = null;
        body.teleport(to);
        stuck = 0;
        lastPos = to;
    }

    /**
     * Bridging, one block at a time: put a floor block in front, then step onto it (moved by hand each game tick, so
     * it never walks off the edge). Goes down a step at a time to lower targets and pillars up to higher ones.
     */
    private void bridge(Location to) {
        Location here = body.getLocation();
        Block feet = here.getBlock();
        if (feet.getRelative(0, -1, 0).isEmpty() && !body.isOnGround()) return;   // falling or mid-jump
        if (ticks - lastStep < level.stepEvery) return;
        lastStep = ticks;
        hold(true);
        body.getPathfinder().stopPathfinding();

        double dx = to.getX() - here.getX(), dz = to.getZ() - here.getZ(), dy = to.getY() - here.getY();
        // Wanting to go up a lot (a tower or a high island): pillar up.
        if (dy > 1.5 && feet.getRelative(0, 2, 0).isPassable() && body.isOnGround()) {
            body.setVelocity(new Vector(0, 0.42, 0));
            Bukkit.getScheduler().runTaskLater(JaceBedwars.get(), () -> {
                if (alive() && feet.isEmpty() && blocks > 0) { arena.botPlace(feet, team); blocks--; }
            }, 6L);
            return;
        }
        if (dx * dx + dz * dz < 0.5) return;   // right above or below it
        int sx = 0, sz = 0;
        boolean alongX = Math.abs(dx) >= Math.abs(dz);
        if (stuck >= 6) { alongX = !alongX; sideStep++; stuck = 0; }   // blocked: try the other way for a bit
        if (sideStep > 0) { alongX = !alongX; sideStep = (sideStep + 1) % 4; }
        if (alongX) sx = dx > 0 ? 1 : -1; else sz = dz > 0 ? 1 : -1;

        boolean down = dy < -1.5 && Math.sqrt(dx * dx + dz * dz) < Math.abs(dy) * 3 + 6;   // close to a lower target: go down a step
        Block next = feet.getRelative(sx, down ? -1 : 0, sz);
        Block head = next.getRelative(0, 1, 0);
        // Something in the way: break it if a player placed it, otherwise climb.
        for (Block b : down ? List.of(head.getRelative(0, 1, 0), head, next) : List.of(head, next)) {
            if (!b.isPassable()) {
                if (arena.placedByPlayer(b) && builds()) {
                    swing();
                    arena.unplaced(b);
                    Arena.setRecorded(b, Material.AIR, true);
                    return;
                }
                if (b == next && head.isPassable() && next.getRelative(0, 2, 0).isPassable() && !down) {
                    body.setVelocity(new Vector(sx * 0.2, 0.42, sz * 0.2));   // hop up one block
                    return;
                }
                if (!down) return;   // a wall it can't break: the sideways step above tries another way
            }
        }
        Block floor = next.getRelative(0, -1, 0);
        if (floor.isPassable()) {
            if (floor.getType().isAir() || floor.isReplaceable()) {
                if (arena.protectedSpot(floor.getLocation())) { stuck = 6; return; }
                swing();
                arena.botPlace(floor, team);
                blocks--;
            } else {
                return;
            }
        }
        body.lookAt(next.getLocation().add(0.5, 0, 0.5));
        walkTo = next.getLocation().add(0.5, 0, 0.5);
        walkTicks = 0;
    }

    /** Hit by someone: fight back right away. */
    void hurtBy(LivingEntity attacker) {
        grudge = attacker;
        grudgeUntil = ticks + 4 * 8;
        lastHit = ticks - level.hitEvery + 1;
    }

    /** Teammates' generator share (see Arena.shareGen). */
    void give(Material m, int n) {
        switch (m) {
            case IRON_INGOT -> iron += n;
            case GOLD_INGOT -> gold += n;
            case DIAMOND -> diamonds += n;
            case EMERALD -> emeralds += n;
            default -> { }
        }
    }

    /** What a player gets for killing this bot (like taking someone's resources). */
    List<ItemStack> loot() {
        List<ItemStack> out = new ArrayList<>();
        if (iron > 0) out.add(new ItemStack(Material.IRON_INGOT, Math.min(64, iron)));
        if (gold > 0) out.add(new ItemStack(Material.GOLD_INGOT, Math.min(64, gold)));
        if (diamonds > 0) out.add(new ItemStack(Material.DIAMOND, diamonds));
        if (emeralds > 0) out.add(new ItemStack(Material.EMERALD, emeralds));
        return out;
    }

    String debug() {
        Location l = body == null ? null : body.getLocation();
        return name + " " + team.key() + (rusher ? " rusher" : " defender") + " goal=" + goal + " iron=" + iron + " gold=" + gold + " blocks=" + blocks
                + " sword=" + swordTier + " armor=" + armorTier + " covered=" + bedCovered + " stuck=" + stuck + " level=" + level
                + (l == null ? " dead" : String.format(java.util.Locale.ROOT, " at %.0f,%.0f,%.0f", l.getX(), l.getY(), l.getZ()));
    }

    void hurtBy(Player p) {
        hurtBy((LivingEntity) p);
    }
}
