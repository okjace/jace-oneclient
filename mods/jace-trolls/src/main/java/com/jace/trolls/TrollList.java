package com.jace.trolls;

import com.jace.core.Msg;
import com.jace.trolls.JaceTrolls.Kind;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.WeatherType;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Chicken;
import org.bukkit.entity.Creeper;
import org.bukkit.entity.Entity;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Pig;
import org.bukkit.entity.Player;
import org.bukkit.entity.Silverfish;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.ThreadLocalRandom;

import static com.jace.trolls.JaceTrolls.attr;
import static com.jace.trolls.JaceTrolls.behind;
import static com.jace.trolls.JaceTrolls.effect;
import static com.jace.trolls.JaceTrolls.particle;
import static com.jace.trolls.JaceTrolls.sound;
import static com.jace.trolls.JaceTrolls.title;

/** All the trolls. Each one ends by itself; /trolls stop ends them early. */
final class TrollList {
    private TrollList() {}

    /** Can't walk or jump for a while. Speed and jump go to 0 instead of snapping them back on every step. */
    static void freeze(JaceTrolls.Active a, Player p, long ticks) {
        a.flag("freeze", ticks);
        a.anchor = p.getLocation();
        attr(a, p, Attribute.MOVEMENT_SPEED, 0, ticks);
        attr(a, p, Attribute.JUMP_STRENGTH, 0, ticks);
    }

    static void addAll(JaceTrolls t) {
        ThreadLocalRandom r = ThreadLocalRandom.current();

        // ------------------------------------------------------------ movement
        t.add("launch", "Launch", Kind.MOVE, Material.FIREWORK_ROCKET, "Shoots them high into the air (no fall damage)", (a, p) -> {
            t.safeFall(p, 200);
            p.setVelocity(new Vector(0, 3.2, 0));
            sound(p, Sound.ENTITY_FIREWORK_ROCKET_LAUNCH, 0.8f);
        });
        t.add("spin", "Spin", Kind.MOVE, Material.COMPASS, "Spins them around for 5 seconds", (a, p) ->
                // Every 2 ticks, not every tick: each turn makes their game answer with a packet.
                a.repeat(2, 50, n -> { Location l = p.getLocation(); l.setYaw(l.getYaw() + 50); p.setRotation(l.getYaw(), l.getPitch()); }));
        t.add("freeze", "Freeze", Kind.MOVE, Material.ICE, "They can't move for 10 seconds", (a, p) -> {
            freeze(a, p, 200);
            p.sendActionBar(Msg.parse("<aqua>You're frozen solid!"));
            particle(p, Particle.SNOWFLAKE, 40);
        });
        t.add("slippery", "Slippery", Kind.MOVE, Material.BLUE_ICE, "Little random shoves for 10 seconds", (a, p) ->
                a.repeat(10, 20, n -> p.setVelocity(p.getVelocity().add(new Vector(r.nextDouble(-0.6, 0.6), 0.1, r.nextDouble(-0.6, 0.6))))));
        t.add("drunk", "Drunk", Kind.MOVE, Material.HONEY_BOTTLE, "Wobbly screen and wobbly walking for 15 seconds", (a, p) -> {
            effect(p, PotionEffectType.NAUSEA, 15, 1);
            effect(p, PotionEffectType.SLOWNESS, 15, 0);
            a.repeat(15, 20, n -> p.setVelocity(p.getVelocity().add(new Vector(r.nextDouble(-0.4, 0.4), 0, r.nextDouble(-0.4, 0.4)))));
            a.undoAfter(300, () -> { p.removePotionEffect(PotionEffectType.NAUSEA); p.removePotionEffect(PotionEffectType.SLOWNESS); });
        });
        t.add("reverse", "Backwards", Kind.MOVE, Material.REPEATER, "Walking pushes them the wrong way for 10 seconds", (a, p) -> a.flag("reverse", 200));
        t.add("nojump", "No Jumping", Kind.MOVE, Material.SLIME_BALL, "Their legs forget how to jump for 15 seconds", (a, p) -> attr(a, p, Attribute.JUMP_STRENGTH, 0, 300));
        t.add("moon", "Moon Gravity", Kind.MOVE, Material.END_STONE, "Floaty low gravity for 15 seconds", (a, p) -> { t.safeFall(p, 400); attr(a, p, Attribute.GRAVITY, 0.012, 300); });
        t.add("heavy", "Heavy", Kind.MOVE, Material.ANVIL, "Super heavy and slow for 15 seconds", (a, p) -> {
            attr(a, p, Attribute.GRAVITY, 0.25, 300);
            attr(a, p, Attribute.MOVEMENT_SPEED, 0.05, 300);
            t.safeFall(p, 300);
        });
        t.add("tiny", "Tiny", Kind.MOVE, Material.RABBIT_FOOT, "Shrinks them for 30 seconds", (a, p) -> attr(a, p, Attribute.SCALE, 0.25, 600));
        t.add("giant", "Giant", Kind.MOVE, Material.TOTEM_OF_UNDYING, "Makes them huge for 30 seconds", (a, p) -> attr(a, p, Attribute.SCALE, 3.0, 600));
        t.add("swap", "Swap Places", Kind.MOVE, Material.ENDER_PEARL, "Swaps them with a random player in the same world", (a, p) -> {
            List<Player> others = new ArrayList<>(p.getWorld().getPlayers());
            others.remove(p);
            if (others.isEmpty()) { p.teleportAsync(JaceTrolls.safeSpot(p.getLocation(), 20)); return; }
            Player o = others.get(r.nextInt(others.size()));
            Location lp = p.getLocation(), lo = o.getLocation();
            p.teleportAsync(lo);
            o.teleportAsync(lp);
        });
        t.add("sky", "Sky Drop", Kind.MOVE, Material.ELYTRA, "Teleports them 60 blocks up (no fall damage)", (a, p) -> {
            t.safeFall(p, 400);
            p.teleportAsync(p.getLocation().add(0, 60, 0));
        });
        t.add("randomtp", "Random Teleport", Kind.MOVE, Material.CHORUS_FRUIT, "Teleports them somewhere nearby", (a, p) -> {
            p.teleportAsync(JaceTrolls.safeSpot(p.getLocation(), 30));
            sound(p, Sound.ENTITY_ENDERMAN_TELEPORT, 1f);
        });
        t.add("bouncy", "Bouncy", Kind.MOVE, Material.SLIME_BLOCK, "Every jump is a giant jump for 15 seconds", (a, p) -> { t.safeFall(p, 400); attr(a, p, Attribute.JUMP_STRENGTH, 1.6, 300); });
        t.add("hyper", "Hyper Speed", Kind.MOVE, Material.SUGAR, "Way too fast for 10 seconds", (a, p) -> attr(a, p, Attribute.MOVEMENT_SPEED, 0.6, 200));
        t.add("moonwalk", "Look Up", Kind.MOVE, Material.SPYGLASS, "Keeps making them look straight up for 8 seconds", (a, p) ->
                a.repeat(4, 40, n -> p.setRotation(p.getLocation().getYaw(), -90)));

        // ------------------------------------------------------------ scares & world
        t.add("creeper", "Creeper Hiss", Kind.SCARE, Material.CREEPER_HEAD, "A creeper hisses right behind them", (a, p) ->
                p.playSound(behind(p, 1.5), Sound.ENTITY_CREEPER_PRIMED, 1.2f, 1f));
        t.add("fakecreeper", "Fake Creeper", Kind.SCARE, Material.GUNPOWDER, "A real-looking creeper that blows up harmlessly", (a, p) -> {
            Creeper c = a.spawn(behind(p, 2), Creeper.class, x -> { x.setExplosionRadius(0); x.setMaxFuseTicks(30); x.setAI(false); }, 80);
            c.ignite();
            t.keepOnDeath(p);
        });
        t.add("guardian", "Jumpscare", Kind.SCARE, Material.PRISMARINE_SHARD, "The elder guardian face, with sound", (a, p) -> {
            p.spawnParticle(Particle.ELDER_GUARDIAN, p.getLocation(), 1);
            sound(p, Sound.ENTITY_ELDER_GUARDIAN_CURSE, 1f);
        });
        t.add("cave", "Cave Noises", Kind.SCARE, Material.SCULK, "Creepy cave sounds for 20 seconds", (a, p) ->
                a.repeat(80, 5, n -> p.playSound(behind(p, 3), Sound.AMBIENT_CAVE, 1f, 0.6f + r.nextFloat() * 0.4f)));
        t.add("lightning", "Lightning", Kind.SCARE, Material.LIGHTNING_ROD, "Harmless lightning strikes around them", (a, p) ->
                a.repeat(15, 6, n -> p.getWorld().strikeLightningEffect(p.getLocation().add(r.nextInt(-4, 5), 0, r.nextInt(-4, 5)))));
        t.add("anvils", "Anvil Rain", Kind.SCARE, Material.ANVIL, "Anvils fall on them (they don't hurt or land)", (a, p) ->
                a.repeat(5, 20, n -> {
                    FallingBlock f = a.spawn(p.getLocation().add(r.nextDouble(-2, 2), 12, r.nextDouble(-2, 2)), FallingBlock.class,
                            x -> { x.setBlockData(Material.ANVIL.createBlockData()); x.setDropItem(false); x.setHurtEntities(false); x.setCancelDrop(true); }, 100);
                }));
        t.add("faketnt", "Fake TNT", Kind.SCARE, Material.TNT, "Lit TNT at their feet that only goes poof", (a, p) -> { t.tnt(a, p.getLocation()); a.flag("nodamage", 80); });
        t.add("night", "Spooky Night", Kind.SCARE, Material.BLACK_CANDLE, "Midnight and a storm, only for them, 30 seconds", (a, p) -> {
            p.setPlayerTime(18000, false);
            p.setPlayerWeather(WeatherType.DOWNFALL);
            a.undoAfter(600, () -> { p.resetPlayerTime(); p.resetPlayerWeather(); });
        });
        t.add("firering", "Ring of Fire", Kind.SCARE, Material.FIRE_CHARGE, "Fire around them only they can see", (a, p) ->
                JaceTrolls.fakeBlocks(a, p, JaceTrolls.ring(p.getLocation(), 2, 1), Material.FIRE.createBlockData(), 200));
        t.add("cage", "Glass Cage", Kind.SCARE, Material.GLASS, "A glass box around them (only they see it)", (a, p) -> {
            freeze(a, p, 160);
            JaceTrolls.fakeBlocks(a, p, JaceTrolls.ring(p.getLocation(), 1, 3), Material.GLASS.createBlockData(), 160);
        });
        t.add("diamonds", "Fake Diamonds", Kind.SCARE, Material.DIAMOND_ORE, "The ground around them looks like diamonds", (a, p) -> {
            List<Location> l = new ArrayList<>();
            for (int x = -4; x <= 4; x++) for (int z = -4; z <= 4; z++) l.add(p.getLocation().getBlock().getLocation().add(x, -1, z));
            l.removeIf(x -> x.getBlock().getType().isAir());
            JaceTrolls.fakeBlocks(a, p, l, Material.DIAMOND_ORE.createBlockData(), 400);
        });
        t.add("chickens", "Chicken Swarm", Kind.SCARE, Material.EGG, "20 chickens appear around them for 20 seconds", (a, p) -> {
            for (int i = 0; i < 20; i++) a.spawn(p.getLocation().add(r.nextDouble(-3, 3), 1, r.nextDouble(-3, 3)), Chicken.class, null, 400);
        });
        t.add("pigrain", "Pig Rain", Kind.SCARE, Material.PORKCHOP, "Pigs fall from the sky (no harm, they vanish)", (a, p) ->
                a.repeat(6, 15, n -> a.spawn(p.getLocation().add(r.nextDouble(-4, 4), 15, r.nextDouble(-4, 4)), Pig.class, x -> x.setInvulnerable(true), 160)));
        t.add("bugs", "Creepy Crawlies", Kind.SCARE, Material.SPIDER_EYE, "Harmless bugs crawl around them", (a, p) -> {
            for (int i = 0; i < 12; i++) a.spawn(p.getLocation().add(r.nextDouble(-2, 2), 0.2, r.nextDouble(-2, 2)), Silverfish.class,
                    x -> { x.setAI(true); x.setInvulnerable(true); x.setSilent(false); }, 200);
            a.flag("nodamage", 200);
        });
        t.add("watcher", "The Watcher", Kind.SCARE, Material.WITHER_SKELETON_SKULL, "A stranger stares at them from far away, then vanishes", (a, p) -> {
            Location l = p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(14));
            l = l.getWorld().getHighestBlockAt(l).getLocation().add(0.5, 1, 0.5);
            l.setDirection(p.getLocation().toVector().subtract(l.toVector()));
            Location at = l;
            a.spawn(at, Mannequin.class, m -> { m.setImmovable(true); m.setInvulnerable(true); m.setGravity(false); }, 100);
            a.later(20, () -> p.playSound(at, Sound.AMBIENT_CAVE, 1f, 0.5f));
        });
        t.add("boom", "Explosion Sound", Kind.SCARE, Material.FIRE_CHARGE, "A huge boom right next to them", (a, p) -> { sound(p, Sound.ENTITY_GENERIC_EXPLODE, 0.8f); particle(p, Particle.EXPLOSION, 3); });
        t.add("dragon", "Dragon Roar", Kind.SCARE, Material.DRAGON_HEAD, "The Ender Dragon roars at them", (a, p) -> sound(p, Sound.ENTITY_ENDER_DRAGON_GROWL, 0.8f));
        t.add("darkness", "Darkness", Kind.SCARE, Material.BLACK_DYE, "Pulsing darkness for 15 seconds", (a, p) -> {
            effect(p, PotionEffectType.DARKNESS, 15, 0);
            a.repeat(60, 5, n -> sound(p, Sound.ENTITY_WARDEN_HEARTBEAT, 1f));
            a.undoAfter(300, () -> p.removePotionEffect(PotionEffectType.DARKNESS));
        });

        // ------------------------------------------------------------ fake screens & chat
        t.add("fakeban", "Fake Ban", Kind.SCREEN, Material.BARRIER, "Kicks them with a scary ban screen (they can rejoin)", (a, p) ->
                p.kick(Msg.parse("<red><bold>You are banned from this server!</bold>\n\n<gray>Reason: <white>Being too good at Minecraft\n\n<green>Just kidding! You were trolled. Rejoin any time :)")));
        t.add("kick", "Silly Kick", Kind.SCREEN, Material.LEATHER_BOOTS, "Kicks them with a silly reason (they can rejoin)", (a, p) ->
                p.kick(Msg.parse("<yellow>You were kicked for: <white>forgetting to blink\n\n<gray>(It's a troll. Rejoin!)")));
        t.add("fakeop", "Fake OP", Kind.SCREEN, Material.COMMAND_BLOCK, "Tells them they were made a server operator", (a, p) ->
                Msg.raw(p, "<gray><italic>[Server: Made " + p.getName() + " a server operator]"));
        t.add("fakedeath", "Fake Death", Kind.SCREEN, Material.SKELETON_SKULL, "A 'You died!' screen that isn't real", (a, p) -> {
            p.showTitle(title("<red><bold>You died!", "<gray>Score: <yellow>0"));
            sound(p, Sound.ENTITY_PLAYER_DEATH, 1f);
            Msg.raw(p, p.getName() + " fell out of the world");
        });
        t.add("demo", "Demo Screen", Kind.SCREEN, Material.MAP, "Shows the 'this is a demo' screen", (a, p) -> p.showDemoScreen());
        t.add("credits", "Credits", Kind.SCREEN, Material.END_PORTAL_FRAME, "Plays the end credits for them", (a, p) -> p.showWinScreen());
        t.add("crash", "Fake Crash", Kind.SCREEN, Material.REDSTONE_BLOCK, "Looks like their game is crashing", (a, p) -> {
            effect(p, PotionEffectType.BLINDNESS, 4, 0);
            a.undoAfter(80, () -> p.removePotionEffect(PotionEffectType.BLINDNESS));
            p.showTitle(title("<dark_red><bold>java.lang.OutOfMemoryError", "<gray>Saving world... please wait"));
            a.repeat(5, 8, n -> sound(p, Sound.BLOCK_NOTE_BLOCK_BASS, 0.5f + n * 0.1f));
        });
        t.add("notch", "Fake Join", Kind.SCREEN, Material.GOLDEN_APPLE, "Tells them a famous player joined", (a, p) ->
                Msg.raw(p, "<yellow>Notch joined the game"));
        t.add("sudo", "Make Them Say", Kind.SCREEN, Material.WRITABLE_BOOK, "Makes them say something silly in chat", (a, p) -> {
            String[] lines = {"I love trolls!", "I just tripped over nothing.", "Does anyone know how to craft a crafting table?", "My favorite block is dirt.", "I'm a little teapot."};
            p.chat(lines[r.nextInt(lines.length)]);
        });
        t.add("advancement", "Fake Advancement", Kind.SCREEN, Material.KNOWLEDGE_BOOK, "A silly fake advancement", (a, p) ->
                Msg.raw(p, p.getName() + " has made the advancement <green>[Professional Floor Inspector]"));
        t.add("scramble", "Scrambled Chat", Kind.SCREEN, Material.SUSPICIOUS_STEW, "Their chat comes out scrambled for 30 seconds", (a, p) -> a.flag("scramble", 600));
        t.add("uwu", "UwU Chat", Kind.SCREEN, Material.PINK_WOOL, "Their chat gets uwu-ified for 30 seconds", (a, p) -> a.flag("uwu", 600));
        t.add("caps", "SHOUTING", Kind.SCREEN, Material.GOAT_HORN, "EVERYTHING THEY SAY IS SHOUTED FOR 30 SECONDS", (a, p) -> a.flag("caps", 600));
        t.add("hacked", "Hacked!", Kind.SCREEN, Material.OBSERVER, "A fake 'system hacked' screen", (a, p) -> {
            p.showTitle(title("<green><bold>SYSTEM HACKED", "<dark_green>downloading inventory..."));
            a.repeat(4, 10, n -> Msg.raw(p, "<dark_green>" + Integer.toBinaryString(r.nextInt(1 << 20, 1 << 30))));
        });
        t.add("money", "Fake Millionaire", Kind.SCREEN, Material.GOLD_INGOT, "Tells them they got a million dollars", (a, p) -> {
            Msg.raw(p, "<green>+ $1,000,000.00 <gray>from <white>Console");
            sound(p, Sound.ENTITY_PLAYER_LEVELUP, 1f);
        });
        t.add("reported", "You Were Reported", Kind.SCREEN, Material.REDSTONE_TORCH, "A scary 'you were reported' warning", (a, p) -> {
            p.showTitle(title("<red><bold>WARNING", "<white>You were reported for cheating"));
            sound(p, Sound.BLOCK_ANVIL_LAND, 0.6f);
        });
        t.add("pumpkin", "Pumpkin Head", Kind.SCREEN, Material.CARVED_PUMPKIN, "A pumpkin on their head for 30 seconds", (a, p) -> {
            ItemStack worn = p.getInventory().getHelmet();
            // Already wearing a troll pumpkin: don't remember that as their real helmet.
            ItemStack old = t.tagged(worn) ? null : worn;
            p.getInventory().setHelmet(t.tagged(new ItemStack(Material.CARVED_PUMPKIN), "<gold>Troll Pumpkin"));
            a.undoAfter(600, () -> {
                ItemStack now = p.getInventory().getHelmet();
                if (now == null || now.getType().isAir() || t.tagged(now)) p.getInventory().setHelmet(old);
                else if (old != null) for (ItemStack left : p.getInventory().addItem(old).values()) p.getWorld().dropItem(p.getLocation(), left);
                t.removeTagged(p);
            });
        });

        // ------------------------------------------------------------ inventory & items
        t.add("drop", "Butterfingers", Kind.ITEMS, Material.MILK_BUCKET, "Drops what they're holding (they can pick it up)", (a, p) -> {
            ItemStack it = p.getInventory().getItemInMainHand();
            if (it.getType().isAir()) return;
            p.getInventory().setItemInMainHand(null);
            Item i = p.getWorld().dropItem(p.getLocation().add(p.getLocation().getDirection().setY(0).normalize().multiply(1.5)).add(0, 0.5, 0), it);
            i.setPickupDelay(30);
            i.setOwner(p.getUniqueId());
        });
        t.add("shuffle", "Shuffle Inventory", Kind.ITEMS, Material.BUNDLE, "Mixes up where everything is", (a, p) -> {
            PlayerInventory inv = p.getInventory();
            List<ItemStack> items = new ArrayList<>();
            for (int i = 0; i < 36; i++) items.add(inv.getItem(i));
            Collections.shuffle(items);
            for (int i = 0; i < 36; i++) inv.setItem(i, items.get(i));
        });
        t.add("vanish", "Where Did It Go?", Kind.ITEMS, Material.ENDER_CHEST, "Hides their whole inventory for 15 seconds (it comes back)", (a, p) -> JaceTrolls.hideInventory(a, p, 300));
        t.add("flip", "Flip Hotbar", Kind.ITEMS, Material.PISTON, "Puts their hotbar in reverse order", (a, p) -> {
            PlayerInventory inv = p.getInventory();
            for (int i = 0; i < 4; i++) { ItemStack x = inv.getItem(i); inv.setItem(i, inv.getItem(8 - i)); inv.setItem(8 - i, x); }
        });
        t.add("fakeloot", "Fake Loot", Kind.ITEMS, Material.DIAMOND, "Fills empty slots with 'diamonds' that turn to dust after 30 seconds", (a, p) -> {
            PlayerInventory inv = p.getInventory();
            for (int i = 0; i < 36; i++) if (inv.getItem(i) == null) inv.setItem(i, t.tagged(new ItemStack(Material.DIAMOND, 64), "<aqua>Diamond"));
            a.undoAfter(600, () -> { t.removeTagged(p); Msg.raw(p, "<gray>Your diamonds turned to dust..."); });
        });
        t.add("sticky", "Sticky Hand", Kind.ITEMS, Material.HONEY_BLOCK, "They can't switch hotbar slots for 15 seconds", (a, p) -> a.flag("sticky", 300));
        t.add("weak", "Weak Hands", Kind.ITEMS, Material.WOODEN_PICKAXE, "They can't break blocks for 20 seconds", (a, p) -> a.flag("weak", 400));
        t.add("junk", "Junk Gift", Kind.ITEMS, Material.ROTTEN_FLESH, "Gives them a pile of junk (gone after a minute)", (a, p) -> {
            for (Material m : JaceTrolls.junk()) p.getInventory().addItem(t.tagged(new ItemStack(m, 16), "<gray>A gift from staff"));
            a.undoAfter(1200, () -> t.removeTagged(p));
        });
        t.add("excalibur", "Excalibur", Kind.ITEMS, Material.WOODEN_SWORD, "A 'legendary' sword that does nothing (gone after a minute)", (a, p) -> {
            ItemStack s = t.tagged(new ItemStack(Material.WOODEN_SWORD), "<gold><bold>EXCALIBUR</bold>");
            s.editMeta(m -> m.setEnchantmentGlintOverride(true));
            p.getInventory().addItem(s);
            Msg.raw(p, "<gold>You found the legendary sword Excalibur!");
            a.undoAfter(1200, () -> t.removeTagged(p));
        });
        t.add("hurt", "Phantom Pain", Kind.ITEMS, Material.SWEET_BERRIES, "Hurt flashes and sounds, but no real damage", (a, p) ->
                a.repeat(15, 8, n -> { p.playHurtAnimation(0); sound(p, Sound.ENTITY_PLAYER_HURT, 1f); }));
        t.add("hungry", "Sudden Hunger", Kind.ITEMS, Material.BREAD, "Empty belly for 20 seconds (it comes back)", (a, p) -> {
            int food = p.getFoodLevel();
            float sat = p.getSaturation();
            p.setFoodLevel(2);
            a.undoAfter(400, () -> { p.setFoodLevel(Math.max(food, p.getFoodLevel())); p.setSaturation(sat); });
        });
        t.add("smite", "Smite", Kind.ITEMS, Material.TRIDENT, "Lightning kills them, but they keep everything", (a, p) -> {
            t.keepOnDeath(p);
            p.getWorld().strikeLightningEffect(p.getLocation());
            p.setHealth(0);
        });
        t.add("bubbles", "Bubble Trouble", Kind.ITEMS, Material.WATER_BUCKET, "Can't breathe properly for a bit (never drowns)", (a, p) -> {
            int air = p.getRemainingAir();
            p.setRemainingAir(30);
            a.flag("nodamage", 100);
            a.undoAfter(100, () -> p.setRemainingAir(Math.max(air, p.getRemainingAir())));
        });
        t.add("glow", "Glowing", Kind.ITEMS, Material.GLOW_INK_SAC, "They glow through walls for 30 seconds", (a, p) -> {
            effect(p, PotionEffectType.GLOWING, 30, 0);
            a.undoAfter(600, () -> p.removePotionEffect(PotionEffectType.GLOWING));
        });
        t.add("levitate", "Levitate", Kind.ITEMS, Material.SHULKER_SHELL, "They float up for 5 seconds (soft landing)", (a, p) -> {
            t.safeFall(p, 400);
            effect(p, PotionEffectType.LEVITATION, 5, 1);
            a.undoAfter(100, () -> { p.removePotionEffect(PotionEffectType.LEVITATION); effect(p, PotionEffectType.SLOW_FALLING, 8, 0); });
        });
    }
}
