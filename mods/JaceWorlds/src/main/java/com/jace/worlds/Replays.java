package com.jace.worlds;

import com.jace.core.Msg;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.logging.Level;
import java.util.zip.GZIPInputStream;
import java.util.zip.GZIPOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockBurnEvent;
import org.bukkit.event.block.BlockExplodeEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.player.PlayerAnimationEvent;
import org.bukkit.inventory.EntityEquipment;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.LeatherArmorMeta;

/**
 * Game replays. Each round of a game (Bedwars, Skywars, Duels...) is recorded: where every player and bot was,
 * what they held and wore, hits, blocks placed and broken, and the game's messages. /replay lists recent rounds;
 * watching one opens a fresh copy of the map where look-alikes play the round back, with play/pause, speed and
 * skip buttons. Saved in plugins/JaceWorlds/replays (the newest 50 are kept).
 */
public final class Replays implements Listener {
    static final int KEEP = 50;
    static final int EVERY = 2;   // game ticks between frames
    private static Replays instance;
    final JaceWorlds plugin;
    private final Map<World, Recording> recording = new HashMap<>();
    final Map<UUID, ReplayViewer> watching = new HashMap<>();

    Replays(JaceWorlds plugin) {
        this.plugin = plugin;
        instance = this;
        Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 1L, 1L);
    }

    File folder() { return new File(plugin.getDataFolder(), "replays"); }

    // ---------------------------------------------------------------- the API games use

    /** Starts recording a round. Players and bots in the world are recorded by themselves. */
    public static void start(String gameName, GameMap map, World world) {
        if (instance == null || world == null || map == null) return;
        if (!instance.plugin.getConfig().getBoolean("replays.enabled", true)) return;
        instance.recording.put(world, new Recording(gameName, map, world));
    }

    /** Ends recording a round and saves it. winner = a short line like "Red won" (or null). */
    public static void finish(World world, String winner) {
        if (instance == null || world == null) return;
        Recording r = instance.recording.remove(world);
        if (r != null) instance.save(r, winner);
    }

    /** A message from the game to show while watching (kills, beds, winners). MiniMessage. */
    public static void note(World world, String mm) {
        Recording r = instance == null || world == null ? null : instance.recording.get(world);
        if (r != null) r.note(mm);
    }

    /** A block the game changed itself (not by a player placing or breaking it): call right after changing it. */
    public static void changed(Block b, BlockData before) {
        Recording r = instance == null || b == null ? null : instance.recording.get(b.getWorld());
        if (r != null) r.block(b, before, b.getBlockData());
    }

    /** Is someone watching a replay in this world? */
    public static boolean isReplayWorld(World w) {
        if (instance == null) return false;
        for (ReplayViewer v : instance.watching.values()) if (v.world != null && v.world.equals(w)) return true;
        return false;
    }

    // ---------------------------------------------------------------- recording

    private int ticks;

    private void tick() {
        ticks++;
        if (ticks % EVERY == 0) for (Recording r : new ArrayList<>(recording.values())) {
            if (r.world.getPlayers().isEmpty() && Bots.all().stream().noneMatch(b -> b.body().getWorld().equals(r.world))) {
                if (++r.empty > 20 * 30 / EVERY) finish(r.world, null);   // everyone left and nobody finished it
                continue;
            }
            r.empty = 0;
            r.frame();
        }
        for (ReplayViewer v : new ArrayList<>(watching.values())) v.tick();
    }

    static final class Recording {
        final String game;
        final GameMap map;
        final World world;
        final long started = System.currentTimeMillis();
        final ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        final DataOutputStream out = new DataOutputStream(bytes);
        final Map<Object, Integer> ids = new HashMap<>();
        final List<Actor> actors = new ArrayList<>();
        final Map<Integer, float[]> last = new HashMap<>();
        final Map<Integer, String[]> gear = new HashMap<>();
        final java.util.Set<String> players = new java.util.LinkedHashSet<>();
        int frame, empty;
        boolean wroteFrame;

        Recording(String game, GameMap map, World world) {
            this.game = game;
            this.map = map;
            this.world = world;
        }

        private void stamp() {
            if (wroteFrame) return;
            wroteFrame = true;
            try { out.writeByte(0); out.writeInt(frame); } catch (IOException ignored) { }
        }

        int actor(Object key, Actor a) {
            Integer id = ids.get(key);
            if (id != null) return id;
            id = actors.size();
            actors.add(a);
            ids.put(key, id);
            return id;
        }

        void frame() {
            wroteFrame = false;
            java.util.Set<Integer> seen = new java.util.HashSet<>();
            for (Player p : world.getPlayers()) {
                if (p.getGameMode() == GameMode.SPECTATOR || p.isDead() || p.isInvisible()) continue;
                int id = actor(p.getUniqueId(), new Actor(p.getName(), p.getUniqueId(), false));
                players.add(p.getName());
                seen.add(id);
                pos(id, p, p.isSneaking());
                gear(id, p.getEquipment());
            }
            for (Bots.Bot b : Bots.all()) {
                LivingEntity body = b.body();
                if (!body.getWorld().equals(world) || b.gameMode() == GameMode.SPECTATOR) continue;
                int id = actor(b, new Actor(b.name(), null, true));
                seen.add(id);
                pos(id, body, false);
                Entity looks = b.looks();
                gear(id, looks instanceof LivingEntity le ? le.getEquipment() : body.getEquipment());
            }
            for (Integer id : new ArrayList<>(last.keySet())) {
                if (seen.contains(id)) continue;
                last.remove(id);
                stamp();
                try { out.writeByte(2); out.writeShort(id); } catch (IOException ignored) { }
            }
            frame++;
        }

        private void pos(int id, Entity e, boolean sneak) {
            Location l = e.getLocation();
            float[] was = last.get(id);
            float[] now = {(float) l.getX(), (float) l.getY(), (float) l.getZ(), l.getYaw(), l.getPitch(), sneak ? 1 : 0};
            if (was != null && Math.abs(was[0] - now[0]) < 0.01 && Math.abs(was[1] - now[1]) < 0.01 && Math.abs(was[2] - now[2]) < 0.01
                    && Math.abs(was[3] - now[3]) < 1 && Math.abs(was[4] - now[4]) < 1 && was[5] == now[5]) return;
            last.put(id, now);
            stamp();
            try {
                out.writeByte(1);
                out.writeShort(id);
                out.writeFloat(now[0]); out.writeFloat(now[1]); out.writeFloat(now[2]);
                out.writeByte((int) (now[3] / 360f * 256f));
                out.writeByte((int) (now[4] / 360f * 256f));
                out.writeByte(sneak ? 1 : 0);
            } catch (IOException ignored) { }
        }

        private void gear(int id, EntityEquipment eq) {
            if (eq == null) return;
            String[] now = {item(eq.getItemInMainHand()), item(eq.getHelmet()), item(eq.getChestplate()), item(eq.getLeggings()), item(eq.getBoots())};
            String[] was = gear.get(id);
            if (was != null && Arrays.equals(was, now)) return;
            gear.put(id, now);
            stamp();
            try {
                out.writeByte(5);
                out.writeShort(id);
                for (String s : now) out.writeUTF(s);
            } catch (IOException ignored) { }
        }

        /** "IRON_SWORD" or "LEATHER_HELMET#ff0000" (dyed), "" for nothing. */
        private static String item(ItemStack it) {
            if (it == null || it.getType().isAir()) return "";
            if (it.getItemMeta() instanceof LeatherArmorMeta lm) return it.getType().name() + "#" + Integer.toHexString(lm.getColor().asRGB());
            return it.getType().name();
        }

        void swing(Object key) {
            Integer id = ids.get(key);
            if (id == null) return;
            stamp();
            try { out.writeByte(3); out.writeShort(id); } catch (IOException ignored) { }
        }

        void hurt(Object key) {
            Integer id = ids.get(key);
            if (id == null) return;
            stamp();
            try { out.writeByte(4); out.writeShort(id); } catch (IOException ignored) { }
        }

        void block(Block b, BlockData before, BlockData after) {
            stamp();
            try {
                out.writeByte(6);
                out.writeInt(b.getX()); out.writeInt(b.getY()); out.writeInt(b.getZ());
                out.writeUTF(after.getAsString());
                out.writeUTF(before.getAsString());
            } catch (IOException ignored) { }
        }

        void note(String mm) {
            stamp();
            try { out.writeByte(7); out.writeUTF(mm.length() > 400 ? mm.substring(0, 400) : mm); } catch (IOException ignored) { }
        }
    }

    record Actor(String name, UUID player, boolean bot) {}

    // Events in recorded worlds.

    private Recording rec(World w) { return recording.get(w); }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Recording r = rec(e.getBlock().getWorld());
        if (r != null) r.block(e.getBlock(), e.getBlockReplacedState().getBlockData(), e.getBlock().getBlockData());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Recording r = rec(e.getBlock().getWorld());
        if (r == null) return;
        r.block(e.getBlock(), e.getBlock().getBlockData(), Material.AIR.createBlockData());
        // The other half of a bed or door goes too.
        if (e.getBlock().getBlockData() instanceof org.bukkit.block.data.type.Bed bed) {
            Block other = e.getBlock().getRelative(bed.getPart() == org.bukkit.block.data.type.Bed.Part.HEAD ? bed.getFacing().getOppositeFace() : bed.getFacing());
            if (other.getBlockData() instanceof org.bukkit.block.data.type.Bed) r.block(other, other.getBlockData(), Material.AIR.createBlockData());
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onExplode(EntityExplodeEvent e) {
        Recording r = rec(e.getLocation().getWorld());
        if (r != null) for (Block b : e.blockList()) r.block(b, b.getBlockData(), Material.AIR.createBlockData());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBlockExplode(BlockExplodeEvent e) {
        Recording r = rec(e.getBlock().getWorld());
        if (r != null) for (Block b : e.blockList()) r.block(b, b.getBlockData(), Material.AIR.createBlockData());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBurn(BlockBurnEvent e) {
        Recording r = rec(e.getBlock().getWorld());
        if (r != null) r.block(e.getBlock(), e.getBlock().getBlockData(), Material.AIR.createBlockData());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onSwing(PlayerAnimationEvent e) {
        Recording r = rec(e.getPlayer().getWorld());
        if (r != null) r.swing(e.getPlayer().getUniqueId());
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onHurt(EntityDamageEvent e) {
        Recording r = rec(e.getEntity().getWorld());
        if (r == null) return;
        if (e.getEntity() instanceof Player p) { r.hurt(p.getUniqueId()); return; }
        Bots.Bot b = Bots.of(e.getEntity());
        if (b != null) r.hurt(b);
    }

    // ---------------------------------------------------------------- saving and listing

    private void save(Recording r, String winner) {
        if (r.frame < 20 * 10 / EVERY) return;   // under 10 seconds: nothing worth watching
        try {
            r.out.writeByte(9);
            r.out.flush();
        } catch (IOException ignored) { }
        byte[] body = r.bytes.toByteArray();
        Info info = new Info(Long.toString(r.started, 36), r.game, r.map.id, r.map.name, r.started, r.frame, winner == null ? "" : winner,
                String.join(", ", r.players), r.actors);
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            File dir = folder();
            dir.mkdirs();
            File f = new File(dir, info.id + ".jreplay");
            try (DataOutputStream o = new DataOutputStream(new GZIPOutputStream(Files.newOutputStream(f.toPath())))) {
                o.writeUTF("JREPLAY1");
                info.write(o);
                o.writeInt(body.length);
                o.write(body);
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Couldn't save a replay", e);
                return;
            }
            File[] all = dir.listFiles((d, n) -> n.endsWith(".jreplay"));
            if (all != null && all.length > KEEP) {
                Arrays.sort(all, Comparator.comparingLong(File::lastModified));
                for (int i = 0; i < all.length - KEEP; i++) all[i].delete();
            }
            plugin.getLogger().info("Saved a replay of " + info.game + " on " + info.mapName + " (" + info.seconds() + "s): " + f.getName());
        });
    }

    /** What a replay is, without its frames. */
    record Info(String id, String game, String mapId, String mapName, long started, int frames, String winner, String players, List<Actor> actors) {
        int seconds() { return frames * EVERY / 20; }

        void write(DataOutputStream o) throws IOException {
            o.writeUTF(id); o.writeUTF(game); o.writeUTF(mapId); o.writeUTF(mapName); o.writeLong(started); o.writeInt(frames);
            o.writeUTF(winner); o.writeUTF(players);
            o.writeShort(actors.size());
            for (Actor a : actors) {
                o.writeUTF(a.name());
                o.writeBoolean(a.bot());
                o.writeUTF(a.player() == null ? "" : a.player().toString());
            }
        }

        static Info read(DataInputStream in) throws IOException {
            String id = in.readUTF(), game = in.readUTF(), mapId = in.readUTF(), mapName = in.readUTF();
            long started = in.readLong();
            int frames = in.readInt();
            String winner = in.readUTF(), players = in.readUTF();
            int n = in.readShort();
            List<Actor> actors = new ArrayList<>();
            for (int i = 0; i < n; i++) {
                String name = in.readUTF();
                boolean bot = in.readBoolean();
                String u = in.readUTF();
                actors.add(new Actor(name, u.isEmpty() ? null : UUID.fromString(u), bot));
            }
            return new Info(id, game, mapId, mapName, started, frames, winner, players, actors);
        }
    }

    /** Opens a replay file: its info and its frames. */
    static Object[] load(File f) throws IOException {
        try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(f.toPath())))) {
            if (!in.readUTF().equals("JREPLAY1")) throw new IOException("not a replay");
            Info info = Info.read(in);
            byte[] body = new byte[in.readInt()];
            in.readFully(body);
            return new Object[] {info, body};
        }
    }

    /** Recent replays, newest first (just their info). */
    List<Info> list() {
        File[] all = folder().listFiles((d, n) -> n.endsWith(".jreplay"));
        if (all == null) return List.of();
        Arrays.sort(all, Comparator.comparingLong(File::lastModified).reversed());
        List<Info> out = new ArrayList<>();
        for (File f : all) {
            try (DataInputStream in = new DataInputStream(new GZIPInputStream(Files.newInputStream(f.toPath())))) {
                if (in.readUTF().equals("JREPLAY1")) out.add(Info.read(in));
            } catch (IOException ignored) { }
        }
        return out;
    }

    // ---------------------------------------------------------------- /replay

    com.jace.core.commands.JCmd command() {
        return com.jace.core.commands.JCmd.of("replay", "Watch a replay of a recent game").aliases("replays").usage("/replay [id|leave]").perm(null).players()
                .run((s, a) -> {
                    Player p = (Player) s;
                    if (a.length > 0 && (a[0].equalsIgnoreCase("leave") || a[0].equalsIgnoreCase("stop"))) {
                        ReplayViewer v = watching.get(p.getUniqueId());
                        if (v == null) Msg.error(p, "You're not watching a replay."); else plugin.toLobby(p);
                        return;
                    }
                    if (a.length > 0) {
                        for (Info i : list()) if (i.id.equalsIgnoreCase(a[0])) { watch(p, i); return; }
                        Msg.error(p, "No replay called " + a[0] + ". /replay shows them all.");
                        return;
                    }
                    menu(p, 0);
                }).complete((s, a) -> a.length == 1 ? List.of("leave") : List.of());
    }

    void menu(Player p, int page) {
        List<Info> all = list();
        boolean staff = p.hasPermission("jaceworlds.admin");
        // Your own games first, then everyone's.
        List<Info> mine = new ArrayList<>(), others = new ArrayList<>();
        for (Info i : all) {
            boolean in = Arrays.stream(i.players.split(", ")).anyMatch(n -> n.equalsIgnoreCase(p.getName()));
            if (in) mine.add(i); else others.add(i);
        }
        List<Info> show = new ArrayList<>(mine);
        show.addAll(others);
        int per = 45, pages = Math.max(1, (show.size() + per - 1) / per);
        int pg = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>Replays" + (pages > 1 ? " (" + (pg + 1) + "/" + pages + ")" : ""));
        java.text.SimpleDateFormat when = new java.text.SimpleDateFormat("MMM d, h:mm a");
        for (int i = 0; i < Math.min(per, show.size() - pg * per); i++) {
            Info r = show.get(pg * per + i);
            Game g = plugin.games().stream().filter(x -> x.name().equalsIgnoreCase(r.game) || x.id().equalsIgnoreCase(r.game)).findFirst().orElse(null);
            boolean yours = mine.contains(r);
            m.button(i, Menu.item(g == null ? Material.CLOCK : g.icon(), (yours ? "<gold>" : "<white>") + r.game + " on " + r.mapName,
                    "<gray>" + when.format(new java.util.Date(r.started)) + " · " + (r.seconds() / 60) + "m " + (r.seconds() % 60) + "s",
                    r.winner.isEmpty() ? "<gray>No winner" : "<gray>" + r.winner,
                    "<gray>Players: <white>" + (r.players.length() > 60 ? r.players.substring(0, 57) + "..." : r.players.isEmpty() ? "bots only" : r.players),
                    yours ? "<gold>You played in this one" : "",
                    "", "<yellow>Click to watch"), c -> watch(p, r));
        }
        if (show.isEmpty()) m.button(22, Menu.item(Material.GLASS_PANE, "<gray>No replays yet", "<gray>Every game you play is recorded:", "<gray>come back after a round."), null);
        m.button(45, Menu.item(Material.ARROW, "<gray>Back"), c -> Menus.selector(p));
        if (pg > 0) m.button(48, Menu.item(Material.PAPER, "<gray>Previous page"), c -> menu(p, pg - 1));
        if (pg < pages - 1) m.button(50, Menu.item(Material.PAPER, "<gray>Next page"), c -> menu(p, pg + 1));
        if (staff) m.button(53, Menu.item(Material.BOOK, "<gray>" + all.size() + " replays saved", "<gray>The newest " + KEEP + " are kept."), null);
        m.open(p);
    }

    void watch(Player p, Info info) {
        p.closeInventory();
        GameMap map = plugin.maps().get(info.mapId);
        if (map == null) { Msg.error(p, "The map " + info.mapName + " was deleted, so this replay can't be shown."); return; }
        ReplayViewer old = watching.get(p.getUniqueId());
        if (old != null) old.stop();
        File f = new File(folder(), info.id + ".jreplay");
        Msg.send(p, "<gray>Opening the replay...");
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            Object[] loaded;
            try { loaded = load(f); } catch (IOException e) {
                Bukkit.getScheduler().runTask(plugin, () -> Msg.error(p, "That replay couldn't be opened."));
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> {
                if (!p.isOnline()) return;
                World w = plugin.maps().copyForGame(map, "rp_" + map.id + "_" + Long.toString(System.nanoTime() % 100000, 36));
                if (w == null) { Msg.error(p, "Couldn't open the map for the replay."); return; }
                ReplayViewer v = new ReplayViewer(this, p, (Info) loaded[0], (byte[]) loaded[1], w, map);
                watching.put(p.getUniqueId(), v);
                v.begin();
            });
        });
    }

    /** Called when a viewer leaves the replay's world or the server. */
    void ended(ReplayViewer v) {
        watching.remove(v.viewer.getUniqueId());
    }
}
