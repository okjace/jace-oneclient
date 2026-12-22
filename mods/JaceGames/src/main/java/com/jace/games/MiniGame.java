package com.jace.games;

import com.jace.core.Msg;
import com.jace.worlds.BotLevel;
import com.jace.worlds.Game;
import com.jace.worlds.GameFlow;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.Menu;
import com.jace.worlds.OwnTeleport;
import com.jace.worlds.PlayMode;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.entity.Projectile;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityCombustEvent;
import org.bukkit.event.entity.EntityDamageByEntityEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityDeathEvent;
import org.bukkit.event.entity.EntityTargetEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.CraftItemEvent;
import org.bukkit.event.player.PlayerChangedWorldEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/**
 * The shared part of every Jace minigame: the game menu (modes, bots, maps), rounds on map copies, the game's own
 * command, stats, the lobby leaderboard, Map Maker setup tools and all the usual event rules.
 */
public abstract class MiniGame implements Game, OwnTeleport, Listener {
    protected final JaceGames plugin;
    private final Map<String, Round> rounds = new HashMap<>();
    private int counter;

    protected MiniGame(JaceGames plugin) {
        this.plugin = plugin;
    }

    // ---------------------------------------------------------------- what each game fills in

    /** One line: what you have to do (shown at the start). */
    public abstract String goal();
    /** A new round on a fresh copy of the map. */
    protected abstract Round newRound(GameMap map, World world, PlayMode mode);
    /** /<game> makemap: builds a ready-to-play map. args are what came after "makemap". */
    protected abstract GameMap generate(String name, String[] args, UUID author, String authorName);
    /** Default name for a generated map. */
    protected abstract String defaultMapName(String[] args);
    /** The command for this game, e.g. "skywars". */
    public String command() { return id(); }
    public List<String> aliases() { return List.of(); }
    @Override
    public String beatHow() {
        return hasBots() ? "win a game on it (Test play starts one against Easy bots)" : "stay alive for 30 seconds in a solo test game";
    }

    @Override
    public void test(Player p, GameMap map) {
        if (!problems(map).isEmpty()) { Msg.error(p, "Finish setting it up first: " + String.join(" ", problems(map))); return; }
        PlayMode mode = modes().isEmpty() ? null : modes().get(0);
        if (hasBots()) { play(p, map, mode, BotLevel.EASY); return; }
        Round current = roundOf(p);
        if (current != null) current.remove(p);
        Round r = newRound(map, mode);
        if (r == null) { Msg.error(p, "Couldn't set up a test round."); return; }
        r.join(p);
        r.startSoloTest();
    }

    /** Fewest spawn points a map needs. */
    protected int minSpawns() { return 2; }
    /** What bots hold. */
    public Material botWeapon() { return Material.IRON_SWORD; }
    /** Stat names shown with /<game> stats (wins, games, kills, deaths by default). */
    protected List<String> statKinds() { return List.of("wins", "games", "kills", "deaths"); }
    /** Extra Map Maker tools (besides spawn points). */
    protected List<Tool> extraTools() { return List.of(); }

    /** A Map Maker tool: right-click a block to set a point (one, or many with sneak-right-click to remove). */
    public record Tool(String key, Material icon, String name, String help, boolean many) { }

    // ---------------------------------------------------------------- Game

    @Override public boolean usesMaps() { return true; }

    @Override
    public int playing() {
        int n = 0;
        for (Round r : rounds.values()) n += r.size();
        return n;
    }

    @Override
    public int playing(PlayMode mode) {
        int n = 0;
        for (Round r : rounds.values()) if (same(r.mode, mode)) n += r.size();
        return n;
    }

    @Override
    public String status() {
        int n = playing();
        return n == 0 ? "" : "<green>" + n + " playing";
    }

    @Override
    public List<String> mapInfo(GameMap map) {
        List<String> l = new ArrayList<>();
        l.add("<gray>" + map.data().getStringList("spawns").size() + " spawn points");
        if (map.data().isString("theme")) l.add("<gray>Theme: <white>" + map.data().getString("theme"));
        for (Round r : rounds.values()) {
            if (r.map.id().equals(map.id()) && r.joinable()) { l.add("<green>" + r.size() + "/" + r.maxPlayers() + " waiting - join now!"); break; }
        }
        return l;
    }

    @Override
    public List<String> problems(GameMap map) {
        List<String> p = new ArrayList<>();
        int n = map.data().getStringList("spawns").size();
        if (n < minSpawns()) p.add("Set at least " + minSpawns() + " spawn points (Spawn tool). It has " + n + ".");
        for (Tool t : extraTools()) {
            if (!t.many() && !map.data().isString(t.key())) p.add("Set the " + t.name() + " (" + t.name() + " tool).");
        }
        return p;
    }

    @Override
    public void play(Player p, GameMap map) {
        play(p, map, modes().isEmpty() ? null : modes().get(0), BotLevel.NONE);
    }

    @Override
    public void play(Player p, GameMap map, PlayMode mode, BotLevel bots) {
        if (mode == null && !modes().isEmpty()) mode = modes().get(0);
        if (!problems(map).isEmpty()) { Msg.error(p, "That map isn't ready: " + String.join(" ", problems(map))); return; }
        if (!fits(map, mode)) { Msg.error(p, "That map doesn't work for " + (mode == null ? "that" : mode.name()) + "."); return; }
        Round current = roundOf(p);
        if (current != null) current.remove(p);
        boolean withBots = bots != null && bots != BotLevel.NONE && hasBots();
        Round r = null;
        if (!withBots) {
            for (Round x : rounds.values()) {
                if (x.map.id().equals(map.id()) && same(x.mode, mode) && x.joinable() && x.combatFits(p) && (r == null || x.size() > r.size())) r = x;
            }
        }
        if (r == null) r = newRound(map, mode);
        if (r == null) { Msg.error(p, "Couldn't set up a round on that map. Tell staff!"); return; }
        if (withBots) r.startWithBotsWhenReady(bots);
        Msg.send(p, "<green>Joining " + name() + (mode == null ? "" : " <white>" + mode.name() + "</white>") + " on <white><n></white>"
                + (withBots ? " with " + bots.nice() + " bots" : "") + "...", Msg.p("n", map.name()));
        r.join(p);
    }

    @Override
    public GameMap quickPick(List<GameMap> maps) {
        return quickPick(maps, modes().isEmpty() ? null : modes().get(0), BotLevel.NONE);
    }

    @Override
    public GameMap quickPick(List<GameMap> maps, PlayMode mode, BotLevel bots) {
        if (bots == null || bots == BotLevel.NONE) {
            Round best = null;
            for (Round r : rounds.values()) {
                if (!r.joinable() || !same(r.mode, mode) || maps.stream().noneMatch(m -> m.id().equals(r.map.id()))) continue;
                if (best == null || r.size() > best.size()) best = r;
            }
            if (best != null) return best.map;
        }
        List<GameMap> ok = maps.stream().filter(m -> problems(m).isEmpty() && fits(m, mode)).toList();
        return ok.isEmpty() ? null : ok.get(ThreadLocalRandom.current().nextInt(ok.size()));
    }

    @Override
    public List<String> stats(Player p) {
        UUID id = p.getUniqueId();
        int games = plugin.stats().get(id, id(), "games");
        if (games == 0) return List.of();
        List<String> out = new ArrayList<>();
        for (String k : statKinds()) {
            int v = plugin.stats().get(id, id(), k);
            String line = "<gray>" + k.substring(0, 1).toUpperCase(Locale.ROOT) + k.substring(1) + ": <white>" + v;
            if (k.equals("wins")) line += " <dark_gray>(" + Math.round(100.0 * v / games) + "%)";
            out.add(line);
        }
        return out;
    }

    @Override
    public java.util.Map<UUID, Integer> wins() {
        java.util.Map<UUID, Integer> out = new java.util.HashMap<>();
        for (var e : plugin.stats().top(id(), "wins", Integer.MAX_VALUE)) out.put(e.id(), e.value());
        return out;
    }

    public List<String> leaderboard() {
        List<String> out = new ArrayList<>();
        out.add("<gold><bold>" + name().toUpperCase(Locale.ROOT) + "</bold> <gray>Top Wins");
        var top = plugin.stats().top(id(), "wins", 10);
        String[] medal = {"<gold>", "<white>", "<#cd7f32>"};
        for (int i = 0; i < top.size(); i++) out.add((i < 3 ? medal[i] : "<gray>") + (i + 1) + ". <white>" + top.get(i).name() + " <dark_gray>- <yellow>" + top.get(i).value());
        if (top.isEmpty()) out.add("<gray>No wins yet. Be the first!");
        return out;
    }

    private static boolean same(PlayMode a, PlayMode b) {
        return a == null ? b == null : b != null && a.id().equals(b.id());
    }

    // ---------------------------------------------------------------- rounds

    Round newRound(GameMap map, PlayMode mode) {
        World w = JaceWorlds.get().maps().copyForGame(map, id() + "_" + map.id() + "_" + (++counter));
        if (w == null) return null;
        Round r = newRound(map, w, mode);
        rounds.put(w.getName(), r);
        return r;
    }

    @Override
    public boolean joinWith(Player member, Player leader) {
        Round r = roundOf(leader);
        if (r == null) return false;
        Round current = roundOf(member);
        if (current == r) return true;
        if (current != null) current.remove(member);
        return r.joinFollowing(member);
    }

    public Round roundOf(Player p) {
        for (Round r : rounds.values()) if (r.has(p)) return r;
        return null;
    }

    public Round roundIn(World w) {
        return w == null ? null : rounds.get(w.getName());
    }

    private Round here(Player p) {
        Round r = roundIn(p.getWorld());
        return r != null && r.has(p) ? r : null;
    }

    public List<Round> rounds() { return new ArrayList<>(rounds.values()); }
    void forget(Round r) { rounds.values().remove(r); }
    void closeAll() { for (Round r : rounds()) r.close(); }

    void syncBots() {
        for (Round r : rounds.values()) for (FightBot b : r.bots) b.sync();
    }

    // ---------------------------------------------------------------- the game's own command

    /** /<game> [play|maps|leave|stats|top|makemap|start|stop] */
    void command(CommandSender s, String[] a) {
        String sub = a.length == 0 ? "" : a[0].toLowerCase(Locale.ROOT);
        Player p = s instanceof Player pl ? pl : null;
        switch (sub) {
            case "", "menu", "maps" -> { if (p != null) GameFlow.open(p, this); else Msg.error(s, "Players only."); }
            case "play", "join", "quick", "qp" -> { if (p != null) JaceWorlds.get().quickPlay(p, this); }
            case "leave" -> { if (p != null) JaceWorlds.get().toLobby(p); }
            case "stats" -> {
                Player who = a.length > 1 ? org.bukkit.Bukkit.getPlayerExact(a[1]) : p;
                if (who == null) { Msg.error(s, "Usage: /" + command() + " stats [online player]"); return; }
                List<String> lines = stats(who);
                Msg.send(s, "<gold><bold>" + name() + " stats</bold> <gray>for <white><n>", Msg.p("n", who.getName()));
                if (lines.isEmpty()) Msg.raw(s, "<gray>No games yet.");
                for (String l : lines) Msg.raw(s, l);
            }
            case "top" -> { for (String l : leaderboard()) Msg.raw(s, l); }
            case "makemap" -> {
                if (!s.hasPermission("jacegames.admin")) { Msg.error(s, "You can't do that."); return; }
                String[] rest = java.util.Arrays.copyOfRange(a, 1, a.length);
                Msg.send(s, "<gray>Building a " + name() + " map... (this can lag for a second)");
                GameMap m = generate(defaultMapName(rest), rest, p != null ? p.getUniqueId() : new UUID(0, 0), p != null ? p.getName() : "Jace Server");
                if (m == null) { Msg.error(s, "Couldn't build the map."); return; }
                List<String> problems = problems(m);
                if (!problems.isEmpty()) { Msg.error(s, "Built " + m.id() + " but it isn't ready: " + String.join(" ", problems)); return; }
                m.setPublished(true);
                boolean verify = p == null || p.hasPermission("jaceworlds.verify");
                if (verify) m.setVerified(true);
                Msg.ok(s, "Made <white>" + m.name() + "</white> (" + m.id() + "), published" + (verify ? " and Jace Verified" : "") + ". Change it with /map edit " + m.id() + ".");
            }
            case "botmatch" -> {
                if (!s.hasPermission("jacegames.admin")) { Msg.error(s, "You can't do that."); return; }
                GameMap m = a.length > 1 ? JaceWorlds.get().maps().get(a[1]) : null;
                if (m == null || !m.game().equals(id()) || !problems(m).isEmpty()) { Msg.error(s, "Usage: /" + command() + " botmatch <map id> [easy|normal|hard] [mode]"); return; }
                BotLevel lv = BotLevel.NORMAL;
                if (a.length > 2) try { lv = BotLevel.valueOf(a[2].toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException ignore) { }
                PlayMode mode = modes().isEmpty() ? null : modes().get(0);
                if (a.length > 3) for (PlayMode x : modes()) if (x.id().equalsIgnoreCase(a[3])) mode = x;
                Round r = newRound(m, mode);
                if (r == null) { Msg.error(s, "Couldn't copy that map."); return; }
                r.startWithBots(lv);
                Msg.ok(s, "Bots-only round on " + m.name() + " in world " + r.world.getName() + ".");
            }
            case "roundinfo" -> {
                if (!s.hasPermission("jacegames.admin")) { Msg.error(s, "You can't do that."); return; }
                for (Round r : rounds()) {
                    Msg.raw(s, "<gold>" + r.world.getName() + " <gray>" + r.phase() + " t=" + r.seconds() + "s alive=" + r.aliveCount());
                    for (FightBot b : r.bots) {
                        String where = b.alive() ? String.format(Locale.ROOT, "%.1f,%.1f,%.1f hp=%.0f", b.body.getX(), b.body.getY(), b.body.getZ(), b.body.getHealth()) : "dead";
                        Msg.raw(s, "<gray> - " + b.name + " team=" + b.team + " out=" + b.out + " score=" + b.score + " " + where + " " + b.debug());
                    }
                }
            }
            case "start", "stop" -> {
                if (!s.hasPermission("jacegames.admin")) { Msg.error(s, "You can't do that."); return; }
                Round r = p == null ? null : roundIn(p.getWorld());
                if (r == null) { Msg.error(s, "Use it inside a " + name() + " round."); return; }
                if (sub.equals("start")) r.forceStart(); else r.close();
                Msg.ok(s, sub.equals("start") ? "Starting." : "Stopped the round.");
            }
            default -> Msg.send(s, "<gray>/" + command() + " <white>[play|leave|stats|top]</white> · or just <white>/" + command() + "</white> for the menu");
        }
    }

    List<String> complete(CommandSender s, String[] a) {
        if (a.length == 1) {
            List<String> l = new ArrayList<>(List.of("play", "leave", "stats", "top"));
            if (s.hasPermission("jacegames.admin")) l.addAll(List.of("makemap", "start", "stop"));
            return l;
        }
        return List.of();
    }

    // ---------------------------------------------------------------- tagged items

    public ItemStack tag(ItemStack it, String id) {
        it.editMeta(m -> m.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, id));
        return it;
    }

    public String itemId(ItemStack it) {
        if (it == null || !it.hasItemMeta()) return null;
        return it.getItemMeta().getPersistentDataContainer().get(plugin.key(), PersistentDataType.STRING);
    }

    // ---------------------------------------------------------------- Map Maker setup tools

    @Override
    public void startEditing(Player p, GameMap map) {
        p.getInventory().setItem(7, tag(Menu.item(Material.BLAZE_ROD, "<gold><bold>Spawn tool",
                "<gray>Right-click a block: add a spawn point on it.", "<gray>Sneak + right-click: remove the closest one."), "tool:spawns"));
        int slot = 6;
        for (Tool t : extraTools()) {
            if (slot < 0) break;
            p.getInventory().setItem(slot--, tag(Menu.item(t.icon(), "<gold><bold>" + t.name() + " tool", t.help()), "tool:" + t.key()));
        }
        Msg.send(p, "<yellow><bold>" + name() + " setup:</bold> <gray>use the tools in your hotbar. Needs " + minSpawns() + "+ spawn points"
                + (extraTools().isEmpty() ? "." : " and the " + String.join(", ", extraTools().stream().map(Tool::name).toList()) + "."));
    }

    @Override
    public void leave(Player p) {
        for (int i = 0; i < p.getInventory().getSize(); i++) {
            String id = itemId(p.getInventory().getItem(i));
            if (id != null && id.startsWith("tool:")) p.getInventory().setItem(i, null);
        }
    }

    private boolean useTool(PlayerInteractEvent e, String id) {
        Player p = e.getPlayer();
        GameMap map = JaceWorlds.get().maps().byWorld(p.getWorld());
        if (map == null || !map.game().equals(id()) || !map.canEdit(p)) return false;
        Block b = e.getClickedBlock();
        if (b == null) return true;
        String key = id.substring(5);
        Location at = b.getLocation().add(0.5, 1, 0.5);
        at.setYaw(Math.round(p.getLocation().getYaw() / 45f) * 45f);
        if (key.equals("spawns") || extraTools().stream().anyMatch(t -> t.key().equals(key) && t.many())) {
            List<String> list = new ArrayList<>(map.data().getStringList(key));
            if (p.isSneaking()) {
                int best = -1;
                double bd = 9;
                for (int i = 0; i < list.size(); i++) {
                    Location l = Spots.parse(p.getWorld(), list.get(i));
                    if (l != null && l.distanceSquared(at) < bd) { bd = l.distanceSquared(at); best = i; }
                }
                if (best < 0) { Msg.error(p, "No point close to that block."); return true; }
                list.remove(best);
                Msg.ok(p, "Removed. " + list.size() + " left.");
            } else {
                list.add(Spots.of(at));
                Msg.ok(p, "Added point #" + list.size() + ".");
            }
            map.data().set(key, list);
        } else {
            map.data().set(key, Spots.of(at));
            Msg.ok(p, "Set.");
        }
        map.changed();   // has to be beaten again before publishing
        map.save();
        return true;
    }

    // ---------------------------------------------------------------- events

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChangedWorld(PlayerChangedWorldEvent e) {
        Round r = roundIn(e.getFrom());
        if (r != null && !com.jace.worlds.GamePause.keepSpot(r, e.getPlayer())) r.remove(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onQuit(PlayerQuitEvent e) {
        Round r = roundOf(e.getPlayer());
        if (r != null && !com.jace.worlds.GamePause.keepSpot(r, e.getPlayer())) r.remove(e.getPlayer());
    }

    static Player attacker(Entity damager) {
        if (damager instanceof Player p) return p;
        if (damager instanceof Projectile pr && pr.getShooter() instanceof Player p) return p;
        return null;
    }

    private static FightBot botOf(Round r, Entity e) {
        if (e == null) return null;
        for (FightBot b : r.bots) if (b.owns(e.getUniqueId())) return b;
        if (e instanceof Projectile pr && pr.getShooter() instanceof Entity sh) for (FightBot b : r.bots) if (b.owns(sh.getUniqueId())) return b;
        return null;
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDamage(EntityDamageEvent e) {
        Entity ent = e.getEntity();
        Round r = roundIn(ent.getWorld());
        if (r == null) return;
        if (!(ent instanceof Player p)) {
            FightBot bot = botOf(r, ent);
            if (bot == null) { if (ent.getPersistentDataContainer().has(plugin.key())) e.setCancelled(true); return; }
            if (bot.skin != null && bot.skin.equals(ent)) {
                // Hits on the skin go to the real body.
                e.setCancelled(true);
                if (e instanceof EntityDamageByEntityEvent by && bot.alive() && r.phase() == Round.Phase.PLAYING) bot.body.damage(e.getDamage(), by.getDamager());
                return;
            }
            if (r.phase() != Round.Phase.PLAYING || !r.pvp()) { e.setCancelled(true); return; }
            if (e instanceof EntityDamageByEntityEvent by) {
                Player attacker = attacker(by.getDamager());
                FightBot other = botOf(r, by.getDamager());
                if (attacker != null && (!r.playing(attacker) || (r.teams() > 0 && r.team(attacker) == bot.team))) { e.setCancelled(true); return; }
                if (other != null && r.teams() > 0 && other.team == bot.team) { e.setCancelled(true); return; }
                if (attacker != null) bot.hurtBy(attacker);
                if (other != null && other.body != null) bot.hurtBy(other.body);
            }
            return;
        }
        Round mine = here(p);
        if (mine == null) return;
        if (!mine.playing(p)) {
            e.setCancelled(true);
            if (e.getCause() == EntityDamageEvent.DamageCause.VOID) p.teleportAsync(mine.waiting);
            return;
        }
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) { e.setCancelled(true); mine.died(p); return; }
        if (e instanceof EntityDamageByEntityEvent by) {
            FightBot bot = botOf(mine, by.getDamager());
            Player attacker = attacker(by.getDamager());
            if (bot != null) {
                if (!mine.pvp() || (mine.teams() > 0 && bot.team == mine.team(p))) { e.setCancelled(true); return; }
                mine.hit(p, bot.body.getUniqueId());
            } else if (attacker != null && attacker != p) {
                if (!mine.pvp() || !mine.has(attacker) || !mine.playing(attacker) || mine.sameTeam(p, attacker)) { e.setCancelled(true); return; }
                mine.hit(p, attacker.getUniqueId());
            }
        }
        if (!mine.allowDamage(p, e)) { e.setCancelled(true); return; }
        if (e.isCancelled()) return;
        if (p.getHealth() - e.getFinalDamage() <= 0) {
            e.setCancelled(true);
            mine.died(p);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onBotHurt(EntityDamageEvent e) {
        Round r = roundIn(e.getEntity().getWorld());
        if (r == null) return;
        for (FightBot b : r.bots) if (b.body != null && b.body.equals(e.getEntity())) b.hurtAnimation();
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onBotDeath(EntityDeathEvent e) {
        Round r = roundIn(e.getEntity().getWorld());
        if (r == null) return;
        for (FightBot b : new ArrayList<>(r.bots)) {
            if (b.body == null || !b.body.equals(e.getEntity())) continue;
            e.getDrops().clear();
            e.setDroppedExp(0);
            r.botDied(b, e.getEntity().getKiller());
            return;
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBotTarget(EntityTargetEvent e) {
        Round r = roundIn(e.getEntity().getWorld());
        if (r != null && botOf(r, e.getEntity()) != null) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBotBurn(EntityCombustEvent e) {
        Round r = roundIn(e.getEntity().getWorld());
        if (r != null && botOf(r, e.getEntity()) != null && !(e instanceof org.bukkit.event.entity.EntityCombustByBlockEvent)) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onDeath(PlayerDeathEvent e) {
        Round r = here(e.getEntity());
        if (r == null) return;
        // Shouldn't happen (deaths are caught first), but never drop round items in the world.
        e.getDrops().clear();
        e.setKeepInventory(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        if (e.getTo().getBlockY() == e.getFrom().getBlockY() && e.getTo().getBlockX() == e.getFrom().getBlockX() && e.getTo().getBlockZ() == e.getFrom().getBlockZ()) return;
        Player p = e.getPlayer();
        Round r = here(p);
        if (r == null) return;
        if (e.getTo().getY() < r.voidY()) {
            if (r.playing(p)) r.died(p); else p.teleportAsync(r.waiting);
            return;
        }
        if (r.playing(p)) r.moved(p, e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p) {
            Round r = here(p);
            if (r != null && !r.hunger()) e.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Round r = here(e.getPlayer());
        if (r == null) return;
        if (!r.playing(e.getPlayer()) || !r.canPlace(e.getPlayer(), e.getBlock())) { e.setCancelled(true); return; }
        r.markPlaced(e.getBlock());
        r.onPlace(e);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Round r = here(e.getPlayer());
        if (r == null) return;
        if (!r.playing(e.getPlayer()) || !r.canBreak(e.getPlayer(), e.getBlock())) { e.setCancelled(true); return; }
        r.unmark(e.getBlock());
        r.onBreak(e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onUse(PlayerInteractEvent e) {
        Player p = e.getPlayer();
        String id = itemId(e.getItem());
        if (id != null && id.startsWith("tool:") && (e.getAction() == Action.RIGHT_CLICK_BLOCK || e.getAction() == Action.RIGHT_CLICK_AIR)) {
            if (useTool(e, id)) { e.setCancelled(true); return; }
        }
        Round r = roundIn(p.getWorld());
        if (r == null || !r.has(p)) return;
        if (e.getAction() == Action.RIGHT_CLICK_AIR || e.getAction() == Action.RIGHT_CLICK_BLOCK) {
            if ("leave".equals(id)) { e.setCancelled(true); JaceWorlds.get().toLobby(p); return; }
            if ("vsbots".equals(id)) {
                e.setCancelled(true);
                Menu m = new Menu(3, "<dark_gray>Play vs Bots");
                BotLevel[] lv = {BotLevel.EASY, BotLevel.NORMAL, BotLevel.HARD};
                Material[] icons = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD};
                for (int i = 0; i < 3; i++) {
                    BotLevel l = lv[i];
                    m.button(11 + i * 2, Menu.item(icons[i], "<green><bold>" + l.nice()), c -> { p.closeInventory(); r.startWithBots(l); });
                }
                m.open(p);
                return;
            }
        }
        if (e.getAction() == Action.PHYSICAL && r.phase() != Round.Phase.PLAYING) { e.setUseInteractedBlock(Event.Result.DENY); return; }
        if (r.playing(p)) r.onInteract(e);
    }

    @EventHandler(priority = EventPriority.HIGH)
    public void onEntityUse(PlayerInteractEntityEvent e) {
        Round r = roundIn(e.getPlayer().getWorld());
        if (r != null && e.getRightClicked().getPersistentDataContainer().has(plugin.key())) { e.setCancelled(true); return; }
        if (r != null && r.playing(e.getPlayer())) r.onInteractEntity(e);
    }

    @EventHandler
    public void onProjectile(org.bukkit.event.entity.ProjectileHitEvent e) {
        Round r = roundIn(e.getEntity().getWorld());
        if (r != null && r.phase() == Round.Phase.PLAYING) r.projectileHit(e);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        Round r = here(e.getPlayer());
        if (r != null && (!r.playing(e.getPlayer()) || !r.canDrop())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onCraft(CraftItemEvent e) {
        if (e.getWhoClicked() instanceof Player p && here(p) != null) e.setCancelled(true);
    }

    /** Living things a bot of this team may fight (used by games with custom targets). */
    protected static List<LivingEntity> none() { return List.of(); }
}
