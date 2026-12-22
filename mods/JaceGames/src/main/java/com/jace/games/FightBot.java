package com.jace.games;

import com.destroystokyo.paper.entity.Pathfinder;
import com.jace.core.Msg;
import com.jace.worlds.BotLevel;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Zombie;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;
import org.bukkit.util.Vector;

/**
 * A bot for fighting games: looks like a player (mannequin with a skin) with an invisible zombie underneath that
 * walks. It fights the nearest enemy, or heads for the round's goal (like the hill in King of the Hill).
 */
public final class FightBot {
    static final String[] NAMES = {"NovaPlays", "PixelPanda", "BlazeRunner", "EchoMC", "RustyBuilds", "TurboTaco", "PebbleKid", "JaxTheGreat",
            "CometCraft", "SproutYT", "BoltBuilder", "MochiCat", "ZappyZed", "FrostByte", "LuckyLlama", "NightOwl_"};
    private static final String[] SKINS = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"};

    public final Round round;
    /** Stays the same when the bot respawns (the body's id changes). */
    public final UUID id = UUID.randomUUID();
    /** Block the bot builds bridges with over gaps (null = it doesn't build). */
    public Material bridgeBlock;
    /** Anything a game wants to remember about this bot. */
    public Object memory;
    public final int team;
    public final BotLevel level;
    public final String name;
    private final String skinName;
    private final boolean slim;
    public Zombie body;
    public Mannequin skin;
    public boolean out;
    public int score;
    public int ticks;
    private int lastHit, stuck, lastHurt, noPath, lastBuild;
    public String doing = "-";
    private Location lastPos;
    private LivingEntity grudge;
    private int grudgeUntil;
    /** Set by staff with /gamemode: creative = can't be hurt, adventure = no building, spectator = sits out. */
    public org.bukkit.GameMode mode = org.bukkit.GameMode.SURVIVAL;
    /** Bot ticks (5 game ticks) left standing still (trolls like Freeze). */
    private int frozen;

    /** How staff commands (/gamemode, /tp, /trolls...) see this bot. */
    public final com.jace.worlds.Bots.Bot handle = new com.jace.worlds.Bots.Bot() {
        @Override public String name() { return name; }
        @Override public LivingEntity body() { return alive() ? body : null; }
        @Override public String game() { return round.game.name(); }
        @Override public org.bukkit.entity.Entity looks() { return skin != null && skin.isValid() ? skin : body; }
        @Override public boolean is(org.bukkit.entity.Entity e) { return e != null && owns(e.getUniqueId()); }
        @Override public org.bukkit.GameMode gameMode() { return mode; }
        @Override public boolean gameMode(org.bukkit.GameMode m) { mode = m; applyMode(); return true; }
        @Override public void teleport(Location to) { if (alive()) { stop(); body.teleport(to); lastPos = to.clone(); } }
        @Override public void push(Vector v) { if (alive()) { stop(); frozen = Math.max(frozen, 4); body.setVelocity(v); } }
        @Override public void freeze(int t) { if (alive()) { stop(); frozen = Math.max(frozen, (t + 4) / 5); } }
    };

    private void applyMode() {
        if (body == null) return;
        boolean spec = mode == org.bukkit.GameMode.SPECTATOR;
        body.setInvulnerable(mode == org.bukkit.GameMode.CREATIVE || spec);
        body.setInvisible(spec);
        body.setCollidable(!spec);
        body.setGravity(!spec);
        body.setCustomNameVisible(!spec);
        if (spec) { stop(); body.setVelocity(new Vector()); }
        if (skin != null && skin.isValid()) { skin.setInvisible(spec); skin.setCustomNameVisible(!spec); }
    }

    /** Sitting out (spectator): not a target, doesn't think. */
    public boolean sittingOut() { return mode == org.bukkit.GameMode.SPECTATOR; }

    FightBot(Round round, int team, BotLevel level, int number) {
        this.round = round;
        this.team = team;
        this.level = level;
        this.name = NAMES[Math.floorMod(round.world.getName().hashCode() + number, NAMES.length)];
        ThreadLocalRandom r = ThreadLocalRandom.current();
        this.skinName = SKINS[r.nextInt(SKINS.length)];
        this.slim = r.nextBoolean();
    }

    public String display() {
        String c = team >= 0 ? TeamColor.of(team).mm : "white";
        return "<" + c + ">" + name + "</" + c + "><dark_gray>[bot]</dark_gray>";
    }

    public boolean alive() {
        return body != null && body.isValid() && !body.isDead();
    }

    /** True if this id is the bot's body or skin. */
    public boolean owns(UUID id) {
        return (body != null && body.getUniqueId().equals(id)) || (skin != null && skin.getUniqueId().equals(id));
    }

    /** 0 = easy, 1 = normal, 2 = hard. */
    public int skill() { return switch (level) { case EASY -> 0; case HARD -> 2; default -> 1; }; }

    private double speed() { return switch (level) { case EASY -> 0.22; case HARD -> 0.30; default -> 0.26; }; }
    private int hitEvery() { return switch (level) { case EASY -> 5; case HARD -> 3; default -> 4; }; }
    private double damage() { return switch (level) { case EASY -> 3; case HARD -> 6; default -> 4.5; }; }
    private int sight() { return switch (level) { case EASY -> 10; case HARD -> 24; default -> 16; }; }

    public void spawn(Location at) {
        if (at == null) return;
        remove();
        body = at.getWorld().spawn(at, Zombie.class, z -> {
            z.setAdult();
            z.setShouldBurnInDay(false);
            z.setCanPickupItems(false);
            z.setSilent(true);
            z.setInvisible(false);   // old/Bedrock clients see this body; new clients see the skin
            z.setRemoveWhenFarAway(false);
            z.setPersistent(false);
            z.getPersistentDataContainer().set(round.plugin.key(), PersistentDataType.STRING, "bot");
            set(z, Attribute.MOVEMENT_SPEED, speed());
            set(z, Attribute.ATTACK_DAMAGE, damage());
            set(z, Attribute.SPAWN_REINFORCEMENTS, 0);
            set(z, Attribute.FOLLOW_RANGE, 64);
            set(z, Attribute.ARMOR, level == BotLevel.HARD ? 8 : 4);
            z.getEquipment().clear();
        });
        Bukkit.getMobGoals().removeAllGoals(body);
        skin = at.getWorld().spawn(at, Mannequin.class, m -> {
            m.setProfile(ResolvableProfile.resolvableProfile()
                    .skinPatch(sp -> sp.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skinName))
                            .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC))
                    .build());
            m.setDescription(null);
            m.customName(Msg.parse(team >= 0 ? "<" + TeamColor.of(team).mm + ">" + name : "<white>" + name));
            m.setCustomNameVisible(true);
            m.setImmovable(true);
            m.setGravity(false);
            m.setCollidable(false);
            m.setSilent(true);
            m.setPersistent(false);
            m.getPersistentDataContainer().set(round.plugin.key(), PersistentDataType.STRING, "botskin");
            EntityEquipment eq = m.getEquipment();
            Material weapon = round.game.botWeapon();
            if (weapon != null && weapon != Material.AIR) eq.setItemInMainHand(new ItemStack(weapon));
            if (team >= 0) {
                eq.setChestplate(leather(Material.LEATHER_CHESTPLATE));
                eq.setBoots(leather(Material.LEATHER_BOOTS));
            }
        });
        body.customName(skin.customName());
        body.setCustomNameVisible(true);
        com.jace.core.Clients.copyLooks(skin, body);
        com.jace.core.Clients.showBot(round.plugin, body, skin);
        lastPos = body.getLocation();
        grudge = null;
        frozen = 0;
        applyMode();
        com.jace.worlds.Bots.add(handle);
    }

    private ItemStack leather(Material m) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(TeamColor.of(team).leather); });
        return it;
    }

    private static void set(LivingEntity e, Attribute a, double v) {
        AttributeInstance i = e.getAttribute(a);
        if (i != null) i.setBaseValue(v);
    }

    public void remove() {
        com.jace.worlds.Bots.remove(handle);
        if (body != null) body.remove();
        if (skin != null) skin.remove();
        body = null;
        skin = null;
    }

    /** Every game tick: the skin follows the body. */
    private int viewTicks;

    public void sync() {
        if (skin == null || !skin.isValid()) return;
        if (!alive()) { skin.remove(); skin = null; return; }
        if (++viewTicks % 10 == 0) com.jace.core.Clients.showBot(round.plugin, body, skin);
        Location b = body.getLocation(), s = skin.getLocation();
        if (b.distanceSquared(s) > 0.0004 || Math.abs(b.getYaw() - s.getYaw()) > 1 || Math.abs(b.getPitch() - s.getPitch()) > 1) skin.teleport(b);
        skin.setBodyYaw(body.getBodyYaw());
    }

    public String debug() {
        Pathfinder pf = body == null ? null : body.getPathfinder();
        return doing + " path=" + (pf != null && pf.hasPath()) + " stuck=" + stuck + " noPath=" + noPath;
    }

    public void hurtAnimation() {
        if (skin != null && skin.isValid()) skin.playHurtAnimation(0);
    }

    public void hurtBy(LivingEntity attacker) {
        grudge = attacker;
        grudgeUntil = ticks + 32;
        lastHurt = ticks;
        lastHit = ticks - hitEvery() + 1;
    }

    /** Every 5 game ticks. */
    void tick() {
        if (out || !alive()) return;
        ticks++;
        Location here = body.getLocation();
        if (here.getY() < round.voidY()) { body.setHealth(0); return; }
        if (sittingOut()) return;
        if (frozen > 0) { frozen--; stop(); return; }
        // Heal slowly like a player does when not hit for a while.
        if (ticks - lastHurt > 16 && ticks % 4 == 0) {
            double max = body.getAttribute(Attribute.MAX_HEALTH) == null ? 20 : body.getAttribute(Attribute.MAX_HEALTH).getValue();
            if (body.getHealth() < max) body.setHealth(Math.min(max, body.getHealth() + 1));
        }
        if (round.botThink(this)) return;   // games with their own bot brains (Spleef, Paintball...)
        LivingEntity enemy = grudge != null && grudge.isValid() && !grudge.isDead() && ticks < grudgeUntil
                && grudge.getWorld().equals(here.getWorld()) && grudge.getLocation().distanceSquared(here) < 20 * 20 ? grudge : null;
        if (enemy == null) enemy = nearest(here, sight());
        Location goal = round.botGoal(this);
        if (enemy != null && (goal == null || enemy.getLocation().distanceSquared(here) < 12 * 12)) {
            doing = "fight " + enemy.getName().replace("§", "");
            fight(enemy, here);
            return;
        }
        if (goal != null) {
            doing = "goal";
            if (goal.distanceSquared(here) > 2.5) go(goal);
            else body.getPathfinder().stopPathfinding();
            return;
        }
        doing = "hunt";
        LivingEntity anyone = nearest(here, 300);
        if (anyone != null) go(anyone.getLocation());
    }

    private void fight(LivingEntity enemy, Location here) {
        double d = enemy.getLocation().distance(here);
        if (d <= 2.9) {
            body.getPathfinder().stopPathfinding();
            body.lookAt(enemy);
            if (ticks - lastHit >= hitEvery()) {
                lastHit = ticks;
                body.swingMainHand();
                if (skin != null) skin.swingMainHand();
                body.attack(enemy);
            } else if (ThreadLocalRandom.current().nextInt(3) == 0 && body.isOnGround()) {
                Vector side = enemy.getLocation().toVector().subtract(here.toVector()).setY(0);
                if (side.lengthSquared() > 0.01) {
                    side = side.normalize().crossProduct(new Vector(0, 1, 0)).multiply(ThreadLocalRandom.current().nextBoolean() ? 0.18 : -0.18);
                    if (!here.clone().add(side.clone().multiply(4)).subtract(0, 1, 0).getBlock().isEmpty()) body.setVelocity(side);
                }
            }
            return;
        }
        go(enemy.getLocation());
    }

    /** Walks toward a spot (pathfinding, then straight at it; builds a bridge over gaps if it has blocks). */
    public void go(Location to) {
        Location here = body.getLocation();
        if (bridgeBlock != null && mode != org.bukkit.GameMode.ADVENTURE && bridge(here, to)) return;
        if (here.distanceSquared(lastPos) < 0.04) stuck++; else stuck = 0;
        lastPos = here;
        Pathfinder pf = body.getPathfinder();
        if (ticks % 2 == 0 || !pf.hasPath()) {
            Pathfinder.PathResult r = pf.findPath(to);
            if (r != null) { pf.moveTo(r, 1.0); noPath = 0; } else noPath++;
        }
        if ((stuck > 8 || noPath > 4) && body.isOnGround()) {
            // No path or not moving: walk straight at it (hopping up steps).
            Vector dir = to.toVector().subtract(here.toVector()).setY(0);
            if (dir.lengthSquared() > 0.01) {
                Vector v = dir.normalize();
                Location ahead = here.clone().add(v.clone().multiply(0.8));
                boolean step = !ahead.getBlock().isPassable();
                boolean wall = !ahead.clone().add(0, 1, 0).getBlock().isPassable() || (step && !ahead.clone().add(0, 2, 0).getBlock().isPassable());
                if (wall) v = v.crossProduct(new Vector(0, 1, 0)).multiply(stuck % 16 < 8 ? 1 : -1);   // slide along it
                body.setVelocity(v.multiply(0.3).setY(step && !wall ? 0.42 : 0));
            }
            noPath = 0;
        }
    }

    /** Over a gap toward the target: put a block ahead under its feet and step onto it. True if it's bridging. */
    private boolean bridge(Location here, Location to) {
        if (!body.isOnGround() || to.getWorld() != here.getWorld()) return false;
        Vector dir = to.toVector().subtract(here.toVector()).setY(0);
        if (dir.lengthSquared() < 4) return false;
        dir.normalize();
        org.bukkit.block.Block below = here.clone().add(dir.clone().multiply(0.9)).add(0, -0.5, 0).getBlock();
        if (!below.isEmpty() && !below.isLiquid()) return false;
        org.bukkit.block.Block under = here.clone().add(0, -0.5, 0).getBlock();
        if (under.isEmpty()) return false;   // not standing on anything solid
        if (ticks - lastBuild < (skill() == 2 ? 1 : skill() == 1 ? 2 : 3)) { body.getPathfinder().stopPathfinding(); return true; }
        if (!round.botMayPlace(this, below)) return false;
        lastBuild = ticks;
        org.bukkit.block.data.BlockData was = below.getBlockData();
        below.setType(bridgeBlock, false);
        com.jace.worlds.Replays.changed(below, was);
        round.markPlaced(below);
        below.getWorld().playSound(below.getLocation(), below.getBlockData().getSoundGroup().getPlaceSound(), 0.8f, 1f);
        body.lookAt(below.getLocation().add(0.5, 0.5, 0.5));
        body.swingMainHand();
        if (skin != null) skin.swingMainHand();
        body.getPathfinder().stopPathfinding();
        body.setVelocity(dir.multiply(0.2));
        return true;
    }

    /** Throws a projectile at a target, aiming ahead of where it's going; worse aim on easier bots. */
    public void throwAt(LivingEntity target, Class<? extends org.bukkit.entity.Projectile> kind, double speed) {
        Location eye = body.getEyeLocation();
        Location aim = target.getLocation().add(0, target.getHeight() * 0.6, 0);
        double flight = eye.distance(aim) / (speed * 20);   // seconds in the air
        aim.add(target.getVelocity().clone().multiply(flight * 20 * (skill() == 0 ? 0.3 : 0.8)));
        Vector v = aim.toVector().subtract(eye.toVector());
        v.setY(v.getY() + eye.distance(aim) * 0.035);   // a little arc
        double err = skill() == 2 ? 0.025 : skill() == 1 ? 0.06 : 0.11;
        ThreadLocalRandom r = ThreadLocalRandom.current();
        v = v.normalize().add(new Vector(r.nextGaussian() * err, r.nextGaussian() * err, r.nextGaussian() * err)).normalize().multiply(speed);
        body.lookAt(aim);
        body.swingMainHand();
        if (skin != null) skin.swingMainHand();
        body.launchProjectile(kind, v);
    }

    /** Stops walking. */
    public void stop() {
        if (body != null) body.getPathfinder().stopPathfinding();
    }

    /** The nearest enemy within range (players and other bots), or null. */
    public LivingEntity nearestEnemy(double range) {
        return alive() ? nearest(body.getLocation(), range) : null;
    }

    private LivingEntity nearest(Location here, double range) {
        LivingEntity best = null;
        double bestD = range * range;
        for (LivingEntity e : round.enemiesOf(team, body)) {
            if (!e.getWorld().equals(here.getWorld())) continue;
            double d = e.getLocation().distanceSquared(here);
            if (d < bestD) { bestD = d; best = e; }
        }
        return best;
    }
}
