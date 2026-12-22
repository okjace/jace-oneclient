package com.jace.worlds;

import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.Screen;
import com.jace.core.Screen.Look;
import com.jace.core.Settings;
import com.jace.core.data.PlayerData;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.entity.Ageable;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.Mob;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * Store perks for the lobby: particle trails, a pet that follows you, your name color, and lobby fly (/cosmetics).
 * Which ones you can use comes from permissions the store ranks give:
 * jaceworlds.trail.vip / .mvp / .jaceplus, jaceworlds.pet, jaceranks.namecolor, jaceworlds.lobby.fly.
 */
public final class Cosmetics implements Listener {
    /** tier = the rank that unlocks it (vip, mvp or jaceplus); higher ranks get everything below them too. */
    public record Trail(String id, String name, Material icon, Particle particle, String tier) { }
    public record Pet(String id, String name, Material icon, EntityType type, boolean baby) { }

    public static final List<Trail> TRAILS = List.of(
            new Trail("hearts", "Hearts", Material.RED_DYE, Particle.HEART, "vip"),
            new Trail("flames", "Flames", Material.BLAZE_POWDER, Particle.FLAME, "mvp"),
            new Trail("notes", "Music Notes", Material.NOTE_BLOCK, Particle.NOTE, "mvp"),
            new Trail("sparkles", "Sparkles", Material.EMERALD, Particle.HAPPY_VILLAGER, "mvp"),
            new Trail("soul", "Soul Flames", Material.SOUL_TORCH, Particle.SOUL_FIRE_FLAME, "jaceplus"),
            new Trail("stars", "Stars", Material.END_ROD, Particle.END_ROD, "jaceplus"),
            new Trail("petals", "Cherry Petals", Material.PINK_PETALS, Particle.CHERRY_LEAVES, "jaceplus"),
            new Trail("magic", "Magic", Material.ENCHANTED_BOOK, Particle.ENCHANT, "jaceplus"));

    public static final List<Pet> PETS = List.of(
            new Pet("cat", "Cat", Material.STRING, EntityType.CAT, true),
            new Pet("fox", "Fox", Material.SWEET_BERRIES, EntityType.FOX, true),
            new Pet("frog", "Frog", Material.SLIME_BALL, EntityType.FROG, false),
            new Pet("rabbit", "Bunny", Material.CARROT, EntityType.RABBIT, true),
            new Pet("allay", "Allay", Material.AMETHYST_SHARD, EntityType.ALLAY, false));

    /** Name color id -> how it looks in the picker. */
    private static final List<String[]> COLORS = List.of(
            new String[]{"white", "WHITE_WOOL"}, new String[]{"yellow", "YELLOW_WOOL"}, new String[]{"gold", "ORANGE_WOOL"},
            new String[]{"red", "RED_WOOL"}, new String[]{"light_purple", "PINK_WOOL"}, new String[]{"aqua", "LIGHT_BLUE_WOOL"},
            new String[]{"green", "LIME_WOOL"}, new String[]{"blue", "BLUE_WOOL"}, new String[]{"dark_aqua", "CYAN_WOOL"},
            new String[]{"dark_green", "GREEN_WOOL"}, new String[]{"dark_purple", "PURPLE_WOOL"}, new String[]{"gray", "GRAY_WOOL"});

    private final JaceWorlds plugin;
    private final NamespacedKey petKey;
    private final Map<UUID, Entity> pets = new HashMap<>();
    private final Map<UUID, Location> lastSpot = new HashMap<>();

    Cosmetics(JaceWorlds plugin) {
        this.plugin = plugin;
        this.petKey = new NamespacedKey(plugin, "pet");
        Settings.add("lobby_fly", "Lobby", Material.FEATHER, "Lobby fly", "Fly around the lobby instead of double jumping (VIP)", "off", "on")
                .perm("jaceworlds.lobby.fly");
        var pm = Bukkit.getPluginManager();
        for (String node : List.of("jaceworlds.lobby.fly", "jaceworlds.trail.vip", "jaceworlds.trail.mvp", "jaceworlds.trail.jaceplus", "jaceworlds.pet"))
            JaceCore.addPermission(pm, node);
        // Pets left over from a crash or restart.
        for (var w : Bukkit.getWorlds()) for (Entity e : w.getEntities()) if (e.getPersistentDataContainer().has(petKey)) e.remove();
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 40L, 2L);
    }

    void shutdown() {
        for (Entity e : pets.values()) e.remove();
        pets.clear();
    }

    // ---------------------------------------------------------------- what you have

    static boolean has(Player p, Trail t) {
        return switch (t.tier()) {
            case "vip" -> p.hasPermission("jaceworlds.trail.vip") || p.hasPermission("jaceworlds.trail.mvp") || p.hasPermission("jaceworlds.trail.jaceplus");
            case "mvp" -> p.hasPermission("jaceworlds.trail.mvp") || p.hasPermission("jaceworlds.trail.jaceplus");
            default -> p.hasPermission("jaceworlds.trail.jaceplus");
        };
    }

    private static String tierName(String tier) {
        return switch (tier) { case "vip" -> "VIP"; case "mvp" -> "MVP"; default -> "Jace+"; };
    }

    private static PlayerData data(Player p) { return JaceCore.get().data().get(p); }

    private static Trail trailOf(Player p) {
        String id = data(p).settings.get("trail");
        for (Trail t : TRAILS) if (t.id().equals(id) && has(p, t)) return t;
        return null;
    }

    private static Pet petOf(Player p) {
        if (!p.hasPermission("jaceworlds.pet")) return null;
        String id = data(p).settings.get("pet");
        for (Pet t : PETS) if (t.id().equals(id)) return t;
        return null;
    }

    private static void choose(Player p, String key, String value) {
        PlayerData d = data(p);
        if (value == null) d.settings.remove(key); else d.settings.put(key, value);
        d.changed();
    }

    // ---------------------------------------------------------------- trails and pets in the lobby

    private void tick() {
        for (Player p : Bukkit.getOnlinePlayers()) {
            boolean here = plugin.lobby().in(p) && !Hooks.staff.vanished(p) && p.getGameMode() != org.bukkit.GameMode.SPECTATOR;
            Trail t = here ? trailOf(p) : null;
            if (t != null) {
                Location now = p.getLocation();
                Location before = lastSpot.put(p.getUniqueId(), now);
                boolean moved = before != null && before.getWorld() == now.getWorld() && before.distanceSquared(now) > 0.0025;
                if (moved) {
                    Location at = now.clone().add(0, 0.15, 0);
                    if (t.particle() == Particle.NOTE) p.getWorld().spawnParticle(t.particle(), at, 1, 0.2, 0.05, 0.2, 1);
                    else p.getWorld().spawnParticle(t.particle(), at, 2, 0.2, 0.05, 0.2, 0.01);
                }
            } else lastSpot.remove(p.getUniqueId());
            Pet want = here ? petOf(p) : null;
            followPet(p, want);
        }
    }

    private void followPet(Player p, Pet want) {
        Entity have = pets.get(p.getUniqueId());
        if (want == null) {
            if (have != null) { have.remove(); pets.remove(p.getUniqueId()); }
            return;
        }
        if (have != null && (!have.isValid() || have.getType() != want.type() || have.getWorld() != p.getWorld())) {
            have.remove();
            have = null;
        }
        if (have == null) {
            Location at = p.getLocation().clone().add(p.getLocation().getDirection().setY(0).normalize().multiply(-1.5));
            have = p.getWorld().spawnEntity(at, want.type(), org.bukkit.event.entity.CreatureSpawnEvent.SpawnReason.CUSTOM, e -> {
                e.getPersistentDataContainer().set(petKey, PersistentDataType.STRING, p.getUniqueId().toString());
                e.setPersistent(false);
                e.setInvulnerable(true);
                e.setSilent(true);
                e.customName(Msg.parse("<gray><n>'s " + want.name(), Msg.p("n", p.getName())));
                e.setCustomNameVisible(false);
                if (e instanceof Ageable a && want.baby()) { a.setBaby(); a.setAgeLock(true); }
                if (e instanceof org.bukkit.entity.LivingEntity le) {
                    le.setCollidable(false);
                    le.setRemoveWhenFarAway(false);
                    le.setCanPickupItems(false);
                }
            });
            pets.put(p.getUniqueId(), have);
            return;
        }
        double dist = have.getLocation().distanceSquared(p.getLocation());
        if (dist > 12 * 12 || (p.isFlying() && dist > 5 * 5)) {
            have.teleport(p.getLocation().clone().add(p.getLocation().getDirection().setY(0).normalize().multiply(-1.5)));
        } else if (have instanceof Mob m && dist > 2.5 * 2.5 && Bukkit.getCurrentTick() % 10 == 0) {
            m.getPathfinder().moveTo(p.getLocation(), 1.3);
        }
    }

    private boolean isPet(Entity e) { return e.getPersistentDataContainer().has(petKey); }

    @EventHandler(ignoreCancelled = true)
    public void onPetHurt(EntityDamageEvent e) { if (isPet(e.getEntity())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPetTarget(EntityTargetEvent e) { if (isPet(e.getEntity())) e.setCancelled(true); }

    @EventHandler(ignoreCancelled = true)
    public void onPetClick(PlayerInteractEntityEvent e) { if (isPet(e.getRightClicked())) e.setCancelled(true); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        Entity pet = pets.remove(e.getPlayer().getUniqueId());
        if (pet != null) pet.remove();
        lastSpot.remove(e.getPlayer().getUniqueId());
    }

    @EventHandler
    public void onWorld(PlayerChangedWorldEvent e) {
        Entity pet = pets.remove(e.getPlayer().getUniqueId());
        if (pet != null) pet.remove();
    }

    // ---------------------------------------------------------------- menus (/cosmetics)

    private static String locked(String tier) { return "<red>Needs " + tierName(tier) + " <gray>(/store)"; }

    public void open(Player p) {
        boolean fly = p.hasPermission("jaceworlds.lobby.fly");
        boolean color = p.hasPermission("jaceranks.namecolor");
        boolean pet = p.hasPermission("jaceworlds.pet");
        Trail t = trailOf(p);
        Pet pt = petOf(p);
        String nc = data(p).settings.get("name_color");
        String flyNote = !fly ? "VIP" : Lobby.flyOn(p) ? "On" : "Off";
        String[][] rows = {
                {"Trails", t == null ? "None" : t.name()},
                {"Pet", !pet ? "Jace+" : pt == null ? "None" : pt.name()},
                {"Name Color", !color ? "MVP" : nc == null ? "Rank color" : nice(nc)},
                {"Lobby Fly", flyNote},
                {"Join Message", p.hasPermission("jacechat.joinmessage") ? "/jm" : "MVP"}};
        Look[] looks = {Look.NORMAL, pet ? Look.NORMAL : Look.OFF, color ? Look.NORMAL : Look.OFF,
                !fly ? Look.OFF : Lobby.flyOn(p) ? Look.ACTIVE : Look.NORMAL, p.hasPermission("jacechat.joinmessage") ? Look.NORMAL : Look.OFF};
        ItemStack[] items = {
                Menu.item(Material.BLAZE_POWDER, "<yellow>Trails", "<gray>Particles that follow you around the lobby.", "", "<white>Now: <aqua>" + rows[0][1]),
                pet ? Menu.item(Material.LEAD, "<yellow>Pet", "<gray>A pet that follows you in the lobby.", "", "<white>Now: <aqua>" + rows[1][1])
                        : Menu.item(Material.LEAD, "<gray>Pet", "<gray>A pet that follows you in the lobby.", "", locked("jaceplus")),
                color ? Menu.item(Material.LIME_DYE, "<yellow>Name Color", "<gray>Your name's color in chat and the tab list.", "", "<white>Now: <aqua>" + rows[2][1])
                        : Menu.item(Material.LIME_DYE, "<gray>Name Color", "<gray>Your name's color in chat and the tab list.", "", locked("mvp")),
                fly ? Menu.item(Material.FEATHER, "<yellow>Lobby Fly", "<gray>Fly around the lobby instead of double jumping.", "", "<white>Now: <aqua>" + rows[3][1], "<gray>Click to switch.")
                        : Menu.item(Material.FEATHER, "<gray>Lobby Fly", "<gray>Fly around the lobby instead of double jumping.", "", locked("vip")),
                p.hasPermission("jacechat.joinmessage")
                        ? Menu.item(Material.OAK_SIGN, "<yellow>Join Message", "<gray>A line everyone sees when you join.", "", "<white>Set it with <aqua>/joinmessage <text>")
                        : Menu.item(Material.OAK_SIGN, "<gray>Join Message", "<gray>A line everyone sees when you join.", "", locked("mvp"))};
        java.util.function.Consumer<org.bukkit.event.inventory.ClickType>[] clicks = new java.util.function.Consumer[]{
                c -> trails(p),
                c -> { if (pet) pets(p); else Msg.error(p, "Pets come with <white>Jace+</white>. See <white>/store</white>."); },
                c -> { if (color) colors(p); else Msg.error(p, "Name colors come with <white>MVP</white>. See <white>/store</white>."); },
                c -> {
                    if (!fly) { Msg.error(p, "Lobby fly comes with <white>VIP</white>. See <white>/store</white>."); return; }
                    Settings.set(p, "lobby_fly", Lobby.flyOn(p) ? "off" : "on");
                    if (!Lobby.flyOn(p) && p.isFlying()) p.setFlying(false);
                    open(p);
                },
                c -> {
                    p.closeInventory();
                    if (p.hasPermission("jacechat.joinmessage")) Msg.send(p, "<gray>Type <white>/joinmessage <text></white> to set it, or <white>/joinmessage off</white>.");
                    else Msg.error(p, "Join messages come with <white>MVP</white>. See <white>/store</white>.");
                }};
        int n = rows.length, size = n + 1;
        if (Menu.fancy(p)) {
            Screen sc = Screen.of(size).header("Cosmetics");
            for (int i = 0; i < n; i++) sc.row(i, 0, 8, rows[i][0], rows[i][1], looks[i]);
            sc.row(n, 0, 8, "Close", null, Look.NORMAL);
            Menu m = new Menu(size, sc);
            for (int i = 0; i < n; i++) m.area(i * 9, Menu.rect(i, 0, i, 8), items[i], clicks[i]);
            m.area(n * 9, Menu.rect(n, 0, n, 8), Menu.item(Material.BARRIER, "<gray>Close"), c -> p.closeInventory());
            m.open(p);
            return;
        }
        Menu m = new Menu(size, "<dark_gray>Cosmetics");
        for (int i = 0; i < n; i++) m.button(i * 9 + 4, items[i], clicks[i]);
        m.button(n * 9 + 4, Menu.item(Material.BARRIER, "<gray>Close"), c -> p.closeInventory());
        m.open(p);
    }

    /** A grid of choices with "None" first and Back at the bottom. */
    private void grid(Player p, String title, List<ItemStack> items, List<Look> looks, List<Runnable> picks) {
        int body = Math.max(1, (items.size() + 8) / 9), size = body + 1;
        Menu m;
        if (Menu.fancy(p)) {
            Screen sc = Screen.of(size).header(title);
            for (int i = 0; i < items.size(); i++) sc.tile(i / 9, i % 9, looks.get(i));
            sc.row(body, 0, 8, "Back", null, Look.NORMAL);
            m = new Menu(size, sc);
            m.area(body * 9, Menu.rect(body, 0, body, 8), Menu.item(Material.ARROW, "<gray>Back"), c -> open(p));
        } else {
            m = new Menu(size, "<dark_gray>" + title);
            m.button(body * 9, Menu.item(Material.ARROW, "<gray>Back"), c -> open(p));
        }
        for (int i = 0; i < items.size(); i++) {
            Runnable r = picks.get(i);
            m.button(i, items.get(i), c -> r.run());
        }
        m.open(p);
    }

    private void trails(Player p) {
        Trail now = trailOf(p);
        List<ItemStack> items = new java.util.ArrayList<>();
        List<Look> looks = new java.util.ArrayList<>();
        List<Runnable> picks = new java.util.ArrayList<>();
        items.add(Menu.item(Material.BARRIER, now == null ? "<green>No Trail <gray>(on)" : "<white>No Trail", "<gray>Turn your trail off."));
        looks.add(now == null ? Look.ACTIVE : Look.NORMAL);
        picks.add(() -> { choose(p, "trail", null); trails(p); });
        for (Trail t : TRAILS) {
            boolean mine = has(p, t), on = now == t;
            items.add(mine ? Menu.item(t.icon(), (on ? "<green>" : "<yellow>") + t.name() + (on ? " <gray>(on)" : ""), "<gray>" + tierName(t.tier()) + " trail", "", on ? "<gray>Click to turn off." : "<gray>Click to use it.")
                    : Menu.item(t.icon(), "<gray>" + t.name(), locked(t.tier())));
            looks.add(on ? Look.ACTIVE : mine ? Look.NORMAL : Look.OFF);
            picks.add(() -> {
                if (!mine) { Msg.error(p, "The " + t.name() + " trail comes with <white>" + tierName(t.tier()) + "</white>. See <white>/store</white>."); return; }
                choose(p, "trail", on ? null : t.id());
                p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.4f);
                trails(p);
            });
        }
        grid(p, "Trails", items, looks, picks);
    }

    private void pets(Player p) {
        Pet now = petOf(p);
        List<ItemStack> items = new java.util.ArrayList<>();
        List<Look> looks = new java.util.ArrayList<>();
        List<Runnable> picks = new java.util.ArrayList<>();
        items.add(Menu.item(Material.BARRIER, now == null ? "<green>No Pet <gray>(on)" : "<white>No Pet", "<gray>Send your pet away."));
        looks.add(now == null ? Look.ACTIVE : Look.NORMAL);
        picks.add(() -> { choose(p, "pet", null); pets(p); });
        for (Pet t : PETS) {
            boolean on = now == t;
            items.add(Menu.item(t.icon(), (on ? "<green>" : "<yellow>") + t.name() + (on ? " <gray>(out)" : ""), "<gray>Follows you around the lobby.", "", on ? "<gray>Click to send it away." : "<gray>Click to bring it out."));
            looks.add(on ? Look.ACTIVE : Look.NORMAL);
            picks.add(() -> {
                choose(p, "pet", on ? null : t.id());
                p.playSound(p.getLocation(), Sound.ENTITY_CAT_AMBIENT, 0.5f, 1.3f);
                pets(p);
            });
        }
        grid(p, "Pets", items, looks, picks);
    }

    private static String nice(String color) {
        String s = color.replace("light_purple", "pink").replace('_', ' ');
        return Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    private void colors(Player p) {
        String now = data(p).settings.get("name_color");
        List<ItemStack> items = new java.util.ArrayList<>();
        List<Look> looks = new java.util.ArrayList<>();
        List<Runnable> picks = new java.util.ArrayList<>();
        items.add(Menu.item(Material.BARRIER, now == null ? "<green>Rank Color <gray>(on)" : "<white>Rank Color", "<gray>Use your rank's color."));
        looks.add(now == null ? Look.ACTIVE : Look.NORMAL);
        picks.add(() -> { choose(p, "name_color", null); Hooks.display.refresh(p); colors(p); });
        for (String[] c : COLORS) {
            boolean on = c[0].equals(now);
            items.add(Menu.item(Material.valueOf(c[1]), "<" + c[0] + ">" + nice(c[0]) + (on ? " <gray>(on)" : ""), "<gray>Click to use this color."));
            looks.add(on ? Look.ACTIVE : Look.NORMAL);
            picks.add(() -> { choose(p, "name_color", c[0]); Hooks.display.refresh(p); colors(p); });
        }
        grid(p, "Name Color", items, looks, picks);
    }
}
