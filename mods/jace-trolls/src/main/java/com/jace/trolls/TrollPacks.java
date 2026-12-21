package com.jace.trolls;

import com.jace.core.Msg;
import com.jace.trolls.JaceTrolls.Kind;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import io.papermc.paper.registry.RegistryAccess;
import io.papermc.paper.registry.RegistryKey;
import org.bukkit.Sound;
import org.bukkit.WeatherType;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ThreadLocalRandom;

import static com.jace.trolls.JaceTrolls.attr;
import static com.jace.trolls.JaceTrolls.behind;
import static com.jace.trolls.JaceTrolls.title;
import static com.jace.trolls.JaceTrolls.trollEffect;

/**
 * The big packs of trolls (sounds, particles, mobs, blocks, chat and more), built from a few safe
 * pieces. The same rules as every other troll:
 * - everything ends by itself within 30 seconds, and /trolls stop ends it right away;
 * - repeats run at most every 2 ticks, and nothing makes the player's game send extra packets;
 * - mobs can't move, attack, burn or drop anything, and vanish at the end;
 * - blocks are only shown to the player (the world never changes).
 * Names are looked up by their Minecraft id, so a sound, particle or mob that this version doesn't
 * have is just skipped instead of breaking the plugin.
 */
final class TrollPacks {
    private TrollPacks() {}

    private static final ThreadLocalRandom R = ThreadLocalRandom.current();

    static void addAll(JaceTrolls t) {
        sounds(t);
        effects(t);
        mobs(t);
        blocks(t);
        chat(t);
        movement(t);
    }

    private static String slug(String s) { return s.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("(^-|-$)", ""); }

    private static Location around(Player p, double min, double max) {
        double ang = R.nextDouble(Math.PI * 2), d = R.nextDouble(min, max);
        return p.getLocation().add(Math.cos(ang) * d, R.nextDouble(0, 2), Math.sin(ang) * d);
    }

    // ================================================================ sounds

    /** {Minecraft sound id, name in the menu, icon}. */
    private static final String[][] SOUNDS = {
            {"entity.cow.ambient", "Cow", "LEATHER"}, {"entity.pig.ambient", "Pig", "PORKCHOP"}, {"entity.sheep.ambient", "Sheep", "WHITE_WOOL"},
            {"entity.chicken.ambient", "Chicken", "FEATHER"}, {"entity.cat.ambient", "Cat", "COD"}, {"entity.cat.hiss", "Angry Cat", "TROPICAL_FISH"},
            {"entity.wolf.howl", "Wolf Howl", "BONE"}, {"entity.wolf.growl", "Wolf Growl", "BONE_MEAL"}, {"entity.ghast.scream", "Ghast Scream", "GHAST_TEAR"},
            {"entity.zombie.ambient", "Zombie", "ROTTEN_FLESH"}, {"entity.zombie.attack_wooden_door", "Door Banging", "OAK_DOOR"},
            {"entity.skeleton.ambient", "Skeleton", "BONE_BLOCK"}, {"entity.spider.ambient", "Spider", "COBWEB"}, {"entity.enderman.scream", "Enderman Scream", "ENDER_PEARL"},
            {"entity.enderman.stare", "Enderman Stare", "ENDER_EYE"}, {"entity.witch.celebrate", "Witch Laugh", "CAULDRON"}, {"entity.villager.no", "Villager No", "EMERALD"},
            {"entity.villager.yes", "Villager Yes", "EMERALD_BLOCK"}, {"entity.villager.ambient", "Villager Hmm", "BELL"}, {"entity.pillager.ambient", "Pillager", "CROSSBOW"},
            {"entity.ravager.roar", "Ravager Roar", "SADDLE"}, {"entity.warden.roar", "Warden Roar", "SCULK_CATALYST"}, {"entity.warden.heartbeat", "Heartbeat", "SCULK_SENSOR"},
            {"entity.wither.spawn", "Wither Spawn", "WITHER_ROSE"}, {"entity.wither.ambient", "Wither", "SOUL_SAND"}, {"entity.blaze.ambient", "Blaze", "BLAZE_ROD"},
            {"entity.phantom.ambient", "Phantom", "PHANTOM_MEMBRANE"}, {"entity.goat.screaming.ambient", "Screaming Goat", "GOAT_HORN"}, {"entity.fox.screech", "Fox Screech", "SWEET_BERRIES"},
            {"entity.panda.sneeze", "Panda Sneeze", "BAMBOO"}, {"entity.parrot.ambient", "Parrot", "COOKIE"}, {"entity.dolphin.play", "Dolphin", "HEART_OF_THE_SEA"},
            {"entity.horse.ambient", "Horse", "HAY_BLOCK"}, {"entity.donkey.ambient", "Donkey", "CHEST"}, {"entity.llama.spit", "Llama Spit", "WHITE_CARPET"},
            {"entity.frog.ambient", "Frog", "LILY_PAD"}, {"entity.bee.loop_aggressive", "Angry Bees", "BEEHIVE"}, {"entity.silverfish.ambient", "Silverfish", "STONE_BRICKS"},
            {"entity.slime.squish", "Slime", "SLIME_BALL"}, {"entity.puffer_fish.blow_up", "Pufferfish", "PUFFERFISH"}, {"entity.allay.ambient_without_item", "Allay", "AMETHYST_SHARD"},
            {"entity.sniffer.idle", "Sniffer", "TORCHFLOWER_SEEDS"}, {"entity.camel.ambient", "Camel", "SAND"}, {"entity.player.burp", "Burp", "COOKED_BEEF"},
            {"entity.player.hurt", "Ouch", "RED_DYE"}, {"entity.generic.eat", "Munching", "APPLE"}, {"entity.generic.drink", "Slurping", "POTION"},
            {"entity.item.break", "Tool Break", "IRON_PICKAXE"}, {"entity.item.pickup", "Item Pickup", "HOPPER"}, {"entity.experience_orb.pickup", "XP Ding", "EXPERIENCE_BOTTLE"},
            {"entity.player.levelup", "Level Up", "ENCHANTING_TABLE"}, {"entity.arrow.hit_player", "Arrow Hit", "ARROW"}, {"entity.firework_rocket.blast", "Firework Bang", "FIREWORK_STAR"},
            {"entity.firework_rocket.twinkle", "Twinkle", "GLOWSTONE_DUST"}, {"entity.tnt.primed", "TNT Hiss", "TNT"}, {"entity.lightning_bolt.thunder", "Thunder", "LIGHTNING_ROD"},
            {"block.glass.break", "Glass Break", "GLASS"}, {"block.chest.open", "Chest Open", "CHEST"}, {"block.wooden_door.open", "Door Creak", "SPRUCE_DOOR"},
            {"block.iron_door.close", "Iron Door Slam", "IRON_DOOR"}, {"block.portal.trigger", "Portal Whoosh", "OBSIDIAN"}, {"block.bell.use", "Bell", "BELL"},
            {"block.note_block.pling", "Pling", "NOTE_BLOCK"}, {"block.note_block.didgeridoo", "Didgeridoo", "JUKEBOX"}, {"block.note_block.cow_bell", "Cowbell", "GOLD_BLOCK"},
            {"block.anvil.land", "Anvil Clang", "ANVIL"}, {"block.lava.pop", "Lava Pop", "MAGMA_BLOCK"}, {"block.fire.ambient", "Crackling Fire", "CAMPFIRE"},
            {"block.stone.break", "Mining Noises", "STONE_PICKAXE"}, {"block.beacon.activate", "Beacon", "BEACON"}, {"block.end_portal.spawn", "End Portal", "END_PORTAL_FRAME"},
            {"block.conduit.activate", "Conduit", "CONDUIT"}, {"block.sculk_shrieker.shriek", "Shrieker", "SCULK_SHRIEKER"}, {"item.totem.use", "Totem Pop", "TOTEM_OF_UNDYING"},
            {"ui.toast.challenge_complete", "Challenge Complete", "NETHER_STAR"}, {"ui.button.click", "Click", "STONE_BUTTON"}, {"event.raid.horn", "Raid Horn", "WHITE_BANNER"},
            {"ambient.cave", "Cave", "COBBLED_DEEPSLATE"}, {"entity.zombie_villager.cure", "Zombie Cure", "GOLDEN_APPLE"}, {"entity.elder_guardian.curse", "Guardian Curse", "PRISMARINE_SHARD"},
    };

    private static void sounds(JaceTrolls t) {
        for (String[] s : SOUNDS) {
            Sound snd = RegistryAccess.registryAccess().getRegistry(RegistryKey.SOUND_EVENT).get(NamespacedKey.minecraft(s[0]));
            if (snd == null) { t.getLogger().info("Skipping sound trolls for " + s[0] + " (not in this version)."); continue; }
            Material icon = mat(s[2], Material.NOTE_BLOCK);
            String id = slug(s[1]), name = s[1];
            t.add("sound-" + id, name + " Noise", Kind.SOUNDS, icon, "A " + name.toLowerCase(Locale.ROOT) + " sound right behind them", (a, p) ->
                    p.playSound(behind(p, 1.5), snd, 1.2f, 1f));
            t.add("haunt-" + id, "Haunted by " + name, Kind.SOUNDS, icon, "The " + name.toLowerCase(Locale.ROOT) + " sound from random spots, every 3 seconds for 21 seconds", (a, p) ->
                    a.repeat(60, 7, n -> p.playSound(around(p, 4, 9), snd, 1f, R.nextFloat(0.8f, 1.2f))));
            t.add("remix-" + id, name + " Remix", Kind.SOUNDS, icon, "The " + name.toLowerCase(Locale.ROOT) + " sound 8 times, higher every time", (a, p) ->
                    a.repeat(5, 8, n -> p.playSound(p.getLocation(), snd, 1f, 0.5f + n * 0.2f)));
        }
    }

    // ================================================================ particles and effects

    /** {Minecraft particle id, name in the menu, icon}. Only particles that need no extra data. */
    private static final String[][] PARTICLES = {
            {"heart", "Hearts", "POPPY"}, {"angry_villager", "Angry Clouds", "COAL"}, {"happy_villager", "Sparkles", "EMERALD"},
            {"flame", "Flames", "BLAZE_POWDER"}, {"soul_fire_flame", "Soul Flames", "SOUL_TORCH"}, {"smoke", "Smoke", "GRAY_DYE"},
            {"large_smoke", "Big Smoke", "CAMPFIRE"}, {"cloud", "Clouds", "WHITE_WOOL"}, {"snowflake", "Snow", "SNOWBALL"},
            {"note", "Music Notes", "NOTE_BLOCK"}, {"enchant", "Enchanting", "ENCHANTED_BOOK"}, {"portal", "Portal Swirl", "OBSIDIAN"},
            {"end_rod", "Star Sparks", "END_ROD"}, {"totem_of_undying", "Totem Burst", "TOTEM_OF_UNDYING"}, {"bubble_pop", "Bubbles", "WATER_BUCKET"},
            {"dripping_water", "Drippy", "BUCKET"}, {"dripping_lava", "Lava Drip", "LAVA_BUCKET"}, {"dripping_honey", "Honey Drip", "HONEY_BOTTLE"},
            {"falling_obsidian_tear", "Crying", "CRYING_OBSIDIAN"}, {"crit", "Crit Stars", "IRON_SWORD"}, {"enchanted_hit", "Magic Hits", "DIAMOND_SWORD"},
            {"witch", "Witch Magic", "CAULDRON"}, {"glow", "Glow Squid Glow", "GLOW_INK_SAC"}, {"squid_ink", "Ink Cloud", "INK_SAC"},
            {"spore_blossom_air", "Spores", "SPORE_BLOSSOM"}, {"cherry_leaves", "Cherry Petals", "CHERRY_LEAVES"}, {"ash", "Ash", "BASALT"},
            {"white_ash", "Ghost Ash", "BONE_MEAL"}, {"warped_spore", "Warped Spores", "WARPED_FUNGUS"}, {"crimson_spore", "Crimson Spores", "CRIMSON_FUNGUS"},
            {"sculk_soul", "Sculk Souls", "SCULK"}, {"soul", "Souls", "SOUL_SAND"}, {"wax_on", "Wax", "HONEYCOMB"},
            {"electric_spark", "Sparks", "LIGHTNING_ROD"}, {"scrape", "Scrapes", "COPPER_INGOT"}, {"sonic_boom", "Sonic Boom", "ECHO_SHARD"},
            {"firework", "Firework Sparks", "FIREWORK_ROCKET"}, {"explosion", "Mini Explosions", "GUNPOWDER"}, {"lava", "Lava Pops", "MAGMA_CREAM"},
            {"mycelium", "Mycelium Dust", "MYCELIUM"}, {"nautilus", "Nautilus Swirl", "NAUTILUS_SHELL"}, {"dolphin", "Dolphin Trail", "HEART_OF_THE_SEA"},
            {"composter", "Compost", "COMPOSTER"}, {"egg_crack", "Egg Shells", "EGG"}, {"trial_spawner_detection", "Spawner Flames", "TRIAL_KEY"},
    };

    private static void effects(JaceTrolls t) {
        for (String[] s : PARTICLES) {
            Particle pt = RegistryAccess.registryAccess().getRegistry(RegistryKey.PARTICLE_TYPE).get(NamespacedKey.minecraft(s[0]));
            if (pt == null || pt.getDataType() != Void.class) { t.getLogger().info("Skipping particle trolls for " + s[0] + "."); continue; }
            Material icon = mat(s[2], Material.BLAZE_POWDER);
            String id = slug(s[1]), name = s[1];
            t.add("aura-" + id, name + " Aura", Kind.EFFECTS, icon, name + " swirl around them for 10 seconds", (a, p) ->
                    a.repeat(5, 40, n -> p.getWorld().spawnParticle(pt, p.getLocation().add(0, 1, 0), 6, 0.6, 0.9, 0.6, 0.01)));
            t.add("cloud-" + id, name + " Rain Cloud", Kind.EFFECTS, icon, "A little cloud of " + name.toLowerCase(Locale.ROOT) + " follows above their head for 10 seconds", (a, p) ->
                    a.repeat(4, 50, n -> p.getWorld().spawnParticle(pt, p.getLocation().add(0, 3, 0), 5, 0.5, 0.1, 0.5, 0)));
            t.add("burst-" + id, name + " Burst", Kind.EFFECTS, icon, "One big burst of " + name.toLowerCase(Locale.ROOT), (a, p) ->
                    p.getWorld().spawnParticle(pt, p.getLocation().add(0, 1, 0), 60, 1.2, 1.2, 1.2, 0.05));
        }
        // Effects without an icon (so they look mysterious). Each is taken off at the end or on /trolls stop.
        Object[][] fx = {
                {PotionEffectType.SLOWNESS, "Snail Mode", "SOUL_SAND", 3}, {PotionEffectType.MINING_FATIGUE, "Tired Arms", "PRISMARINE", 2},
                {PotionEffectType.NAUSEA, "Seasick", "PUFFERFISH", 0}, {PotionEffectType.BLINDNESS, "Lights Out", "BLACK_CONCRETE", 0},
                {PotionEffectType.DARKNESS, "The Dark", "SCULK", 0}, {PotionEffectType.LEVITATION, "Floaty", "SHULKER_SHELL", 0},
                {PotionEffectType.SLOW_FALLING, "Feather Fall", "FEATHER", 0}, {PotionEffectType.GLOWING, "Spotlight", "GLOWSTONE", 0},
                {PotionEffectType.JUMP_BOOST, "Kangaroo", "RABBIT_FOOT", 3}, {PotionEffectType.SPEED, "Zoomies", "SUGAR", 4},
                {PotionEffectType.WEAKNESS, "Noodle Arms", "STICK", 1}, {PotionEffectType.HASTE, "Fast Hands", "GOLDEN_PICKAXE", 4},
                {PotionEffectType.NIGHT_VISION, "Too Bright", "GOLDEN_CARROT", 0}, {PotionEffectType.INVISIBILITY, "Ghost Mode", "GLASS_PANE", 0},
                {PotionEffectType.DOLPHINS_GRACE, "Fish Mode", "TROPICAL_FISH", 0}, {PotionEffectType.UNLUCK, "Bad Luck", "DEAD_BUSH", 2},
        };
        for (Object[] f : fx) {
            PotionEffectType type = (PotionEffectType) f[0];
            String name = (String) f[1];
            Material icon = mat((String) f[2], Material.POTION);
            int lvl = (int) f[3];
            boolean falls = type == PotionEffectType.LEVITATION || type == PotionEffectType.JUMP_BOOST;
            t.add("effect-" + slug(name), name, Kind.EFFECTS, icon, "A secret " + name.toLowerCase(Locale.ROOT) + " effect for 10 seconds", (a, p) -> {
                if (falls) t.safeFall(p, 400);
                trollEffect(a, p, type, 10, lvl);
            });
            t.add("effect-" + slug(name) + "-long", name + " (Long)", Kind.EFFECTS, icon, "A secret " + name.toLowerCase(Locale.ROOT) + " effect for 30 seconds", (a, p) -> {
                if (falls) t.safeFall(p, 800);
                trollEffect(a, p, type, 30, lvl);
            });
        }
    }

    // ================================================================ mobs

    /** {Minecraft entity id, name in the menu, icon}. They can't move or attack, and vanish. */
    private static final String[][] MOBS = {
            {"zombie", "Zombie", "ZOMBIE_HEAD"}, {"skeleton", "Skeleton", "SKELETON_SKULL"}, {"creeper", "Creeper", "CREEPER_HEAD"},
            {"spider", "Spider", "SPIDER_EYE"}, {"enderman", "Enderman", "ENDER_PEARL"}, {"witch", "Witch", "CAULDRON"},
            {"pillager", "Pillager", "CROSSBOW"}, {"vindicator", "Vindicator", "IRON_AXE"}, {"evoker", "Evoker", "TOTEM_OF_UNDYING"},
            {"ravager", "Ravager", "SADDLE"}, {"blaze", "Blaze", "BLAZE_ROD"}, {"wither_skeleton", "Wither Skeleton", "WITHER_SKELETON_SKULL"},
            {"piglin", "Piglin", "GOLD_INGOT"}, {"piglin_brute", "Piglin Brute", "GOLDEN_AXE"}, {"hoglin", "Hoglin", "COOKED_PORKCHOP"},
            {"drowned", "Drowned", "TRIDENT"}, {"husk", "Husk", "SAND"}, {"stray", "Stray", "ICE"},
            {"slime", "Slime", "SLIME_BALL"}, {"magma_cube", "Magma Cube", "MAGMA_CREAM"}, {"iron_golem", "Iron Golem", "IRON_BLOCK"},
            {"snow_golem", "Snowman", "CARVED_PUMPKIN"}, {"villager", "Villager", "EMERALD"}, {"wandering_trader", "Wandering Trader", "LEAD"},
            {"cow", "Cow", "LEATHER"}, {"pig", "Pig", "PORKCHOP"}, {"sheep", "Sheep", "WHITE_WOOL"},
            {"chicken", "Chicken", "EGG"}, {"goat", "Goat", "GOAT_HORN"}, {"panda", "Panda", "BAMBOO"},
            {"polar_bear", "Polar Bear", "COD"}, {"fox", "Fox", "SWEET_BERRIES"}, {"frog", "Frog", "LILY_PAD"},
            {"axolotl", "Axolotl", "AXOLOTL_BUCKET"}, {"allay", "Allay", "AMETHYST_SHARD"}, {"sniffer", "Sniffer", "TORCHFLOWER_SEEDS"},
            {"camel", "Camel", "CACTUS"}, {"armadillo", "Armadillo", "ARMADILLO_SCUTE"}, {"breeze", "Breeze", "WIND_CHARGE"},
            {"bogged", "Bogged", "BROWN_MUSHROOM"},
    };

    private static void mobs(JaceTrolls t) {
        for (String[] s : MOBS) {
            EntityType type = RegistryAccess.registryAccess().getRegistry(RegistryKey.ENTITY_TYPE).get(NamespacedKey.minecraft(s[0]));
            Class<? extends Entity> cls = type == null ? null : type.getEntityClass();
            if (cls == null || !type.isSpawnable() || !LivingEntity.class.isAssignableFrom(cls)) { t.getLogger().info("Skipping mob trolls for " + s[0] + "."); continue; }
            Material icon = mat(s[2], Material.SPAWNER);
            String id = slug(s[1]), name = s[1], many = plural(name), low = name.toLowerCase(Locale.ROOT);
            t.add("circle-" + id, many + " Circle", Kind.MOBS, icon, "8 " + plural(low) + " stand around them and stare for 10 seconds", (a, p) -> {
                for (int i = 0; i < 8; i++) {
                    double ang = Math.PI * 2 * i / 8;
                    Location l = p.getLocation().add(Math.cos(ang) * 3, 0, Math.sin(ang) * 3);
                    l.setDirection(p.getLocation().toVector().subtract(l.toVector()));
                    statue(a, l, cls, 200);
                }
            });
            t.add("stalker-" + id, name + " Stalker", Kind.MOBS, icon, "A " + low + " keeps showing up right behind them for 15 seconds", (a, p) -> {
                Entity e = statue(a, behind(p, 2), cls, 300);
                a.repeat(10, 30, n -> {
                    if (!e.isValid() || !e.getWorld().equals(p.getWorld())) return;
                    Location l = behind(p, 2);
                    l.setDirection(p.getLocation().toVector().subtract(l.toVector()));
                    e.teleport(l);
                });
            });
            t.add("rain-" + id, "It's Raining " + many, Kind.MOBS, icon, plural(name) + " fall from the sky around them and vanish", (a, p) -> {
                a.repeat(10, 8, n -> faller(a, p.getLocation().add(R.nextDouble(-4, 4), 10, R.nextDouble(-4, 4)), cls, 100));
            });
        }
    }

    private static String plural(String n) {
        if (n.endsWith("s") || n.endsWith("sheep") || n.endsWith("Sheep") || n.endsWith("fish")) return n;
        if (n.endsWith("man")) return n.substring(0, n.length() - 3) + "men";
        if (n.endsWith("x")) return n + "es";
        return n + "s";
    }

    /** A mob that can't move, attack, burn or be hurt, and vanishes after {@code ticks}. */
    private static Entity statue(JaceTrolls.Active a, Location l, Class<? extends Entity> cls, long ticks) {
        return a.spawn(l, cls, e -> {
            e.setInvulnerable(true);
            e.setSilent(false);
            if (e instanceof LivingEntity le) { le.setAI(false); le.setCollidable(false); le.setRemoveWhenFarAway(false); le.setCanPickupItems(false); }
            if (e instanceof Mob m) m.setTarget(null);
            if (e instanceof org.bukkit.entity.Slime sl) sl.setSize(2);
        }, ticks);
    }

    /** Like a statue, but it falls (mobs with no AI just hang in the air). It still can't hurt anyone or burn. */
    private static Entity faller(JaceTrolls.Active a, Location l, Class<? extends Entity> cls, long ticks) {
        return a.spawn(l, cls, e -> {
            e.setInvulnerable(true);
            if (e instanceof LivingEntity le) { le.setCollidable(false); le.setRemoveWhenFarAway(false); le.setCanPickupItems(false); }
            if (e instanceof org.bukkit.entity.Slime sl) sl.setSize(2);
        }, ticks);
    }

    // ================================================================ blocks and world (only they see the blocks)

    private static final String[][] BLOCKS = {
            {"GOLD_BLOCK", "Gold"}, {"DIAMOND_BLOCK", "Diamond"}, {"EMERALD_BLOCK", "Emerald"}, {"NETHERITE_BLOCK", "Netherite"},
            {"TNT", "TNT"}, {"SLIME_BLOCK", "Slime"}, {"HONEY_BLOCK", "Honey"}, {"ICE", "Ice"}, {"PACKED_ICE", "Packed Ice"},
            {"OBSIDIAN", "Obsidian"}, {"CRYING_OBSIDIAN", "Crying Obsidian"}, {"BEDROCK", "Bedrock"}, {"GLOWSTONE", "Glowstone"},
            {"SEA_LANTERN", "Sea Lantern"}, {"MAGMA_BLOCK", "Magma"}, {"SCULK", "Sculk"}, {"AMETHYST_BLOCK", "Amethyst"},
            {"PUMPKIN", "Pumpkin"}, {"MELON", "Melon"}, {"HAY_BLOCK", "Hay"}, {"BOOKSHELF", "Bookshelf"}, {"CAKE", "Cake"},
            {"PINK_WOOL", "Pink Wool"}, {"BLACK_CONCRETE", "Black Concrete"}, {"RED_MUSHROOM_BLOCK", "Mushroom"}, {"SPONGE", "Sponge"},
            {"CRAFTING_TABLE", "Crafting Table"}, {"BARREL", "Barrel"}, {"NOTE_BLOCK", "Note Block"}, {"COPPER_BLOCK", "Copper"},
    };

    private static void blocks(JaceTrolls t) {
        for (String[] b : BLOCKS) {
            Material m = Material.matchMaterial(b[0]);
            if (m == null || !m.isBlock()) continue;
            BlockData data = m.createBlockData();
            String id = slug(b[1]), name = b[1];
            t.add("floor-" + id, name + " Floor", Kind.WORLD, m, "The ground around them looks like " + name.toLowerCase(Locale.ROOT) + " for 15 seconds", (a, p) ->
                    JaceTrolls.fakeBlocks(a, p, floor(p, 4), data, 300));
            t.add("walls-" + id, name + " Walls", Kind.WORLD, m, "Walls of " + name.toLowerCase(Locale.ROOT) + " around them for 10 seconds", (a, p) ->
                    JaceTrolls.fakeBlocks(a, p, walls(p, 3, 2), data, 200));
            t.add("blink-" + id, name + " Blink", Kind.WORLD, m, "Blocks near them flash to " + name.toLowerCase(Locale.ROOT) + " and back, for 10 seconds", (a, p) -> {
                List<Location> spots = floor(p, 3);
                a.repeat(20, 10, n -> {
                    if (!p.isOnline()) return;
                    for (Location l : spots) p.sendBlockChange(l, n % 2 == 0 ? data : l.getBlock().getBlockData());
                });
                a.undoAfter(220, () -> { if (p.isOnline()) for (Location l : spots) p.sendBlockChange(l, l.getBlock().getBlockData()); });
            });
        }
        // Their own sky: time and weather only they see, put back after 30 seconds.
        Object[][] skies = {
                {"Sunrise", 23000L, false, "ORANGE_DYE"}, {"Noon", 6000L, false, "SUNFLOWER"}, {"Sunset", 12500L, false, "RED_DYE"},
                {"Midnight", 18000L, false, "BLACK_DYE"}, {"Rainy Morning", 1000L, true, "WATER_BUCKET"}, {"Rainy Night", 18000L, true, "BLUE_DYE"},
                {"Gloomy Noon", 6000L, true, "GRAY_DYE"}, {"Stormy Sunset", 12500L, true, "LIGHTNING_ROD"},
        };
        for (Object[] s : skies) {
            String name = (String) s[0];
            long time = (long) s[1];
            boolean rain = (boolean) s[2];
            t.add("sky-" + slug(name), "Sky: " + name, Kind.WORLD, mat((String) s[3], Material.CLOCK), "Their sky turns to " + name.toLowerCase(Locale.ROOT) + " for 30 seconds", (a, p) -> {
                p.setPlayerTime(time, false);
                p.setPlayerWeather(rain ? WeatherType.DOWNFALL : WeatherType.CLEAR);
                a.undoAfter(600, () -> { p.resetPlayerTime(); p.resetPlayerWeather(); });
            });
        }
        t.add("timelapse", "Time Lapse", Kind.WORLD, Material.CLOCK, "Their days fly by in 10 seconds", (a, p) -> {
            a.repeat(4, 50, n -> p.setPlayerTime(n * 480L, false));
            a.undoAfter(210, p::resetPlayerTime);
        });
        t.add("weatherflip", "Weather Flip", Kind.WORLD, Material.WATER_BUCKET, "Rain on, rain off, every second for 10 seconds", (a, p) -> {
            a.repeat(20, 10, n -> p.setPlayerWeather(n % 2 == 0 ? WeatherType.DOWNFALL : WeatherType.CLEAR));
            a.undoAfter(210, p::resetPlayerWeather);
        });
    }

    private static List<Location> floor(Player p, int r) {
        List<Location> l = new ArrayList<>();
        Location c = p.getLocation().getBlock().getLocation();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            Location at = c.clone().add(x, -1, z);
            if (!at.getBlock().getType().isAir()) l.add(at);
        }
        return l;
    }

    /** Walls around them, open at the top, only where there's air now. */
    private static List<Location> walls(Player p, int r, int h) {
        List<Location> l = new ArrayList<>();
        Location c = p.getLocation().getBlock().getLocation();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) {
            if (Math.abs(x) != r && Math.abs(z) != r) continue;
            for (int y = 0; y < h; y++) {
                Location at = c.clone().add(x, y, z);
                if (at.getBlock().getType().isAir()) l.add(at);
            }
        }
        return l;
    }

    // ================================================================ chat and titles (only they see them)

    private static final String[] DEATHS = {
            "%s was squashed by a falling cow", "%s tried to swim in lava (it did not go well)", "%s was poked to death by a sweet berry bush",
            "%s forgot how to breathe", "%s was eaten by a very hungry chicken", "%s tripped over a pressure plate",
            "%s was blown up by a polite creeper", "%s fell out of bed", "%s was outsmarted by a villager",
            "%s ran into a door they forgot was closed", "%s hugged a cactus", "%s was defeated by a baby zombie riding a chicken",
            "%s didn't want to live in the same world as a goat", "%s got lost in their own house", "%s was bonked by a snowball",
            "%s ate too many cookies", "%s was struck by a very small lightning bolt", "%s was sniped by a skeleton from 200 blocks away",
            "%s was roasted by a campfire", "%s stepped on a LEGO", "%s was shot by a bee with a bow",
            "%s challenged the Ender Dragon to rock paper scissors and lost", "%s was too slow for a turtle", "%s fainted from cuteness (axolotl)",
            "%s drowned in a puddle", "%s was turned into a block of dirt", "%s pressed the wrong button", "%s was pecked by a parrot",
            "%s experienced kinetic energy (tripped)", "%s was out-danced by a piglin",
    };
    private static final String[] JOINS = {
            "Herobrine", "Notch", "jeb_", "Dinnerbone", "A_Real_Creeper", "Steve", "Alex", "Your_Mom", "Santa_Claus", "TheEnderDragon",
            "Mr_Beast_Official", "Totally_Not_A_Hacker", "Server_Owner", "Admin_Bob", "GrandmaGamer", "xX_Pro_Xx", "The_Wither",
            "Chicken_Jockey", "Sniffer_Fan_42", "TaxCollector", "AFK_Bot_9000", "Moderator_Moo", "HiddenCamera", "Your_Future_Self", "Big_Chungus",
    };
    private static final String[] ANNOUNCE = {
            "<red><bold>[Server]</bold> <white>Restarting in 10 seconds!", "<gold><bold>[Server]</bold> <white>All diamonds will be deleted tonight.",
            "<aqua><bold>[Server]</bold> <white>Gravity will be turned off at midnight.", "<green><bold>[Server]</bold> <white>%s has won the lottery!",
            "<yellow><bold>[Server]</bold> <white>The Nether is closed for cleaning.", "<light_purple><bold>[Server]</bold> <white>Today is Opposite Day.",
            "<red><bold>[Server]</bold> <white>%s has been chosen as the new server owner.", "<gold><bold>[Server]</bold> <white>Creepers are now friendly. Hug them.",
            "<aqua><bold>[Server]</bold> <white>Please stop feeding the Ender Dragon.", "<green><bold>[Server]</bold> <white>Double XP weekend starts... never.",
            "<yellow><bold>[Server]</bold> <white>Someone left the oven on in spawn.", "<red><bold>[Server]</bold> <white>Lag detected. Blaming %s.",
            "<gold><bold>[Server]</bold> <white>Free diamonds at spawn! (Just kidding.)", "<aqua><bold>[Server]</bold> <white>%s is now the official server chicken.",
            "<green><bold>[Server]</bold> <white>The moon has been moved 3 blocks to the left.", "<light_purple><bold>[Server]</bold> <white>All pigs can fly now. Look up.",
            "<red><bold>[Server]</bold> <white>Your inventory will be inspected shortly.", "<yellow><bold>[Server]</bold> <white>Dirt is now worth more than gold.",
            "<gold><bold>[Server]</bold> <white>%s owes the server 1,000 emeralds.", "<aqua><bold>[Server]</bold> <white>Swimming is now illegal on weekends.",
    };
    private static final String[][] WHISPERS = {
            {"Herobrine", "I can see you."}, {"Notch", "nice base!"}, {"Santa_Claus", "You're on the naughty list."}, {"Server_Owner", "We need to talk."},
            {"Your_Mom", "Dinner is ready!"}, {"A_Real_Creeper", "ssssss... hi"}, {"Admin_Bob", "Did you just break that?"}, {"The_Wither", "Want to be friends?"},
            {"Chicken_Jockey", "bawk"}, {"HiddenCamera", "Smile!"}, {"Your_Future_Self", "Don't open that chest."}, {"TaxCollector", "Your taxes are due."},
            {"GrandmaGamer", "You'll catch a cold out there."}, {"Moderator_Moo", "moo?"}, {"Steve", "Have you seen my sword?"}, {"Alex", "Race you to spawn!"},
            {"jeb_", "Rainbow sheep are watching."}, {"Dinnerbone", "Why is everything upside down?"}, {"AFK_Bot_9000", "beep boop"}, {"TheEnderDragon", "Come visit the End :)"},
    };
    private static final String[][] TITLES = {
            {"<red><bold>GAME OVER", "<gray>Insert coin to continue"}, {"<gold><bold>YOU WIN!", "<yellow>...nothing"}, {"<green><bold>LEVEL UP!", "<gray>Level: Potato"},
            {"<aqua><bold>Achievement Unlocked", "<white>Stood still for 3 seconds"}, {"<red><bold>LOW BATTERY", "<gray>Please plug in your Minecraft"},
            {"<yellow><bold>Look Behind You", "<gray>...just kidding"}, {"<light_purple><bold>You Are Being Watched", ""}, {"<white><bold>Loading...", "<gray>Please wait 3 years"},
            {"<dark_red><bold>Error 404", "<gray>Skill not found"}, {"<gold><bold>Congratulations!", "<white>You are the 1,000,000th visitor"},
            {"<green><bold>Free Diamonds", "<gray>Check your inventory (don't)"}, {"<aqua><bold>Wake Up", "<gray>You're dreaming"}, {"<red><bold>STOP", "<gray>Hammer time"},
            {"<blue><bold>Splash!", "<gray>Smells like fish"}, {"<white><bold>Hello", "<gray>It's me, your keyboard"}, {"<yellow><bold>Boo!", ""},
            {"<gold><bold>New Record!", "<white>Slowest player of the day"}, {"<red><bold>Uh oh", "<gray>Something smells burnt"}, {"<green><bold>Touch Grass", "<gray>Seriously"},
            {"<light_purple><bold>Plot Twist", "<gray>You were the creeper all along"}, {"<aqua><bold>Brain.exe", "<gray>has stopped working"},
            {"<white><bold>Don't Panic", "<gray>(panic a little)"}, {"<red><bold>Warning", "<gray>Too much awesome detected"}, {"<gold><bold>It's Your Birthday!", "<gray>(probably not)"},
            {"<yellow><bold>Ding!", "<gray>Your fries are ready"}, {"<green><bold>Connection Lost", "<gray>...found it"}, {"<blue><bold>Blue Screen", "<gray>Just kidding, it's a title"},
            {"<dark_green><bold>Creeper?", "<green>Aw man"}, {"<white><bold>Are You Sure?", "<gray>About what? Exactly."}, {"<red><bold>Self Destruct", "<gray>in 3... 2... nah"},
            {"<aqua><bold>Thinking...", "<gray>Still thinking..."}, {"<gold><bold>Gold Medal", "<gray>For best walking"}, {"<light_purple><bold>Magic!", "<gray>Nothing happened"},
            {"<yellow><bold>Smile", "<gray>You're on camera"}, {"<green><bold>Good Job", "<gray>at being trolled"}, {"<red><bold>Uh... Hi?", ""},
            {"<white><bold>Press Alt+F4", "<gray>for free diamonds (DON'T)"}, {"<dark_red><bold>Danger", "<gray>Cuteness overload"}, {"<aqua><bold>Ping: 99999ms", "<gray>just kidding"},
            {"<gold><bold>Main Character", "<gray>Energy detected"},
    };

    private static void chat(JaceTrolls t) {
        for (int i = 0; i < DEATHS.length; i++) {
            String msg = DEATHS[i];
            t.add("death-" + (i + 1), "Fake Death #" + (i + 1), Kind.CHAT, Material.SKELETON_SKULL, "Shows them: \"" + msg.replace("%s", "<name>") + "\"", (a, p) ->
                    Msg.raw(p, String.format(msg, p.getName())));
        }
        for (String who : JOINS) {
            t.add("join-" + slug(who), "Fake Join: " + who, Kind.CHAT, Material.PLAYER_HEAD, "Shows them \"" + who + " joined the game\", then they leave 10 seconds later", (a, p) -> {
                Msg.raw(p, "<yellow>" + who + " joined the game");
                a.later(200, () -> Msg.raw(p, "<yellow>" + who + " left the game"));
            });
        }
        for (int i = 0; i < ANNOUNCE.length; i++) {
            String msg = ANNOUNCE[i];
            t.add("announce-" + (i + 1), "Fake Announcement #" + (i + 1), Kind.CHAT, Material.BELL, "A fake server message only they see: " + strip(msg.replace("%s", "<name>")), (a, p) -> {
                Msg.raw(p, msg.contains("%s") ? String.format(msg, p.getName()) : msg);
                JaceTrolls.sound(p, Sound.BLOCK_NOTE_BLOCK_PLING, 1f);
            });
        }
        for (String[] w : WHISPERS) {
            t.add("whisper-" + slug(w[0]), "Whisper from " + w[0], Kind.CHAT, Material.PAPER, "A fake private message: \"" + w[1] + "\"", (a, p) ->
                    Msg.raw(p, "<gray><italic>" + w[0] + " whispers to you: " + w[1]));
        }
        for (int i = 0; i < TITLES.length; i++) {
            String[] tt = TITLES[i];
            t.add("title-" + (i + 1), "Big Text #" + (i + 1), Kind.CHAT, Material.NAME_TAG, "A big title on their screen: " + strip(tt[0]), (a, p) -> {
                p.showTitle(title(tt[0], tt[1]));
                a.undoAfter(100, p::resetTitle);
            });
        }
    }

    private static String strip(String mini) { return mini.replaceAll("<[^>]+>", ""); }

    // ================================================================ more movement

    private static void movement(JaceTrolls t) {
        Object[][] sizes = {{"Ant", 0.15, "BROWN_DYE"}, {"Mini", 0.4, "RABBIT_HIDE"}, {"Smol", 0.6, "COOKIE"},
                {"Big", 1.35, "BREAD"}, {"Huge", 1.7, "CAKE"}, {"Massive", 2.2, "HAY_BLOCK"}, {"Titan", 4.5, "IRON_BLOCK"}};
        for (Object[] s : sizes) {
            double v = (double) s[1];
            t.add("size-" + slug((String) s[0]), (String) s[0] + " Size", Kind.MOVE, mat((String) s[2], Material.RABBIT_FOOT), "Size " + v + "x for 20 seconds", (a, p) ->
                    attr(a, p, Attribute.SCALE, v, 400));
        }
        Object[][] speeds = {{"Turtle Walk", 0.02}, {"Power Walk", 0.2}, {"Rocket Shoes", 0.35}};
        for (Object[] s : speeds) {
            double v = (double) s[1];
            t.add("speed-" + slug((String) s[0]), (String) s[0], Kind.MOVE, Material.LEATHER_BOOTS, "Walking speed changes for 15 seconds", (a, p) ->
                    attr(a, p, Attribute.MOVEMENT_SPEED, v, 300));
        }
        Object[][] grav = {{"Space Walk", 0.005}, {"Bubble Gravity", 0.03}, {"Rock Gravity", 0.15}};
        for (Object[] s : grav) {
            double v = (double) s[1];
            t.add("gravity-" + slug((String) s[0]), (String) s[0], Kind.MOVE, Material.END_STONE, "Gravity changes for 15 seconds (no fall damage)", (a, p) -> {
                t.safeFall(p, 600);
                attr(a, p, Attribute.GRAVITY, v, 300);
            });
        }
        Object[][] jumps = {{"Tiny Hops", 0.15}, {"Frog Legs", 0.9}, {"Rocket Jump", 2.4}};
        for (Object[] s : jumps) {
            double v = (double) s[1];
            t.add("jump-" + slug((String) s[0]), (String) s[0], Kind.MOVE, Material.SLIME_BALL, "Jumping changes for 15 seconds (no fall damage)", (a, p) -> {
                t.safeFall(p, 600);
                attr(a, p, Attribute.JUMP_STRENGTH, v, 300);
            });
        }
        Object[][] pushes = {{"Yeet Up", 0, 1.6, 0}, {"Yeet Forward", 1, 0.6, 0}, {"Yeet Back", -1, 0.6, 0}, {"Yeet Left", 0, 0.6, -1}, {"Yeet Right", 0, 0.6, 1},
                {"Hop", 0, 0.7, 0}, {"Tumble", 0.5, 0.4, 0.5}};
        for (Object[] s : pushes) {
            double f = ((Number) s[1]).doubleValue(), up = ((Number) s[2]).doubleValue(), side = ((Number) s[3]).doubleValue();
            t.add("push-" + slug((String) s[0]), (String) s[0], Kind.MOVE, Material.PISTON, "A push (no fall damage)", (a, p) -> {
                t.safeFall(p, 200);
                Vector dir = p.getLocation().getDirection().setY(0);
                if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
                dir.normalize();
                Vector right = new Vector(-dir.getZ(), 0, dir.getX());
                p.setVelocity(dir.multiply(f * 1.5).add(right.multiply(side * 1.5)).setY(up));
            });
        }
        Object[][] spins = {{"Slow Spin", 4, 30, 25}, {"Fast Spin", 2, 40, 60}, {"Head Shake", 3, 20, 0}, {"Nod Nod", 3, 20, -1}};
        for (Object[] s : spins) {
            int period = (int) s[1], times = (int) s[2], deg = (int) s[3];
            t.add("spin-" + slug((String) s[0]), (String) s[0], Kind.MOVE, Material.COMPASS, "Turns their head for a few seconds", (a, p) ->
                    a.repeat(period, times, n -> {
                        Location l = p.getLocation();
                        if (deg > 0) p.setRotation(l.getYaw() + deg, l.getPitch());
                        else if (deg == 0) p.setRotation(l.getYaw() + (n % 2 == 0 ? 40 : -40), l.getPitch());
                        else p.setRotation(l.getYaw(), n % 2 == 0 ? 40 : -40);
                    }));
        }
        t.add("bunny", "Bunny Hops", Kind.MOVE, Material.RABBIT_FOOT, "Hop, hop, hop for 10 seconds", (a, p) -> {
            t.safeFall(p, 400);
            a.repeat(15, 13, n -> { if (p.isOnGround()) p.setVelocity(p.getVelocity().setY(0.5)); });
        });
        t.add("earthquake", "Earthquake", Kind.MOVE, Material.COBBLESTONE, "The ground shakes them around for 5 seconds", (a, p) -> {
            JaceTrolls.sound(p, Sound.ENTITY_RAVAGER_ROAR, 0.5f);
            a.repeat(4, 25, n -> p.setVelocity(p.getVelocity().add(new Vector(R.nextDouble(-0.25, 0.25), 0.1, R.nextDouble(-0.25, 0.25)))));
        });
    }

    private static Material mat(String name, Material fallback) {
        Material m = Material.matchMaterial(name);
        return m == null || m.isAir() ? fallback : m;
    }
}
