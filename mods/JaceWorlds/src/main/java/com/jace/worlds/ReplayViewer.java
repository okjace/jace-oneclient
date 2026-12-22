package com.jace.worlds;

import com.jace.core.Msg;
import io.papermc.paper.datacomponent.item.ResolvableProfile;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Mannequin;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.profile.PlayerTextures;

/** One player watching one replay, in their own copy of the map. */
final class ReplayViewer implements Listener {
    private sealed interface Ev permits Pos, Gone, Swing, Hurt, Gear, Blk, Note {}
    private record Pos(int actor, double x, double y, double z, float yaw, float pitch, boolean sneak) implements Ev {}
    private record Gone(int actor) implements Ev {}
    private record Swing(int actor) implements Ev {}
    private record Hurt(int actor) implements Ev {}
    private record Gear(int actor, String[] items) implements Ev {}
    private record Blk(int x, int y, int z, String now, String before) implements Ev {}
    private record Note(String mm) implements Ev {}

    private final Replays replays;
    final Player viewer;
    private final Replays.Info info;
    final World world;
    private final GameMap map;
    /** Events by frame. */
    private final List<List<Ev>> frames = new ArrayList<>();
    private final Map<Integer, Mannequin> shown = new HashMap<>();
    private final Map<Integer, String[]> gear = new HashMap<>();
    private final NamespacedKey key;
    private BossBar bar;
    private double at;        // frame we're at (can be between frames)
    private int applied = -1; // last frame whose events are applied
    private double speed = 1;
    private boolean paused;
    private boolean stopped;

    ReplayViewer(Replays replays, Player viewer, Replays.Info info, byte[] body, World world, GameMap map) {
        this.replays = replays;
        this.viewer = viewer;
        this.info = info;
        this.world = world;
        this.map = map;
        this.key = new NamespacedKey(replays.plugin, "replay");
        for (int i = 0; i <= info.frames(); i++) frames.add(new ArrayList<>());
        try {
            decode(body);
        } catch (IOException e) {
            replays.plugin.getLogger().warning("A replay was cut short: " + e.getMessage());
        }
    }

    private void decode(byte[] body) throws IOException {
        DataInputStream in = new DataInputStream(new ByteArrayInputStream(body));
        int frame = 0;
        while (in.available() > 0) {
            int t = in.readByte();
            Ev ev;
            switch (t) {
                case 0 -> { frame = Math.max(0, Math.min(info.frames(), in.readInt())); continue; }
                case 1 -> ev = new Pos(in.readShort(), in.readFloat(), in.readFloat(), in.readFloat(), in.readByte() * 360f / 256f, in.readByte() * 360f / 256f, in.readByte() == 1);
                case 2 -> ev = new Gone(in.readShort());
                case 3 -> ev = new Swing(in.readShort());
                case 4 -> ev = new Hurt(in.readShort());
                case 5 -> {
                    int a = in.readShort();
                    String[] items = new String[5];
                    for (int i = 0; i < 5; i++) items[i] = in.readUTF();
                    ev = new Gear(a, items);
                }
                case 6 -> ev = new Blk(in.readInt(), in.readInt(), in.readInt(), in.readUTF(), in.readUTF());
                case 7 -> ev = new Note(in.readUTF());
                case 9 -> { return; }
                default -> throw new IOException("unknown event " + t);
            }
            frames.get(frame).add(ev);
        }
    }

    // ---------------------------------------------------------------- starting and stopping

    void begin() {
        Bukkit.getPluginManager().registerEvents(this, replays.plugin);
        bar = BossBar.bossBar(Msg.parse("<gray>Replay"), 0f, BossBar.Color.PURPLE, BossBar.Overlay.PROGRESS);
        replays.plugin.send(viewer, spawnIn()).thenAccept(ok -> {
            if (!ok || !viewer.isOnline()) { stop(); return; }
            viewer.setGameMode(GameMode.ADVENTURE);
            viewer.setAllowFlight(true);
            viewer.setFlying(true);
            viewer.setInvulnerable(true);
            controls();
            viewer.showBossBar(bar);
            Msg.send(viewer, "<light_purple><bold>Replay</bold></light_purple> <gray>" + info.game() + " on <white>" + info.mapName() + "</white>"
                    + (info.winner().isEmpty() ? "" : " · " + info.winner()) + ". <gray>Use your hotbar to pause, skip and change speed. /replay leave to stop.");
        });
    }

    private Location spawnIn() {
        double[] s = map.spawn;
        return new Location(world, s[0], s[1], s[2], (float) s[3], (float) s[4]);
    }

    void stop() {
        if (stopped) return;
        stopped = true;
        HandlerList.unregisterAll(this);
        for (Mannequin m : shown.values()) m.remove();
        shown.clear();
        if (bar != null && viewer.isOnline()) viewer.hideBossBar(bar);
        if (viewer.isOnline()) { viewer.setInvulnerable(false); if (viewer.getGameMode() != GameMode.CREATIVE) { viewer.setFlying(false); viewer.setAllowFlight(false); } }
        replays.ended(this);
        Bukkit.getScheduler().runTaskLater(replays.plugin, () -> replays.plugin.maps().removeCopy(world), 20L);
    }

    // ---------------------------------------------------------------- playing

    void tick() {
        if (stopped) return;
        if (!viewer.isOnline() || !viewer.getWorld().equals(world)) { if (applied >= 0) stop(); return; }
        if (!paused) {
            at = Math.min(info.frames(), at + speed / Replays.EVERY);
            forwardTo((int) at, true);
            if (at >= info.frames()) {
                paused = true;
                Msg.send(viewer, "<light_purple>That's the end of the replay.</light_purple> <gray>Rewind with the red button, or leave with the door.");
                controls();
            }
        }
        if (Bukkit.getCurrentTick() % 10 == 0) bar();
    }

    private void bar() {
        if (bar == null) return;
        bar.name(Msg.parse("<light_purple>Replay</light_purple> <gray>" + info.game() + " on <white>" + info.mapName() + "</white> · "
                + time((int) at) + " / " + time(info.frames()) + " · " + (paused ? "<yellow>paused" : "<white>" + nice(speed) + "x")));
        bar.progress((float) Math.max(0, Math.min(1, at / Math.max(1, info.frames()))));
    }

    private static String time(int frame) {
        int s = frame * Replays.EVERY / 20;
        return (s / 60) + ":" + String.format("%02d", s % 60);
    }

    private static String nice(double d) { return d == Math.floor(d) ? Integer.toString((int) d) : Double.toString(d); }

    private void forwardTo(int frame, boolean live) {
        while (applied < frame) {
            applied++;
            for (Ev ev : frames.get(applied)) apply(ev, live);
        }
    }

    /** Jumps to a frame: forward plays events quickly; back undoes blocks and puts everyone where they were. */
    private void seek(int frame) {
        frame = Math.max(0, Math.min(info.frames(), frame));
        if (frame >= applied) {
            forwardTo(frame, false);
        } else {
            for (int f = applied; f > frame; f--) {
                List<Ev> evs = frames.get(f);
                for (int i = evs.size() - 1; i >= 0; i--) if (evs.get(i) instanceof Blk b) setBlock(b.x(), b.y(), b.z(), b.before());
            }
            // Where everyone was at that moment.
            Map<Integer, Ev> lastPos = new HashMap<>();
            Map<Integer, Gear> lastGear = new HashMap<>();
            for (int f = 0; f <= frame; f++) for (Ev ev : frames.get(f)) {
                if (ev instanceof Pos p) lastPos.put(p.actor(), p);
                else if (ev instanceof Gone g) lastPos.put(g.actor(), g);
                else if (ev instanceof Gear g) lastGear.put(g.actor(), g);
            }
            for (var e : new ArrayList<>(shown.entrySet())) if (!(lastPos.get(e.getKey()) instanceof Pos)) { e.getValue().remove(); shown.remove(e.getKey()); }
            for (Ev ev : lastPos.values()) apply(ev, false);
            for (Gear g : lastGear.values()) { gear.remove(g.actor()); apply(g, false); }
            applied = frame;
        }
        at = frame;
        bar();
    }

    private void apply(Ev ev, boolean live) {
        switch (ev) {
            case Pos p -> {
                Mannequin m = shown.get(p.actor());
                Location to = new Location(world, p.x(), p.y(), p.z(), p.yaw(), p.pitch());
                if (m == null || !m.isValid()) {
                    m = spawn(p.actor(), to);
                    shown.put(p.actor(), m);
                    String[] g = gear.get(p.actor());
                    if (g != null) dress(m, g);
                } else {
                    m.teleport(to);
                }
                m.setBodyYaw(p.yaw());
                m.setSneaking(p.sneak());
            }
            case Gone g -> {
                Mannequin m = shown.remove(g.actor());
                if (m != null) m.remove();
            }
            case Swing s -> { if (live) { Mannequin m = shown.get(s.actor()); if (m != null) m.swingMainHand(); } }
            case Hurt h -> {
                if (!live) return;
                Mannequin m = shown.get(h.actor());
                if (m != null) { m.playHurtAnimation(0); world.playSound(m.getLocation(), Sound.ENTITY_PLAYER_HURT, 0.6f, 1f); }
            }
            case Gear g -> {
                gear.put(g.actor(), g.items());
                Mannequin m = shown.get(g.actor());
                if (m != null) dress(m, g.items());
            }
            case Blk b -> setBlock(b.x(), b.y(), b.z(), b.now());
            case Note n -> { if (live) Msg.raw(viewer, "<dark_gray>[<light_purple>Replay</light_purple>]</dark_gray> " + n.mm()); }
        }
    }

    private void setBlock(int x, int y, int z, String data) {
        try {
            BlockData d = Bukkit.createBlockData(data);
            world.getBlockAt(x, y, z).setBlockData(d, false);
        } catch (IllegalArgumentException ignored) { }
    }

    private Mannequin spawn(int actor, Location at) {
        Replays.Actor a = actor < info.actors().size() ? info.actors().get(actor) : new Replays.Actor("?", null, true);
        return world.spawn(at, Mannequin.class, m -> {
            if (a.player() != null) {
                m.setProfile(ResolvableProfile.resolvableProfile().uuid(a.player()).name(a.name()).build());
            } else {
                boolean slim = Math.floorMod(a.name().hashCode(), 2) == 1;
                String[] skins = {"steve", "alex", "ari", "efe", "kai", "makena", "noor", "sunny", "zuri"};
                String skin = skins[Math.floorMod(a.name().hashCode(), skins.length)];
                m.setProfile(ResolvableProfile.resolvableProfile()
                        .skinPatch(sp -> sp.body(Key.key("minecraft", "entity/player/" + (slim ? "slim/" : "wide/") + skin))
                                .model(slim ? PlayerTextures.SkinModel.SLIM : PlayerTextures.SkinModel.CLASSIC))
                        .build());
            }
            m.setDescription(null);
            m.customName(Msg.parse("<white>" + a.name() + (a.bot() ? " <dark_gray>[bot]" : "")));
            m.setCustomNameVisible(true);
            m.setImmovable(true);
            m.setGravity(false);
            m.setCollidable(false);
            m.setInvulnerable(true);
            m.setSilent(true);
            m.setPersistent(false);
            m.getPersistentDataContainer().set(key, PersistentDataType.STRING, "actor");
        });
    }

    private static void dress(Mannequin m, String[] items) {
        EntityEquipment eq = m.getEquipment();
        eq.setItemInMainHand(stack(items[0]));
        eq.setHelmet(stack(items[1]));
        eq.setChestplate(stack(items[2]));
        eq.setLeggings(stack(items[3]));
        eq.setBoots(stack(items[4]));
    }

    private static ItemStack stack(String s) {
        if (s == null || s.isEmpty()) return null;
        String[] parts = s.split("#");
        Material mat = Material.matchMaterial(parts[0]);
        if (mat == null || !mat.isItem()) return null;
        ItemStack it = new ItemStack(mat);
        if (parts.length > 1) {
            try {
                Color c = Color.fromRGB(Integer.parseInt(parts[1], 16) & 0xFFFFFF);
                it.editMeta(meta -> { if (meta instanceof LeatherArmorMeta lm) lm.setColor(c); });
            } catch (NumberFormatException ignored) { }
        }
        return it;
    }

    // ---------------------------------------------------------------- controls

    private void controls() {
        if (!viewer.isOnline()) return;
        var inv = viewer.getInventory();
        inv.clear();
        inv.setItem(0, tool(Material.RED_DYE, "<red><bold>Back 10 seconds", "back"));
        inv.setItem(1, tool(Material.SOUL_TORCH, "<gray><bold>Slower", "slower"));
        inv.setItem(3, paused ? tool(Material.LIME_DYE, "<green><bold>Play", "play") : tool(Material.GRAY_DYE, "<yellow><bold>Pause", "play"));
        inv.setItem(4, tool(Material.COMPASS, "<aqua><bold>Go to a player", "goto"));
        inv.setItem(5, tool(Material.TORCH, "<white><bold>Faster", "faster"));
        inv.setItem(6, tool(Material.LIME_DYE, "<green><bold>Forward 10 seconds", "forward"));
        inv.setItem(8, tool(Material.OAK_DOOR, "<white><bold>Leave the replay", "leave"));
    }

    private ItemStack tool(Material m, String name, String id) {
        ItemStack it = Menu.item(m, name + " <gray>(right-click)");
        it.editMeta(meta -> meta.getPersistentDataContainer().set(key, PersistentDataType.STRING, id));
        return it;
    }

    @EventHandler
    public void onUse(PlayerInteractEvent e) {
        if (!e.getPlayer().equals(viewer) || e.getAction() == Action.PHYSICAL || e.getItem() == null || !e.getItem().hasItemMeta()) return;
        String id = e.getItem().getItemMeta().getPersistentDataContainer().get(key, PersistentDataType.STRING);
        if (id == null) return;
        e.setCancelled(true);
        int ten = 20 * 10 / Replays.EVERY;
        switch (id) {
            case "back" -> seek((int) at - ten);
            case "forward" -> seek((int) at + ten);
            case "slower" -> speed = Math.max(0.25, speed / 2);
            case "faster" -> speed = Math.min(8, speed * 2);
            case "play" -> {
                if (paused && at >= info.frames()) seek(0);
                paused = !paused;
                controls();
            }
            case "goto" -> players();
            case "leave" -> replays.plugin.toLobby(viewer);
            default -> { }
        }
        viewer.playSound(viewer.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.2f);
        bar();
    }

    private void players() {
        Menu m = new Menu(3, "<dark_gray>Go to...").plain();
        int slot = 0;
        for (var e : shown.entrySet()) {
            if (slot >= 27) break;
            Replays.Actor a = e.getKey() < info.actors().size() ? info.actors().get(e.getKey()) : null;
            Mannequin man = e.getValue();
            m.button(slot++, Menu.item(a != null && a.bot() ? Material.ZOMBIE_HEAD : Material.PLAYER_HEAD, "<white>" + (a == null ? "?" : a.name())), c -> {
                viewer.closeInventory();
                if (man.isValid()) viewer.teleport(man.getLocation().add(0, 1.5, 0));
            });
        }
        if (slot == 0) m.button(13, Menu.item(Material.GLASS_PANE, "<gray>Nobody is in the game right now"), null);
        m.open(viewer);
    }

    @EventHandler
    public void onDrop(PlayerDropItemEvent e) { if (e.getPlayer().equals(viewer)) e.setCancelled(true); }

    @EventHandler
    public void onPlace(BlockPlaceEvent e) { if (e.getBlock().getWorld().equals(world)) e.setCancelled(true); }

    @EventHandler
    public void onBreak(BlockBreakEvent e) { if (e.getBlock().getWorld().equals(world)) e.setCancelled(true); }

    @EventHandler
    public void onHurt(EntityDamageEvent e) { if (e.getEntity().getWorld().equals(world)) e.setCancelled(true); }

    @EventHandler
    public void onLeave(PlayerChangedWorldEvent e) { if (e.getPlayer().equals(viewer) && e.getFrom().equals(world)) stop(); }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) { if (e.getPlayer().equals(viewer)) stop(); }
}
