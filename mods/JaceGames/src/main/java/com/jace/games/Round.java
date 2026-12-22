package com.jace.games;

import com.jace.core.Msg;
import com.jace.worlds.BotLevel;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import com.jace.worlds.Menu;
import com.jace.worlds.PlayMode;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.potion.PotionEffect;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;

/**
 * One round of a minigame on its own copy of a map: waiting area, countdown, playing, results.
 * Games override the hooks (onStart, onSecond, died...) and the rules (canBreak, pvp...).
 */
public abstract class Round implements com.jace.worlds.GamePause.Host {
    public enum Phase { WAITING, COUNTDOWN, PLAYING, ENDING, CLOSED }

    public final MiniGame game;
    public final GameMap map;
    public final World world;
    public final PlayMode mode;
    protected final JaceGames plugin;
    protected final Location waiting;
    protected Phase phase = Phase.WAITING;
    protected int countdown, seconds, ticks;

    protected final Set<UUID> players = new LinkedHashSet<>();
    protected final Set<UUID> alive = new LinkedHashSet<>();
    /** Team number per player (team games only). */
    protected final Map<UUID, Integer> teamOf = new HashMap<>();
    protected final Map<UUID, UUID> lastHit = new HashMap<>();
    protected final Map<UUID, Long> lastHitAt = new HashMap<>();
    protected final List<FightBot> bots = new ArrayList<>();
    protected BotLevel botLevel = BotLevel.NONE;
    private BotLevel pendingBots;
    /** A maker testing their own map alone (games without bots): survive 30 seconds to beat it. */
    protected boolean testSolo;
    protected final Scoreboard board;
    private final BukkitTask task;
    private final Set<String> placed = new HashSet<>();

    protected Round(MiniGame game, GameMap map, World world, PlayMode mode) {
        this.game = game;
        this.plugin = game.plugin;
        this.map = map;
        this.world = world;
        this.mode = mode;
        Location s = map.spawn();
        this.waiting = new Location(world, s.getX(), s.getY(), s.getZ(), s.getYaw(), s.getPitch());
        this.board = Bukkit.getScoreboardManager().getNewScoreboard();
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 5L, 5L);
        world.setGameRule(org.bukkit.GameRule.PVP, true);   // the game decides who can hit whom
        // Keep the play area loaded even when nobody is near (bots live here too).
        int cx = waiting.getBlockX() >> 4, cz = waiting.getBlockZ() >> 4;
        for (int x = -6; x <= 6; x++) for (int z = -6; z <= 6; z++) world.addPluginChunkTicket(cx + x, cz + z, plugin);
    }

    // ---------------------------------------------------------------- what the game decides

    public abstract int minPlayers();
    public abstract int maxPlayers();
    /** 0 = everyone for themselves; otherwise how many teams. */
    public int teams() { return 0; }
    /** Called when the round starts (players are already on their teams). */
    protected abstract void onStart();
    /** Every second while playing. */
    protected void onSecond() { }
    /** Every 5 game ticks while playing. */
    protected void onTick() { }
    /** Where a player starts (and respawns). */
    protected abstract Location spawnFor(Player p, int index);
    /** Gear when the round starts and on respawn. */
    protected void kit(Player p) { }
    /** True if players come back after dying (instead of being out). */
    protected boolean respawns() { return false; }
    protected int respawnSeconds() { return 3; }
    protected boolean pvp() { return true; }
    protected boolean canBreak(Player p, Block b) { return false; }
    protected boolean canPlace(Player p, Block b) { return false; }
    /** Below this height you die. */
    protected double voidY() { return waiting.getY() - 40; }
    /** Lines for the sidebar while playing (MiniMessage). */
    protected List<String> sidebarLines() { return List.of("<white>Alive: <green>" + aliveCount()); }
    /** Lines saying who won (for end messages). Default: last one standing. */
    protected int timeLimit() { return 0; }
    protected GameMode playMode() { return GameMode.ADVENTURE; }
    protected void onInteract(PlayerInteractEvent e) { }
    /** A playing player right-clicked an entity. */
    protected void onInteractEntity(org.bukkit.event.player.PlayerInteractEntityEvent e) { }
    /** A projectile (arrow, snowball, egg...) landed in this round's world while playing. */
    protected void projectileHit(org.bukkit.event.entity.ProjectileHitEvent e) { }
    protected void onBreak(BlockBreakEvent e) { }
    protected void onPlace(BlockPlaceEvent e) { }
    /** Return false to cancel this damage (e.g. no fall damage). */
    protected boolean allowDamage(Player p, org.bukkit.event.entity.EntityDamageEvent e) { return true; }
    /** A playing player moved to another block. */
    protected void moved(Player p, org.bukkit.event.player.PlayerMoveEvent e) { }
    protected boolean hunger() { return false; }
    protected boolean canDrop() { return false; }
    /** Time ran out: the game picks the winner(s). Default: nobody. */
    protected void timeUp() { end(List.of(), "Time's up!"); }

    // ---------------------------------------------------------------- lookups

    public Phase phase() { return phase; }

    // ---------------------------------------------------------------- pausing (/gamecon)

    @Override public String title() { return game.name() + " on " + map.name(); }
    @Override public World world() { return world; }
    @Override public java.util.Collection<UUID> members() { return phase == Phase.PLAYING ? new ArrayList<>(alive) : List.of(); }

    @Override
    public void setFrozen(boolean frozen) {
        for (FightBot b : bots) if (b.body != null && b.body.isValid()) b.body.setAI(!frozen);
    }

    @Override public void forfeit(Player p) { remove(p); }

    @Override
    public void abandon() {
        end(List.of(), "<red>The game was paused too long and ended.");
    }
    public boolean has(Player p) { return players.contains(p.getUniqueId()); }
    public int size() { return players.size(); }
    public boolean playing(Player p) { return phase == Phase.PLAYING && alive.contains(p.getUniqueId()); }
    public boolean joinable() { return (phase == Phase.WAITING || phase == Phase.COUNTDOWN) && players.size() < maxPlayers() && botLevel == BotLevel.NONE && pendingBots == null && !testSolo; }

    /** Starts a solo test right after the maker arrives. */
    public void startSoloTest() {
        testSolo = true;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (phase == Phase.WAITING || phase == Phase.COUNTDOWN) {
                say("<yellow>Solo test: stay alive for <white>30 seconds</white> to beat your map.");
                start();
            }
        }, 60L);
    }
    public int team(Player p) { return teamOf.getOrDefault(p.getUniqueId(), -1); }
    public List<FightBot> bots() { return bots; }
    public int seconds() { return seconds; }

    public List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players) { Player p = Bukkit.getPlayer(id); if (p != null) out.add(p); }
        return out;
    }

    public List<Player> alivePlayers() {
        List<Player> out = new ArrayList<>();
        for (UUID id : alive) { Player p = Bukkit.getPlayer(id); if (p != null && players.contains(id)) out.add(p); }
        return out;
    }

    public int aliveCount() {
        int n = alivePlayers().size();
        for (FightBot b : bots) if (!b.out) n++;
        return n;
    }

    public boolean sameTeam(Player a, Player b) {
        if (teams() == 0) return false;
        Integer x = teamOf.get(a.getUniqueId()), y = teamOf.get(b.getUniqueId());
        return x != null && x.equals(y);
    }

    public void say(String text) {
        for (Player p : online()) Msg.send(p, text);
        com.jace.worlds.Replays.note(world, text);
    }

    public String nameOf(Player p) {
        int t = team(p);
        return t < 0 ? "<white>" + p.getName() + "</white>" : "<" + TeamColor.of(t).mm + ">" + p.getName() + "</" + TeamColor.of(t).mm + ">";
    }

    // ---------------------------------------------------------------- joining and leaving

    /** PvP style of this round (fighting games): set by the first player to join. */
    public Boolean classic;

    public boolean combatFits(Player p) {
        return !game.pvp() || classic == null || classic == com.jace.worlds.Combat.classic(p);
    }

    public void join(Player p) {
        if (game.pvp() && classic == null) classic = com.jace.worlds.Combat.classic(p);
        players.add(p.getUniqueId());
        JaceWorlds.get().send(p, waiting).thenAccept(ok -> {
            if (!ok || phase == Phase.CLOSED) { players.remove(p.getUniqueId()); return; }
            reset(p);
            p.setGameMode(GameMode.ADVENTURE);
            if (game.pvp()) {
                com.jace.worlds.Combat.enter(p, classic, world);
                Msg.raw(p, "<gray>This round uses <white>" + com.jace.worlds.Combat.name(classic) + "</white>.");
            }
            p.getInventory().setItem(8, game.tag(Menu.item(Material.RED_BED, "<red><bold>Leave <gray>(right-click)"), "leave"));
            // Bots are picked in the game menu before joining, so the waiting room only has Leave.
            p.setScoreboard(board);
            say(nameOf(p) + " <gray>joined (<white>" + players.size() + "/" + maxPlayers() + "</white>).");
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
            if (pendingBots != null && !botStartQueued) {
                botStartQueued = true;
                BotLevel lv = pendingBots;
                say("<gray>Starting against <white>" + lv.nice() + "</white> bots in 5 seconds...");
                Bukkit.getScheduler().runTaskLater(plugin, () -> {
                    if (phase != Phase.WAITING && phase != Phase.COUNTDOWN) return;
                    pendingBots = null;
                    startWithBots(lv);
                }, 100L);
            }
        });
    }

    public void startWithBotsWhenReady(BotLevel lv) { pendingBots = lv; }
    private boolean botStartQueued;

    /**
     * Parties bigger than a team are split into team-sized pieces, so friends end up on opposite sides
     * instead of everyone on one team. Biggest pieces first.
     */
    static List<List<UUID>> fitTeams(List<List<UUID>> groups, int teamSize) {
        int size = Math.max(1, teamSize);
        List<List<UUID>> out = new ArrayList<>();
        for (List<UUID> g : groups) {
            for (int i = 0; i < g.size(); i += size) out.add(new ArrayList<>(g.subList(i, Math.min(g.size(), i + size))));
        }
        out.sort(java.util.Comparator.comparingInt(g -> -g.size()));
        return out;
    }

    /** Players grouped by party (each group stays on one team), groups shuffled, biggest first. */
    static List<List<UUID>> partyGroups(List<UUID> players) {
        Map<UUID, List<UUID>> groups = new java.util.LinkedHashMap<>();
        for (UUID id : players) {
            List<UUID> party = com.jace.core.Hooks.parties.partyOf(id);
            groups.computeIfAbsent(party.isEmpty() ? id : party.get(0), k -> new ArrayList<>()).add(id);
        }
        List<List<UUID>> out = new ArrayList<>(groups.values());
        Collections.shuffle(out);
        out.sort(java.util.Comparator.comparingInt(g -> -g.size()));
        return out;
    }

    /** A party member following their leader in (also into rounds waiting to start with bots). */
    public boolean joinFollowing(Player p) {
        if ((phase != Phase.WAITING && phase != Phase.COUNTDOWN) || players.size() >= maxPlayers()) return false;
        join(p);
        return true;
    }

    public void startWithBots(BotLevel lv) {
        if (phase != Phase.WAITING && phase != Phase.COUNTDOWN) return;
        botLevel = lv;
        start();
    }

    /** The player left (lobby, another world, quit). */
    public void remove(Player p) {
        UUID id = p.getUniqueId();
        if (!players.remove(id)) return;
        boolean wasAlive = alive.remove(id);
        teamOf.remove(id);
        if (p.getScoreboard() == board) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (phase == Phase.CLOSED) return;
        if (phase == Phase.PLAYING) {
            if (wasAlive) say("<white>" + p.getName() + " <gray>left the game.");
            checkWin();
        } else if (phase != Phase.ENDING) {
            say("<white>" + p.getName() + " <gray>left (<white>" + players.size() + "/" + maxPlayers() + "</white>).");
        }
        if (players.isEmpty()) close();
    }

    public static void reset(Player p) {
        p.getInventory().clear();
        p.getInventory().setArmorContents(null);
        var maxHp = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(maxHp == null ? 20 : maxHp.getValue());
        p.setFoodLevel(20);
        p.setSaturation(5);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setLevel(0);
        p.setExp(0);
        p.setAllowFlight(false);
        p.setFlying(false);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
    }

    // ---------------------------------------------------------------- the clock

    private void tick() {
        if (phase == Phase.CLOSED) return;
        if (com.jace.worlds.GamePause.paused(this)) return;   // everything waits while the game is paused
        ticks++;
        if (phase == Phase.PLAYING) {
            onTick();
            for (FightBot b : new ArrayList<>(bots)) b.tick();
        }
        if (ticks % 4 != 0) return;
        if (testSolo && phase == Phase.WAITING) return;   // the test starts by itself
        if (phase == Phase.WAITING || phase == Phase.COUNTDOWN) lobbySecond();
        else if (phase == Phase.PLAYING) {
            seconds++;
            if (testSolo && seconds >= 30) { end(alivePlayers(), "<green>Test passed! You stayed alive for 30 seconds."); sidebar(); return; }
            onSecond();
            if (timeLimit() > 0 && seconds >= timeLimit() && phase == Phase.PLAYING) timeUp();
        }
        sidebar();
    }

    private void lobbySecond() {
        int min = Math.max(1, minPlayers());
        if (phase == Phase.WAITING) {
            if (players.size() >= min) { phase = Phase.COUNTDOWN; countdown = Math.max(5, plugin.getConfig().getInt("countdown", 15)); }
            return;
        }
        if (players.size() < min) { phase = Phase.WAITING; say("<yellow>Not enough players. Waiting for more..."); return; }
        if (players.size() >= maxPlayers() && countdown > 5) countdown = 5;
        if (countdown <= 5 || countdown == 10) {
            for (Player p : online()) {
                if (com.jace.core.Settings.on(p, "countdown_titles"))
                    p.showTitle(Title.title(Msg.parse("<yellow>" + countdown), Msg.parse("<gray>Get ready!"), Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(200))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1f);
            }
        }
        if (--countdown <= 0) start();
    }

    public void forceStart() {
        if (phase == Phase.WAITING || phase == Phase.COUNTDOWN) start();
    }

    protected void start() {
        phase = Phase.PLAYING;
        if (!testSolo) com.jace.worlds.Replays.start(game.name(), map, world);
        com.jace.worlds.GamePause.register(this);
        seconds = 0;
        List<UUID> list = new ArrayList<>(players);
        Collections.shuffle(list);
        int t = teams();
        if (t > 0) {
            if (botLevel != BotLevel.NONE) for (int i = 0; i < list.size(); i++) teamOf.put(list.get(i), 0);   // people together vs bots
            else {
                // Parties stay together: bigger groups first, each into the team with the most room.
                int per = Math.max(1, (int) Math.ceil(list.size() / (double) t));
                int[] count = new int[t];
                for (List<UUID> group : fitTeams(partyGroups(list), per)) {
                    int best = 0;
                    for (int i = 1; i < t; i++) {
                        boolean fitsI = count[i] + group.size() <= per, fitsB = count[best] + group.size() <= per;
                        if ((fitsI && !fitsB) || (fitsI == fitsB && count[i] < count[best])) best = i;
                    }
                    for (UUID id : group) teamOf.put(id, best);
                    count[best] += group.size();
                }
            }
            for (int i = 0; i < t; i++) {
                var bt = board.registerNewTeam("t" + i);
                bt.color(TeamColor.of(i).color);
                bt.setAllowFriendlyFire(false);
            }
        }
        int i = 0;
        for (UUID id : list) {
            Player p = Bukkit.getPlayer(id);
            if (p == null) continue;
            alive.add(id);
            if (t > 0) { var bt = board.getTeam("t" + team(p)); if (bt != null) bt.addEntry(p.getName()); }
            if (ranked()) plugin.stats().add(p, game.id(), "games");
            spawnPlayer(p, i++);
        }
        if (botLevel != BotLevel.NONE) addBots(list.size());
        onStart();
        for (Player p : online()) {
            boolean hints = com.jace.core.Settings.on(p, "game_tips");
            p.showTitle(Title.title(Msg.parse("<green><bold>Go!"), Msg.parse(hints ? "<gray>" + game.goal() : "")));
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.5f, 1.4f);
            Msg.raw(p, "<green><bold>" + game.name() + " has started!</bold>" + (hints ? " <gray>" + game.goal() : ""));
        }
        checkWin();
    }

    /** Bots fill the empty places (other teams first). */
    protected void addBots(int people) {
        int t = teams();
        List<Integer> slots = new ArrayList<>();
        if (t == 0) for (int n = people; n < maxPlayers(); n++) slots.add(-1);
        else {
            int per = Math.max(1, maxPlayers() / t);
            for (int team = 1; team < t; team++) for (int n = 0; n < per; n++) slots.add(team);   // the other teams first
            for (int n = people; n < per; n++) slots.add(0);                                      // then free places on yours
        }
        int cap = Math.max(1, plugin.getConfig().getInt("max-bots", 12));
        for (int n = 0; n < slots.size() && n < cap; n++) {
            FightBot b = new FightBot(this, slots.get(n), botLevel, n);
            setupBot(b);
            bots.add(b);
            b.spawn(botSpawn(b, people + n));
            if (b.team >= 0) { var bt = board.getTeam("t" + b.team); if (bt != null && b.skin != null) bt.addEntry(b.skin.getUniqueId().toString()); }
        }
    }

    protected Location botSpawn(FightBot b, int index) {
        return spawnFor(null, index);
    }

    /** Stats only count in real rounds with 2+ people (no bots). */
    public boolean ranked() {
        return botLevel == BotLevel.NONE && !testSolo;
    }

    protected void spawnPlayer(Player p, int index) {
        reset(p);
        Location at = spawnFor(p, index);
        p.teleportAsync(at == null ? waiting : at).thenRun(() -> {
            p.setGameMode(playMode());
            p.setFallDistance(0);
        });
        kit(p);
    }

    // ---------------------------------------------------------------- fighting and dying

    public void hit(Player victim, UUID attacker) {
        lastHit.put(victim.getUniqueId(), attacker);
        lastHitAt.put(victim.getUniqueId(), System.currentTimeMillis());
    }

    /** Who last hit this player in the past 15 seconds (a player or bot name in MiniMessage), or null. */
    protected String killerOf(Player p) {
        UUID k = lastHit.remove(p.getUniqueId());
        Long at = lastHitAt.remove(p.getUniqueId());
        if (k == null || at == null || System.currentTimeMillis() - at > 15_000) return null;
        Player kp = Bukkit.getPlayer(k);
        if (kp != null && has(kp)) {
            if (ranked()) plugin.stats().add(kp, game.id(), "kills");
            kp.playSound(kp.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
            onKill(kp, p);
            return nameOf(kp);
        }
        for (FightBot b : bots) if (b.owns(k)) return b.display();
        return null;
    }

    /** A player got a kill. */
    protected void onKill(Player killer, Player victim) { }

    /** A player died (or fell into the void). */
    public void died(Player p) {
        if (!playing(p)) { p.teleportAsync(waiting); return; }
        String by = killerOf(p);
        boolean fell = p.getLocation().getY() < voidY();
        if (ranked()) plugin.stats().add(p, game.id(), "deaths");
        if (respawns()) {
            say(nameOf(p) + (by != null ? " <gray>was killed by " + by : fell ? " <gray>fell" : " <gray>died") + "<gray>.");
            reset(p);
            p.setGameMode(GameMode.SPECTATOR);
            p.teleportAsync(p.getLocation().getY() < voidY() ? waiting : p.getLocation().add(0, 3, 0));
            int wait = respawnSeconds();
            p.showTitle(Title.title(Msg.parse("<red>You died!"), Msg.parse("<yellow>Back in " + wait + "...")));
            UUID id = p.getUniqueId();
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (phase == Phase.PLAYING && p.isOnline() && players.contains(id) && alive.contains(id)) spawnPlayer(p, 0);
            }, 20L * wait);
            return;
        }
        eliminate(p, by != null ? " <gray>was killed by " + by : fell ? " <gray>fell" : " <gray>died");
    }

    /** Out of the round: watches as a spectator. */
    public void eliminate(Player p, String how) {
        if (!alive.remove(p.getUniqueId())) return;
        say(nameOf(p) + how + "<gray>. <dark_gray>(" + aliveCount() + " left)");
        reset(p);
        p.setGameMode(GameMode.SPECTATOR);
        if (p.getLocation().getY() < voidY()) p.teleportAsync(waiting);
        if (com.jace.core.Settings.on(p, "spectate_after_death")) {
            p.showTitle(Title.title(Msg.parse("<red><bold>You're out!"), Msg.parse("<gray>Watch the rest, or /lobby to leave.")));
        } else {
            p.showTitle(Title.title(Msg.parse("<red><bold>You're out!"), Msg.parse("<gray>Back to the lobby...")));
            Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && p.getWorld().equals(world)) JaceWorlds.get().toLobby(p); }, 50L);
        }
        checkWin();
    }

    public void botOut(FightBot b, String how) {
        if (b.out) return;
        b.out = true;
        say(b.display() + how + "<gray>. <dark_gray>(" + aliveCount() + " left)");
        checkWin();
    }

    /** Ends the round when one player or team is left. */
    protected void checkWin() {
        if (phase != Phase.PLAYING) return;
        if (testSolo) {
            if (alivePlayers().isEmpty()) end(List.of(), "<red>Test failed. Try again from Map Settings → Test play.");
            return;
        }
        if (teams() == 0) {
            List<Player> left = alivePlayers();
            long botsLeft = bots.stream().filter(b -> !b.out).count();
            if (left.size() + botsLeft <= 1) {
                if (left.size() == 1) end(List.of(left.get(0)), null);
                else if (botsLeft == 1) { FightBot b = bots.stream().filter(x -> !x.out).findFirst().get(); end(List.of(), b.display() + " <gold>won!"); }
                else end(List.of(), null);
            }
            return;
        }
        Set<Integer> left = new HashSet<>();
        for (Player p : alivePlayers()) left.add(team(p));
        for (FightBot b : bots) if (!b.out) left.add(b.team);
        if (left.size() <= 1) {
            int t = left.isEmpty() ? -1 : left.iterator().next();
            endTeam(t);
        }
    }

    protected void endTeam(int t) {
        List<Player> winners = new ArrayList<>();
        for (Player p : online()) if (team(p) == t) winners.add(p);
        end(winners, t < 0 ? null : TeamColor.of(t).tag() + " <gold>team won!");
    }

    /** The round is over: titles, stats, back to the lobby in a few seconds. */
    protected void end(List<Player> winners, String headline) {
        if (phase == Phase.ENDING || phase == Phase.CLOSED) return;
        phase = Phase.ENDING;
        String line = headline != null ? headline : winners.isEmpty() ? "<yellow>Nobody won this time."
                : String.join("<gray>, ", winners.stream().map(this::nameOf).toList()) + " <gold>won!";
        say("<gold><bold>GAME OVER!</bold> " + line);
        plugin.getLogger().info(game.name() + " round in " + world.getName() + " ended after " + seconds + "s: " + net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Msg.parse(line)));
        for (Player p : online()) {
            boolean won = winners.contains(p);
            if (won && ranked()) plugin.stats().add(p, game.id(), "wins");
            if (won) map.beaten(p);   // a maker winning on their own map can publish it
            p.showTitle(Title.title(Msg.parse(won ? "<gold><bold>VICTORY!" : "<red><bold>GAME OVER"), Msg.parse(line)));
            p.playSound(p.getLocation(), won ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_WITHER_DEATH, 0.8f, 1f);
        }
        plugin.stats().save();
        if (!winners.isEmpty() && !testSolo) {
            String names = String.join("<gray>, ", winners.stream().map(Player::getName).map(n -> "<white>" + n).toList());
            for (Player o : Bukkit.getOnlinePlayers())
                if ("lobby".equals(JaceWorlds.get().place(o.getWorld())) && com.jace.core.Settings.on(o, "game_messages"))
                    Msg.raw(o, "<dark_gray>[<gold>" + game.name() + "</gold>]</dark_gray> " + names + " <gray>won a round!");
        }
        com.jace.worlds.Replays.finish(world, net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Msg.parse(line)));
        Bukkit.getScheduler().runTaskLater(plugin, this::close, 20L * 7);
    }

    /** "Play again automatically": a moment in the lobby, then into the next round of the same game. */
    private void requeue(Player p) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || !"lobby".equals(JaceWorlds.get().place(p.getWorld()))) return;
            for (com.jace.worlds.Game g : JaceWorlds.get().games()) if (g.id().equals(game.id())) {
                Msg.raw(p, "<gray>Playing again... <dark_gray>(turn this off in /settings)");
                JaceWorlds.get().quickPlay(p, g);
                return;
            }
        }, 60L);
    }

    /** Sends everyone to the lobby and throws the copy away. */
    public void close() {
        if (phase == Phase.CLOSED) return;
        phase = Phase.CLOSED;
        com.jace.worlds.Replays.finish(world, null);
        com.jace.worlds.GamePause.unregister(this);
        task.cancel();
        for (FightBot b : bots) b.remove();
        game.forget(this);
        for (Player p : online()) {
            p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            if (p.getWorld().equals(world)) {
                JaceWorlds.get().toLobby(p);
                if (!testSolo && com.jace.core.Settings.on(p, "auto_requeue")) requeue(p);
            }
        }
        players.clear();
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> JaceWorlds.get().maps().removeCopy(world), 40L);
        else JaceWorlds.get().maps().removeCopy(world);
    }

    // ---------------------------------------------------------------- blocks

    public boolean placedHere(Block b) { return placed.contains(key(b)); }
    public void markPlaced(Block b) { placed.add(key(b)); }

    /** Changes a block (no physics) so the round's replay shows it too. */
    public static void recorded(Block b, Material m) {
        org.bukkit.block.data.BlockData before = b.getBlockData();
        b.setType(m, false);
        com.jace.worlds.Replays.changed(b, before);
    }

    /** Changes a block so the round's replay shows it too (games that change the map themselves). */
    public void setRecorded(Block b, org.bukkit.block.data.BlockData to) {
        org.bukkit.block.data.BlockData before = b.getBlockData();
        b.setBlockData(to, false);
        com.jace.worlds.Replays.changed(b, before);
    }
    public void unmark(Block b) { placed.remove(key(b)); }
    private static String key(Block b) { return b.getX() + "," + b.getY() + "," + b.getZ(); }

    // ---------------------------------------------------------------- sidebar

    private void sidebar() {
        Objective old = board.getObjective("g");
        if (old != null) old.unregister();
        List<Player> watching = new ArrayList<>();
        for (UUID id : players) { Player w = Bukkit.getPlayer(id); if (w != null) watching.add(w); }
        Objective o = board.registerNewObjective("g", Criteria.DUMMY, com.jace.core.Sidebar.title(game.name().toUpperCase(), "#3fbf6f", "#5b9cf0", watching));
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        o.numberFormat(io.papermc.paper.scoreboard.numbers.NumberFormat.blank());
        List<String> lines = new ArrayList<>();
        if (phase == Phase.PLAYING || phase == Phase.ENDING) {
            lines.add("<white>Time: <green>" + String.format("%d:%02d", seconds / 60, seconds % 60)
                    + (timeLimit() > 0 ? " <dark_gray>/ " + timeLimit() / 60 + ":" + String.format("%02d", timeLimit() % 60) : ""));
            lines.add(" ");
            lines.addAll(sidebarLines());
        } else {
            lines.add("<white>Map: <green>" + (map.name().length() > 18 ? map.name().substring(0, 18) : map.name()));
            if (mode != null) lines.add("<white>Mode: <green>" + mode.name());
            lines.add("<white>Players: <green>" + players.size() + "/" + maxPlayers());
            lines.add(" ");
            lines.add(phase == Phase.COUNTDOWN ? "<white>Starting in <green>" + countdown + "s" : "<white>Waiting for players...");
        }
        lines.add("  ");
        lines.add("<yellow>jace.company");
        com.jace.core.Sidebar.set(o, lines);
    }

    /** A game's own bot behavior, every 5 game ticks. Return true when it handled the bot (no default fighting). */
    public boolean botThink(FightBot b) { return false; }

    /** May a bot build a bridge block here? */
    public boolean botMayPlace(FightBot b, Block block) { return false; }

    /** Set up a new bot before it spawns (bridge blocks etc.). */
    protected void setupBot(FightBot b) { }

    /** Where bots go when nobody is close (null = toward the nearest enemy). */
    public Location botGoal(FightBot b) { return null; }

    /** A player killed a bot. */
    protected void onBotKill(Player killer, FightBot b) { }

    public void botDied(FightBot b, Player killer) {
        boolean byPlayer = killer != null && has(killer);
        String how = byPlayer ? " <gray>was killed by " + nameOf(killer) : " <gray>died";
        if (byPlayer) { onBotKill(killer, b); killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f); }
        b.remove();
        if (phase != Phase.PLAYING) return;
        if (respawns()) {
            say(b.display() + how + "<gray>.");
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (phase != Phase.PLAYING || b.out) return;
                b.spawn(botSpawn(b, 0));
                if (b.team >= 0) { var bt = board.getTeam("t" + b.team); if (bt != null && b.skin != null) bt.addEntry(b.skin.getUniqueId().toString()); }
            }, 20L * respawnSeconds());
        } else botOut(b, how);
    }

    /** Something living that a player or bot may fight in this round. */
    public List<LivingEntity> enemiesOf(int team, Entity self) {
        List<LivingEntity> out = new ArrayList<>();
        for (Player p : alivePlayers()) if ((teams() == 0 || team(p) != team) && !p.equals(self)) out.add(p);
        for (FightBot b : bots) if (!b.out && b.alive() && !b.sittingOut() && (teams() == 0 || b.team != team) && b.body != self) out.add(b.body);
        return out;
    }

    protected static ItemStack unbreakable(ItemStack it) {
        it.editMeta(m -> m.setUnbreakable(true));
        return it;
    }
}
