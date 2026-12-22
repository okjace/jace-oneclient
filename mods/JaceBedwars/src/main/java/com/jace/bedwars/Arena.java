package com.jace.bedwars;

import com.jace.core.Msg;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.attribute.Attribute;
import org.bukkit.block.Block;
import org.bukkit.block.data.type.Bed;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.entity.Villager;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.scoreboard.Criteria;
import org.bukkit.scoreboard.DisplaySlot;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Scoreboard;
import org.bukkit.util.Vector;

/** One Bedwars round, played on its own fresh copy of a map. */
final class Arena implements com.jace.worlds.GamePause.Host {
    enum Phase { WAITING, COUNTDOWN, PLAYING, ENDING, CLOSED }

    /** What a player keeps between deaths. */
    static final class PlayerKit {
        int armor;      // 0 leather, 1 chain, 2 iron, 3 diamond
        int pickaxe, axe;
        boolean shears;
    }

    /** A team's bed and upgrades. */
    static final class TeamState {
        boolean bed = true;
        int sharpness, protection, haste, forge;
        boolean healPool;
    }

    /** A spot that drops items. team == null for the middle diamond/emerald generators. */
    private static final class Gen {
        final Location at;
        final Material type;
        final Team team;
        double timer;
        TextDisplay label;
        Gen(Location at, Material type, Team team) { this.at = at; this.type = type; this.team = team; }
    }

    final GameMap map;
    final World world;
    private final JaceBedwars plugin;
    private final BedwarsGame game;
    private final Location waiting;
    private final List<Team> teams;          // the islands used this round
    private final List<Team> allTeams;       // every island on the map
    private final int teamSize;
    /** The mode picked in the menu (null = the map's own setup). */
    final Mode mode;
    private Bot.Level pendingBots;
    private final int botSeed = java.util.concurrent.ThreadLocalRandom.current().nextInt(1000);
    private Phase phase = Phase.WAITING;
    private int countdown;
    private int seconds;
    private int ticks;
    private double voidY;

    private final Set<UUID> players = new LinkedHashSet<>();
    private final Map<UUID, Team> teamOf = new HashMap<>();
    private final Set<UUID> alive = new HashSet<>();
    private final Set<UUID> respawning = new HashSet<>();
    private final Map<UUID, PlayerKit> kits = new HashMap<>();
    private final Map<Team, TeamState> states = new EnumMap<>(Team.class);
    private final Set<String> placed = new HashSet<>();
    private final Map<UUID, UUID> lastHit = new HashMap<>();
    private final Map<UUID, Long> lastHitAt = new HashMap<>();
    private final List<Gen> gens = new ArrayList<>();
    private final List<Location> protectedSpots = new ArrayList<>();
    private final Scoreboard board;
    private final BukkitTask task;
    /** Bots in this round, and how the round was started. */
    private final List<Bot> bots = new ArrayList<>();
    private Bot.Level botLevel;
    private boolean practice;
    /** Per-team bot levels for bots-only test matches (/bw botmatch map hard,easy). */
    private List<Bot.Level> teamLevels;
    /** Snow golems and Dream Defenders, and when they go away (round seconds). */
    private final Map<org.bukkit.entity.LivingEntity, Team> golems = new HashMap<>();
    private final Map<org.bukkit.entity.LivingEntity, Integer> golemUntil = new HashMap<>();

    Arena(JaceBedwars plugin, BedwarsGame game, GameMap map, World world, Mode mode) {
        this.plugin = plugin;
        this.game = game;
        this.map = map;
        this.world = world;
        world.setGameRule(org.bukkit.GameRule.PVP, true);   // the game decides who can hit whom
        this.mode = mode;
        this.allTeams = Setup.completeTeams(map);
        this.teams = mode == null || mode.teams == 0 || allTeams.size() <= 2 ? allTeams : farthestPair(map, allTeams);
        this.teamSize = mode == null ? Setup.teamSize(map) : mode.size;
        Location s = map.spawn();
        this.waiting = new Location(world, s.getX(), s.getY(), s.getZ(), s.getYaw(), s.getPitch());
        this.board = Bukkit.getScoreboardManager().getNewScoreboard();
        for (Team t : teams) {
            var bt = board.registerNewTeam(t.key());
            bt.color(t.color);
            bt.prefix(Msg.parse("<" + t.mm + "><bold>" + t.letter() + "</bold> "));
            bt.setAllowFriendlyFire(false);
            bt.setOption(org.bukkit.scoreboard.Team.Option.COLLISION_RULE, org.bukkit.scoreboard.Team.OptionStatus.FOR_OTHER_TEAMS);   // no pushing teammates
        }
        this.task = Bukkit.getScheduler().runTaskTimer(plugin, this::tick, 5L, 5L);
    }

    /** For 1v1 / 2v2 on a map with more islands: the two islands farthest apart. */
    private static List<Team> farthestPair(GameMap map, List<Team> all) {
        Team a = all.get(0), b = all.get(1);
        double best = -1;
        for (Team x : all) for (Team y : all) {
            if (x.ordinal() >= y.ordinal()) continue;
            String sx = map.data().getString("teams." + x.key() + ".spawn"), sy = map.data().getString("teams." + y.key() + ".spawn");
            double[] px = xyz(sx), py = xyz(sy);
            if (px == null || py == null) continue;
            double d = Math.pow(px[0] - py[0], 2) + Math.pow(px[2] - py[2], 2);
            if (d > best) { best = d; a = x; b = y; }
        }
        return List.of(a, b);
    }

    private static double[] xyz(String s) {
        if (s == null) return null;
        String[] p = s.split(",");
        try { return new double[] {Double.parseDouble(p[0]), Double.parseDouble(p[1]), Double.parseDouble(p[2])}; } catch (RuntimeException e) { return null; }
    }

    // ---------------------------------------------------------------- simple lookups

    int max() { return teams.size() * teamSize; }
    /** Practice and bot rounds don't count for stats. */
    boolean ranked() { return !practice && botLevel == null; }
    boolean practice() { return practice; }
    List<Bot> bots() { return bots; }

    // ---------------------------------------------------------------- pausing (/gamecon)

    @Override public String title() { return "Bedwars on " + map.name(); }
    @Override public World world() { return world; }

    @Override
    public java.util.Collection<UUID> members() {
        if (phase != Phase.PLAYING) return List.of();
        List<UUID> out = new ArrayList<>();
        for (UUID id : players) if (alive.contains(id)) out.add(id);
        return out;
    }

    @Override
    public void setFrozen(boolean frozen) {
        for (Bot b : bots) if (b.body != null && b.body.isValid()) {
            b.body.setAI(!frozen);
            if (frozen) b.body.getPathfinder().stopPathfinding();
        }
    }

    @Override public void forfeit(Player p) { remove(p); }

    @Override
    public void abandon() { end(null); }
    int size() { return players.size(); }
    Phase phase() { return phase; }
    boolean has(Player p) { return players.contains(p.getUniqueId()); }
    boolean joinable() { return (phase == Phase.WAITING || phase == Phase.COUNTDOWN) && players.size() < max() && botLevel == null && pendingBots == null; }
    int botSeed() { return botSeed; }
    /** Starts with bots as soon as the first player is in (the "Play with bots" menu choice). */
    void startWithBotsWhenReady(Bot.Level level) { pendingBots = level; }
    Team teamOf(Player p) { return teamOf.get(p.getUniqueId()); }
    PlayerKit kit(Player p) { return kits.computeIfAbsent(p.getUniqueId(), k -> new PlayerKit()); }
    TeamState state(Team t) { return states.computeIfAbsent(t, k -> new TeamState()); }
    boolean playing(Player p) { return phase == Phase.PLAYING && alive.contains(p.getUniqueId()) && !respawning.contains(p.getUniqueId()); }

    private List<Player> online() {
        List<Player> out = new ArrayList<>();
        for (UUID id : players) {
            Player p = Bukkit.getPlayer(id);
            if (p != null) out.add(p);
        }
        return out;
    }

    void say(String text) {
        for (Player p : online()) Msg.send(p, text);
        com.jace.worlds.Replays.note(world, text);
        if (players.isEmpty() && botLevel != null) {   // bots-only match (/bw botmatch): show it in the console
            plugin.getLogger().info("[" + map.name() + "] " + net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(Msg.parse(text)));
        }
    }

    void teamMessage(Team t, String text) {
        for (Player p : online()) if (teamOf(p) == t) Msg.send(p, text);
    }

    private String nameOf(Player p) {
        Team t = teamOf(p);
        return t == null ? "<white>" + p.getName() + "</white>" : "<" + t.mm + ">" + p.getName() + "</" + t.mm + ">";
    }

    // ---------------------------------------------------------------- joining and leaving

    private boolean botStartQueued;

    /** Players grouped by party (each group stays on one team), groups shuffled, biggest first. */
    static List<List<UUID>> partyGroups(List<UUID> players) {
        java.util.Map<UUID, List<UUID>> groups = new java.util.LinkedHashMap<>();
        for (UUID id : players) {
            List<UUID> party = com.jace.core.Hooks.parties.partyOf(id);
            UUID key = party.isEmpty() ? id : party.get(0);
            groups.computeIfAbsent(key, k -> new ArrayList<>()).add(id);
        }
        List<List<UUID>> out = new ArrayList<>(groups.values());
        Collections.shuffle(out);
        out.sort(java.util.Comparator.comparingInt(g -> -g.size()));
        return out;
    }

    /**
     * Parties bigger than a team are split into team-sized pieces (in 1v1 your party friend is on the other team;
     * in 2v2 a party of 3 is 2 together + 1 on the other team). Biggest pieces first.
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

    /** A party member following their leader in (also into rounds with bots that haven't started). */
    boolean joinFollowing(Player p) {
        if ((phase != Phase.WAITING && phase != Phase.COUNTDOWN) || players.size() >= max()) return false;
        join(p);
        return true;
    }

    /** PvP style of this round: set by the first player to join. */
    Boolean classic;

    boolean combatFits(Player p) {
        return classic == null || classic == com.jace.worlds.Combat.classic(p);
    }

    void join(Player p) {
        if (classic == null) classic = com.jace.worlds.Combat.classic(p);
        players.add(p.getUniqueId());
        JaceWorlds.get().send(p, waiting).thenAccept(ok -> {
            if (!ok || phase == Phase.CLOSED) {
                players.remove(p.getUniqueId());
                return;
            }
            reset(p);
            p.setGameMode(GameMode.ADVENTURE);
            com.jace.worlds.Combat.enter(p, classic, world);
            Msg.raw(p, "<gray>This round uses <white>" + com.jace.worlds.Combat.name(classic) + "</white>.");
            p.getInventory().setItem(8, plugin.tag(com.jace.worlds.Menu.item(Material.RED_BED, "<red><bold>Leave <gray>(right-click)"), "leave"));
            // Bots and solo are picked in the game menu before joining, so the waiting room only has Leave.
            p.setScoreboard(board);
            say(nameOf(p) + " <gray>joined (<white>" + players.size() + "/" + max() + "</white>).");
            p.playSound(p.getLocation(), Sound.ENTITY_PLAYER_LEVELUP, 0.6f, 1.6f);
            if (pendingBots != null) {
                Bot.Level lv = pendingBots;
                if (!botStartQueued) {
                    botStartQueued = true;
                    say("<gray>Starting against <white>" + lv.nice() + "</white> bots in 5 seconds...");
                    Bukkit.getScheduler().runTaskLater(plugin, () -> {
                        if (phase != Phase.WAITING && phase != Phase.COUNTDOWN) return;
                        pendingBots = null;
                        startWithBots(lv);
                    }, 100L);
                }
            }
        });
    }

    /** The player left (lobby, another world, quit). */
    void remove(Player p) {
        UUID id = p.getUniqueId();
        if (!players.remove(id)) return;
        boolean wasAlive = alive.remove(id);
        Team t = teamOf.remove(id);
        respawning.remove(id);
        kits.remove(id);
        if (t != null) {
            var bt = board.getTeam(t.key());
            if (bt != null) bt.removeEntry(p.getName());
        }
        if (p.getScoreboard() == board) p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
        if (phase == Phase.CLOSED) return;
        if (phase == Phase.PLAYING) {
            if (wasAlive) say("<white>" + p.getName() + " <gray>left the game.");
            checkWin();
        } else if (phase != Phase.ENDING) {
            say("<white>" + p.getName() + " <gray>left (<white>" + players.size() + "/" + max() + "</white>).");
        }
        if (players.isEmpty()) close();
    }

    private static void reset(Player p) {
        PlayerInventory inv = p.getInventory();
        inv.clear();
        inv.setArmorContents(null);
        var maxHp = p.getAttribute(Attribute.MAX_HEALTH);
        p.setHealth(maxHp == null ? 20 : maxHp.getValue());
        p.setFoodLevel(20);
        p.setSaturation(5);
        p.setFireTicks(0);
        p.setFallDistance(0);
        p.setLevel(0);
        p.setExp(0);
        for (PotionEffect e : p.getActivePotionEffects()) p.removePotionEffect(e.getType());
    }

    // ---------------------------------------------------------------- the clock (every 5 ticks)

    private void tick() {
        if (phase == Phase.CLOSED) return;
        if (com.jace.worlds.GamePause.paused(this)) return;   // everything waits while the game is paused
        ticks++;
        if (phase == Phase.PLAYING) {
            runGens(0.25);
            for (Bot b : new ArrayList<>(bots)) b.tick(seconds);
        }
        if (ticks % 4 != 0) return;
        switch (phase) {
            case WAITING, COUNTDOWN -> lobbySecond();
            case PLAYING -> playSecond();
            default -> { }
        }
        sidebar();
    }

    private void lobbySecond() {
        int min = Math.max(1, plugin.getConfig().getInt("min-players", 2));
        if (phase == Phase.WAITING) {
            if (players.size() >= min) {
                phase = Phase.COUNTDOWN;
                countdown = Math.max(5, plugin.getConfig().getInt("countdown", 20));
            }
            return;
        }
        if (players.size() < min) {
            phase = Phase.WAITING;
            say("<yellow>Not enough players. Waiting for more...");
            return;
        }
        if (players.size() >= max() && countdown > 5) countdown = 5;
        if (countdown <= 5 || countdown == 10) {
            for (Player p : online()) {
                if (com.jace.core.Settings.on(p, "countdown_titles")) p.showTitle(Title.title(Msg.parse("<yellow>" + countdown), Msg.parse("<gray>Get ready!"),
                        Title.Times.times(Duration.ZERO, Duration.ofMillis(900), Duration.ofMillis(200))));
                p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_HAT, 1f, 1f);
            }
        }
        if (--countdown <= 0) start();
    }

    /** "Play vs Bots": fills the empty places with bots and starts. */
    void startWithBots(Bot.Level level) {
        if (phase != Phase.WAITING && phase != Phase.COUNTDOWN) return;
        botLevel = level;
        say("<green>Starting against <white>" + level.nice() + "</white> bots!");
        start();
    }

    /** Bots-only test match with a level per team, in island order (/bw botmatch). */
    void startWithBots(List<Bot.Level> levels) {
        teamLevels = levels;
        startWithBots(levels.get(0));
    }

    private Bot.Level levelFor(Team t) {
        if (teamLevels == null) return botLevel;
        return teamLevels.get(Math.min(teamLevels.size() - 1, teams.indexOf(t)));
    }

    List<Team> teams() { return teams; }
    int seconds() { return seconds; }

    /** "Try it solo": just this player, no win, no stats. */
    boolean startPractice() {
        if (phase != Phase.WAITING && phase != Phase.COUNTDOWN || players.size() != 1) return false;
        practice = true;
        start();
        return true;
    }

    /** Starts the round even with too few players (/bw start). */
    void forceStart() {
        if (phase == Phase.WAITING || phase == Phase.COUNTDOWN) start();
    }

    /** Changes a block so the round's replay shows it too. */
    static void setRecorded(Block b, Material m, boolean physics) {
        org.bukkit.block.data.BlockData before = b.getBlockData();
        b.setType(m, physics);
        com.jace.worlds.Replays.changed(b, before);
    }

    private void start() {
        phase = Phase.PLAYING;
        com.jace.worlds.Replays.start("Bedwars", map, world);
        com.jace.worlds.GamePause.register(this);
        seconds = 0;
        List<UUID> list = new ArrayList<>(players);
        Collections.shuffle(list);
        List<Team> playingTeams;
        if (botLevel != null) {
            // People together on the first team(s). Bots fill the other teams first, then the empty places on
            // the people's teams (so in 2v2 you get a bot teammate if nobody else is on your team).
            playingTeams = new ArrayList<>(teams);
            for (int i = 0; i < list.size(); i++) teamOf.put(list.get(i), teams.get(Math.min(teams.size() - 1, i / teamSize)));
            List<Team> order = new ArrayList<>(teams);
            order.sort(java.util.Comparator.comparingLong(t -> teamOf.values().stream().filter(x -> x == t).count()));
            int made = 0, cap = plugin.getConfig().getInt("max-bots", 15);
            for (Team t : order) {
                long humans = teamOf.values().stream().filter(x -> x == t).count();
                for (long n = humans; n < teamSize && made < cap; n++) {
                    // Half the bots on a team rush, the others defend first; a bot alone on a team does both.
                    bots.add(new Bot(this, t, levelFor(t), made++, teamSize == 1 || n % 2 == 0));
                }
            }
            if (!list.isEmpty() && bots.stream().noneMatch(b -> b.team != teamOf.get(list.get(0)))) {
                // Every place was taken by people: still add one bot team.
                for (Team t : teams) if (!teamOf.containsValue(t)) { bots.add(new Bot(this, t, levelFor(t), made++, true)); break; }
            }
        } else {
            int used = Math.max(1, Math.min(teams.size(), (int) Math.ceil(list.size() / (double) teamSize)));
            if (list.size() >= 2 && !practice) used = Math.max(2, used);
            playingTeams = new ArrayList<>(teams.subList(0, used));
            // Parties stay together: bigger groups first, each into the team with the most room.
            for (List<UUID> group : fitTeams(partyGroups(list), teamSize)) {
                Team best = null;
                long bestCount = Long.MAX_VALUE;
                for (Team t : playingTeams) {
                    long n = teamOf.values().stream().filter(x -> x == t).count();
                    boolean fits = n + group.size() <= teamSize;
                    long score = fits ? n : n + 1000;
                    if (score < bestCount) { bestCount = score; best = t; }
                }
                for (UUID id : group) teamOf.put(id, best);
            }
        }
        playingTeams.removeIf(t -> !teamOf.containsValue(t) && bots.stream().noneMatch(b -> b.team == t));
        for (Team t : allTeams) {
            if (playingTeams.contains(t)) {
                states.put(t, new TeamState());
            } else {
                breakBed(t);
                state(t).bed = false;
            }
        }
        // Generators, shopkeepers, and spots nobody may build on.
        voidY = waiting.getY();
        for (Team t : teams) {
            Location spawn = Loc.parse(world, map.data().getString("teams." + t.key() + ".spawn"));
            Block g = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".gen"));
            if (spawn != null) { protectedSpots.add(spawn); voidY = Math.min(voidY, spawn.getY()); }
            if (g != null && playingTeams.contains(t)) {
                gens.add(new Gen(Loc.top(g), Material.IRON_INGOT, t));
                gens.add(new Gen(Loc.top(g), Material.GOLD_INGOT, t));
                gens.add(new Gen(Loc.top(g), Material.EMERALD, t));
            }
            if (g != null) protectedSpots.add(Loc.top(g));
        }
        for (String s : map.data().getStringList("diamond")) middleGen(s, Material.DIAMOND);
        for (String s : map.data().getStringList("emerald")) middleGen(s, Material.EMERALD);
        for (String s : map.data().getStringList("shops")) shopkeeper(s, "shop");
        for (String s : map.data().getStringList("upgrades")) shopkeeper(s, "upgrades");
        voidY -= 35;

        for (Player p : online()) {
            Team t = teamOf(p);
            alive.add(p.getUniqueId());
            var bt = board.getTeam(t.key());
            if (bt != null) bt.addEntry(p.getName());
            if (ranked()) plugin.stats().add(p, "games");
            spawn(p);
            p.showTitle(Title.title(Msg.parse("<green><bold>Go!"), Msg.parse("<gray>You're on " + t.tag() + "<gray>. Protect your bed!")));
            p.playSound(p.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.5f, 1.4f);
        }
        if (!bots.isEmpty()) keepMapRunning();
        for (Bot b : bots) spawnBot(b);
        if (!bots.isEmpty()) {
            plugin.getLogger().info("[" + map.name() + "] " + bots.size() + " bots spawned: " + bots.stream().map(b -> b.name + (b.body != null && b.body.isValid() ? "" : " (NO BODY)")).toList());
            for (Player p : online()) plugin.getLogger().info("[" + map.name() + "] " + com.jace.core.Clients.describe(p));
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (phase != Phase.PLAYING) return;
                for (Bot b : bots) {
                    String where = b.body == null || !b.body.isValid() ? "NO BODY" : (b.body.isDead() ? "dead " : "alive ") + com.jace.core.Clients.where(b.body);
                    plugin.getLogger().info("[" + map.name() + "] 10s check: " + b.name + " " + where);
                }
            }, 200L);
        }
        if (practice) {
            for (Player p : online()) {
                p.getInventory().addItem(new ItemStack(Material.IRON_INGOT, 48), new ItemStack(Material.GOLD_INGOT, 16),
                        new ItemStack(Material.DIAMOND, 8), new ItemStack(Material.EMERALD, 6));
            }
            say("<aqua><bold>Practice round!</bold> <gray>Here's some iron, gold, diamonds and emeralds to try the shops and upgrades. "
                    + "Leave with the bed item or <white>/bw leave</white>.");
        } else {
            for (Player p : online()) Msg.raw(p, "<green><bold>Bedwars has started!</bold>" + (com.jace.core.Settings.on(p, "game_tips")
                    ? " <gray>Break the other beds, keep yours. Buy gear from the shopkeepers with iron, gold and emeralds." : ""));
        }
        checkWin();
    }

    private void middleGen(String s, Material type) {
        Block b = Loc.blockAt(world, s);
        if (b == null) return;
        Gen g = new Gen(Loc.top(b), type, null);
        g.label = world.spawn(g.at.clone().add(0, 1.8, 0), TextDisplay.class, d -> {
            d.setBillboard(org.bukkit.entity.Display.Billboard.CENTER);
            d.setPersistent(false);
        });
        gens.add(g);
        protectedSpots.add(g.at);
    }

    private void shopkeeper(String s, String kind) {
        Location l = Loc.parse(world, s);
        if (l == null) return;
        world.getChunkAt(l).load();
        world.spawn(l, Villager.class, v -> {
            v.setAI(false);
            v.setInvulnerable(true);
            v.setSilent(true);
            v.setCollidable(false);
            v.setPersistent(true);
            v.setRemoveWhenFarAway(false);
            v.setProfession(kind.equals("shop") ? Villager.Profession.ARMORER : Villager.Profession.LIBRARIAN);
            v.customName(Msg.parse(kind.equals("shop") ? "<gold><bold>Item Shop" : "<aqua><bold>Team Upgrades"));
            v.setCustomNameVisible(true);
            v.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, kind);
        });
        protectedSpots.add(l);
    }

    private void playSecond() {
        seconds++;
        golemSecond();
        for (Player p : online()) {
            if (!playing(p)) continue;
            TeamState s = state(teamOf(p));
            if (s.haste > 0) p.addPotionEffect(new PotionEffect(PotionEffectType.HASTE, 50, s.haste - 1, true, false));
            if (s.healPool) {
                Location spawn = Loc.parse(world, map.data().getString("teams." + teamOf(p).key() + ".spawn"));
                if (spawn != null && spawn.distanceSquared(p.getLocation()) < 12 * 12)
                    p.addPotionEffect(new PotionEffect(PotionEffectType.REGENERATION, 60, 0, true, false));
            }
        }
        if (seconds == 6 * 60) say("<aqua><bold>Diamond and emerald generators are faster now!");
        if (seconds == 12 * 60) say("<aqua><bold>Generators are at full speed!");
        if (seconds == 30 * 60) {
            say("<red><bold>All beds are gone!</bold> <gray>Last team standing wins.");
            for (Team t : teams) if (state(t).bed) breakBed(t);
            for (TeamState s : states.values()) s.bed = false;
        }
        if (seconds >= 40 * 60) end(null);
    }

    // ---------------------------------------------------------------- generators

    private double interval(Gen g) {
        if (g.team != null) {
            int forge = state(g.team).forge;
            double speed = 1 + 0.5 * Math.min(2, forge);
            return switch (g.type) {
                case IRON_INGOT -> 1.2 / speed;
                case GOLD_INGOT -> 7.0 / speed;
                default -> forge >= 3 ? 60 : -1;      // emeralds at base only with Forge III
            };
        }
        double base = g.type == Material.DIAMOND ? plugin.getConfig().getDouble("diamond-seconds", 30) : plugin.getConfig().getDouble("emerald-seconds", 60);
        return base * (seconds >= 12 * 60 ? 0.5 : seconds >= 6 * 60 ? 0.75 : 1);
    }

    private static int cap(Gen g) {
        return switch (g.type) {
            case IRON_INGOT -> 48;
            case GOLD_INGOT -> 16;
            case DIAMOND -> 4;
            default -> g.team == null ? 2 : 4;
        };
    }

    private void runGens(double dt) {
        for (Gen g : gens) {
            double every = interval(g);
            if (every <= 0) continue;
            g.timer += dt;
            if (g.label != null) {
                int left = (int) Math.ceil(every - g.timer);
                String what = g.type == Material.DIAMOND ? "<aqua><bold>Diamond" : "<green><bold>Emerald";
                g.label.text(Msg.parse(what + "</bold>\n<yellow>in " + Math.max(0, left) + "s"));
            }
            if (g.timer < every) continue;
            g.timer = 0;
            int near = 0;
            for (Item it : world.getNearbyEntitiesByType(Item.class, g.at, 1.5)) {
                if (it.getItemStack().getType() == g.type) near += it.getItemStack().getAmount();
            }
            if (near >= cap(g)) continue;
            Item drop = world.dropItem(g.at, new ItemStack(g.type));
            drop.setVelocity(new Vector());
            if (g.team != null) drop.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, "gen");
        }
    }

    // ---------------------------------------------------------------- gear

    static ItemStack unbreakable(ItemStack it) {
        it.editMeta(m -> m.setUnbreakable(true));
        return it;
    }

    ItemStack sword(Player p, Material type) {
        ItemStack s = unbreakable(new ItemStack(type));
        Team t = teamOf(p);
        if (t != null && state(t).sharpness > 0) s.addEnchantment(Enchantment.SHARPNESS, 1);
        return s;
    }

    void giveArmor(Player p) {
        Team t = teamOf(p);
        if (t == null) return;
        PlayerKit k = kit(p);
        int prot = state(t).protection;
        Material legs = switch (k.armor) { case 1 -> Material.CHAINMAIL_LEGGINGS; case 2 -> Material.IRON_LEGGINGS; case 3 -> Material.DIAMOND_LEGGINGS; default -> Material.LEATHER_LEGGINGS; };
        Material boots = switch (k.armor) { case 1 -> Material.CHAINMAIL_BOOTS; case 2 -> Material.IRON_BOOTS; case 3 -> Material.DIAMOND_BOOTS; default -> Material.LEATHER_BOOTS; };
        ItemStack[] armor = {armorPiece(boots, t, prot), armorPiece(legs, t, prot), armorPiece(Material.LEATHER_CHESTPLATE, t, prot), armorPiece(Material.LEATHER_HELMET, t, prot)};
        p.getInventory().setArmorContents(armor);
    }

    private static ItemStack armorPiece(Material m, Team t, int prot) {
        ItemStack it = unbreakable(new ItemStack(m));
        it.editMeta(meta -> {
            if (meta instanceof LeatherArmorMeta lm) lm.setColor(t.leather);
            if (prot > 0) meta.addEnchant(Enchantment.PROTECTION, prot, true);
        });
        return it;
    }

    void giveTools(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && (it.getType().name().endsWith("_PICKAXE") || it.getType().name().endsWith("_AXE"))) inv.setItem(i, null);
        }
        PlayerKit k = kit(p);
        for (boolean pick : new boolean[] {true, false}) {
            int tier = pick ? k.pickaxe : k.axe;
            Material m = Shop.toolMaterial(pick, tier);
            if (m == null) continue;
            ItemStack tool = unbreakable(new ItemStack(m));
            tool.addUnsafeEnchantment(Enchantment.EFFICIENCY, Math.min(3, tier));
            inv.addItem(tool);
        }
    }

    /** After a team upgrade: new armor and sword enchants for everyone on the team. */
    void refreshTeam(Team t) {
        for (Player p : online()) {
            if (teamOf(p) != t || !playing(p)) continue;
            giveArmor(p);
            for (ItemStack it : p.getInventory().getContents()) {
                if (it != null && it.getType().name().endsWith("_SWORD") && state(t).sharpness > 0) it.addEnchantment(Enchantment.SHARPNESS, 1);
            }
        }
    }

    private void spawn(Player p) {
        Team t = teamOf(p);
        Location s = safe(Loc.parse(world, map.data().getString("teams." + t.key() + ".spawn")));
        respawning.remove(p.getUniqueId());
        reset(p);
        p.teleportAsync(s == null ? waiting : s).thenRun(() -> {
            p.setGameMode(GameMode.SURVIVAL);
            p.setFallDistance(0);
        });
        PlayerKit k = kit(p);
        p.getInventory().addItem(sword(p, Material.WOODEN_SWORD));
        giveArmor(p);
        giveTools(p);
        if (k.shears) p.getInventory().addItem(unbreakable(new ItemStack(Material.SHEARS)));
    }

    // ---------------------------------------------------------------- fighting

    void hitBy(Player victim, UUID attacker) {
        lastHit.put(victim.getUniqueId(), attacker);
        lastHitAt.put(victim.getUniqueId(), System.currentTimeMillis());
    }

    void hit(Player victim, Player attacker) {
        lastHit.put(victim.getUniqueId(), attacker.getUniqueId());
        lastHitAt.put(victim.getUniqueId(), System.currentTimeMillis());
    }

    boolean sameTeam(Player a, Player b) {
        Team t = teamOf(a);
        return t != null && t == teamOf(b);
    }

    double voidY() {
        return phase == Phase.PLAYING ? voidY : waiting.getY() - 30;
    }

    Location waiting() {
        return waiting;
    }

    void die(Player p) {
        if (!playing(p)) {
            p.teleportAsync(waiting);
            return;
        }
        UUID id = p.getUniqueId();
        Team t = teamOf(p);
        Player killer = null;
        UUID k = lastHit.remove(id);
        Long at = lastHitAt.remove(id);
        Bot botKiller = null;
        if (k != null && at != null && System.currentTimeMillis() - at < 15_000) {
            killer = Bukkit.getPlayer(k);
            if (killer != null && !has(killer)) killer = null;
            if (killer == null) for (Bot b : bots) if (b.body != null && b.body.getUniqueId().equals(k)) botKiller = b;
        }
        boolean fin = !state(t).bed;
        // Resources go to the killer.
        if (killer != null) {
            StringBuilder got = new StringBuilder();
            for (Material m : new Material[] {Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD}) {
                int n = 0;
                for (ItemStack it : p.getInventory().getContents()) if (it != null && it.getType() == m) n += it.getAmount();
                if (n == 0) continue;
                Player kp = killer;
                kp.getInventory().addItem(new ItemStack(m, n)).values().forEach(left -> kp.getWorld().dropItem(kp.getLocation(), left));
                got.append(" +").append(n).append(" ").append(m == Material.IRON_INGOT ? "Iron" : m == Material.GOLD_INGOT ? "Gold" : m == Material.DIAMOND ? "Diamond" : "Emerald");
            }
            if (!got.isEmpty()) Msg.raw(killer, "<gray>" + got.toString().trim());
            if (ranked()) plugin.stats().add(killer, fin ? "finals" : "kills");
            killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
        }
        if (ranked()) plugin.stats().add(p, "deaths");
        say(nameOf(p) + (killer != null ? " <gray>was killed by " + nameOf(killer) : botKiller != null ? " <gray>was killed by " + botKiller.display()
                : p.getLocation().getY() < voidY ? " <gray>fell into the void" : " <gray>died")
                + (fin ? ". <aqua><bold>FINAL KILL!" : "<gray>."));

        PlayerKit kit = kit(p);
        if (kit.pickaxe > 1) kit.pickaxe--;
        if (kit.axe > 1) kit.axe--;
        reset(p);
        p.setGameMode(GameMode.SPECTATOR);
        Location spawn = Loc.parse(world, map.data().getString("teams." + t.key() + ".spawn"));
        p.teleportAsync((spawn == null ? waiting : spawn).clone().add(0, 8, 0));

        if (fin) {
            alive.remove(id);
            boolean watch = com.jace.core.Settings.on(p, "spectate_after_death");
            p.showTitle(Title.title(Msg.parse("<red><bold>You're out!"), Msg.parse(watch ? "<gray>Watch the rest, or /lobby to leave." : "<gray>Back to the lobby...")));
            if (!watch) Bukkit.getScheduler().runTaskLater(plugin, () -> { if (p.isOnline() && p.getWorld().equals(world)) JaceWorlds.get().toLobby(p); }, 50L);
            checkWin();
            return;
        }
        respawning.add(id);
        int wait = Math.max(1, plugin.getConfig().getInt("respawn-seconds", 5));
        for (int i = 0; i < wait; i++) {
            int left = wait - i;
            Bukkit.getScheduler().runTaskLater(plugin, () -> {
                if (respawning.contains(id) && phase == Phase.PLAYING)
                    p.showTitle(Title.title(Msg.parse("<red>You died!"), Msg.parse("<yellow>Back in " + left + "..."),
                            Title.Times.times(Duration.ZERO, Duration.ofMillis(1100), Duration.ZERO)));
            }, 20L * i);
        }
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (respawning.contains(id) && phase == Phase.PLAYING && p.isOnline() && has(p)) spawn(p);
        }, 20L * wait);
    }

    // ---------------------------------------------------------------- bots

    /**
     * Bots only move in loaded, ticking chunks, and players only keep a few chunks around them going.
     * So in bot rounds the whole play area stays loaded until the copy is thrown away.
     */
    private void keepMapRunning() {
        double minX = waiting.getX(), maxX = minX, minZ = waiting.getZ(), maxZ = minZ;
        List<String> spots = new ArrayList<>();
        for (Team t : teams) {
            spots.add(map.data().getString("teams." + t.key() + ".spawn"));
            spots.add(map.data().getString("teams." + t.key() + ".bed"));
        }
        spots.addAll(map.data().getStringList("diamond"));
        spots.addAll(map.data().getStringList("emerald"));
        for (String sp : spots) {
            Location l = Loc.parse(world, sp);
            if (l == null) continue;
            minX = Math.min(minX, l.getX()); maxX = Math.max(maxX, l.getX());
            minZ = Math.min(minZ, l.getZ()); maxZ = Math.max(maxZ, l.getZ());
        }
        int cx1 = ((int) Math.floor(minX) - 24) >> 4, cx2 = ((int) Math.floor(maxX) + 24) >> 4;
        int cz1 = ((int) Math.floor(minZ) - 24) >> 4, cz2 = ((int) Math.floor(maxZ) + 24) >> 4;
        int n = 0;
        for (int x = cx1; x <= cx2 && n < 400; x++) for (int z = cz1; z <= cz2 && n < 400; z++, n++) world.addPluginChunkTicket(x, z, plugin);
    }

    Location spawnOf(Team t) {
        return Loc.parse(world, map.data().getString("teams." + t.key() + ".spawn"));
    }

    Block bedBlock(Team t) {
        if (!state(t).bed) return null;
        Block b = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".bed"));
        return b != null && b.getBlockData() instanceof Bed ? b : null;
    }

    /** The enemy team whose bed is still standing and closest. */
    Team closestEnemyBed(Team mine, Location from) {
        Team best = null;
        double bestD = Double.MAX_VALUE;
        for (Team t : teams) {
            if (t == mine || !states.containsKey(t)) continue;
            Block b = bedBlock(t);
            if (b == null) continue;
            double d = b.getLocation().distanceSquared(from);
            if (d < bestD) { bestD = d; best = t; }
        }
        return best;
    }

    /** Players and bots a bot of this team may fight. */
    List<org.bukkit.entity.LivingEntity> enemiesOf(Team t) {
        List<org.bukkit.entity.LivingEntity> out = new ArrayList<>();
        for (Player p : online()) if (playing(p) && teamOf(p) != t) out.add(p);
        for (Bot b : bots) if (b.team != t && b.alive() && !b.sittingOut()) out.add(b.body);
        return out;
    }

    void botPlace(Block b, Team t) {
        if (protectedSpot(b.getLocation())) return;
        setRecorded(b, t.wool, true);
        placed(b);
    }

    void botBreakBed(Bot bot, Team owner) {
        TeamState s = state(owner);
        if (!s.bed) return;
        breakBed(owner);
        s.bed = false;
        say("<bold>BED DESTROYED!</bold> " + owner.tag() + " <gray>bed was broken by " + bot.display() + "<gray>!");
        for (Player pl : online()) {
            pl.playSound(pl.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1f);
            if (teamOf(pl) == owner) pl.showTitle(Title.title(Msg.parse("<red><bold>BED DESTROYED!"), Msg.parse("<gray>You won't come back if you die.")));
        }
    }

    Bot botOf(Entity e) {
        for (Bot b : bots) if (b.body != null && b.body.equals(e)) return b;
        return null;
    }

    /** The bot whose player-looking skin this is. */
    Bot botBySkin(Entity e) {
        for (Bot b : bots) if (b.skin != null && b.skin.equals(e)) return b;
        return null;
    }

    private static String niceItem(Material m) {
        return switch (m) { case IRON_INGOT -> "Iron"; case GOLD_INGOT -> "Gold"; case DIAMOND -> "Diamonds"; default -> "Emeralds"; };
    }

    private void spawnBot(Bot b) {
        Location at = safe(spawnOf(b.team));
        b.spawn(at == null ? waiting : at);
        var bt = board.getTeam(b.team.key());
        if (bt != null && b.body != null) bt.addEntry(b.body.getUniqueId().toString());
        if (bt != null && b.skin != null) bt.addEntry(b.skin.getUniqueId().toString());
    }

    /** Where a team's generator is (bots stand there to collect). */
    Location genOf(Team t) {
        Block g = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".gen"));
        return g == null ? null : Loc.top(g).add(0, 0.1, 0);
    }

    /** The Item Shop closest to a team's spawn. */
    Location shopNear(Team t) {
        Location spawn = spawnOf(t);
        Location best = null;
        for (String s : map.data().getStringList("shops")) {
            Location l = Loc.parse(world, s);
            if (l == null) continue;
            if (best == null || spawn == null || l.distanceSquared(spawn) < best.distanceSquared(spawn)) best = l;
        }
        return best;
    }

    /** Every game tick: bot skins follow their bodies. */
    void syncBots() {
        if (phase != Phase.PLAYING) return;
        for (Bot b : bots) b.sync();
    }

    /** A bot died (killed, or fell): it comes back while its bed stands. */
    void botDied(Bot b, Player killer) {
        if (killer != null && has(killer) && playing(killer)) {
            // Like killing a player: you get what they were carrying.
            List<ItemStack> loot = b.loot();
            for (ItemStack it : loot) killer.getInventory().addItem(it).values().forEach(left -> killer.getWorld().dropItem(killer.getLocation(), left));
            if (!loot.isEmpty()) Msg.raw(killer, "<gray>+ " + String.join(", ", loot.stream().map(i -> i.getAmount() + " " + niceItem(i.getType())).toList()));
        }
        b.remove();
        if (phase != Phase.PLAYING) return;
        boolean fin = !state(b.team).bed;
        Bot by = b.lastBotHit != null && System.currentTimeMillis() - b.lastBotHitAt < 15_000 ? b.lastBotHit : null;
        say(b.display() + (killer != null && has(killer) ? " <gray>was killed by " + nameOf(killer)
                : by != null ? " <gray>was killed by " + by.display() : " <gray>died")
                + (fin ? ". <aqua><bold>FINAL KILL!" : "<gray>."));
        if (killer != null && has(killer)) killer.playSound(killer.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1f);
        if (fin) {
            b.eliminated = true;
            checkWin();
            return;
        }
        int wait = Math.max(1, plugin.getConfig().getInt("respawn-seconds", 5));
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (phase == Phase.PLAYING && !b.eliminated) spawnBot(b);
        }, 20L * wait);
    }

    // ---------------------------------------------------------------- golems (Snow Golem and Dream Defender)

    void spawnGolem(Location at, Team t, boolean iron, Player owner) {
        if (t == null) return;
        Class<? extends org.bukkit.entity.LivingEntity> type = iron ? org.bukkit.entity.IronGolem.class : org.bukkit.entity.Snowman.class;
        org.bukkit.entity.LivingEntity g = world.spawn(at, type, e -> {
            e.setPersistent(false);
            e.setRemoveWhenFarAway(false);
            e.customName(Msg.parse("<" + t.mm + ">" + owner.getName() + "'s " + (iron ? "Dream Defender" : "Snow Golem")));
            e.setCustomNameVisible(true);
            e.getPersistentDataContainer().set(plugin.key(), PersistentDataType.STRING, "golem:" + t.key());
            if (e instanceof org.bukkit.entity.IronGolem ig) ig.setPlayerCreated(true);
            if (e instanceof org.bukkit.entity.Snowman sm) sm.setDerp(false);
        });
        golems.put(g, t);
        golemUntil.put(g, seconds + (iron ? 240 : 120));
        var bt = board.getTeam(t.key());
        if (bt != null) bt.addEntry(g.getUniqueId().toString());
        world.playSound(at, iron ? Sound.ENTITY_IRON_GOLEM_REPAIR : Sound.ENTITY_SNOW_GOLEM_AMBIENT, 1f, 1f);
        teamMessage(t, "<green>" + owner.getName() + " placed a " + (iron ? "Dream Defender" : "Snow Golem") + "!");
    }

    /** The team a golem fights for, or null if it isn't one of ours. */
    Team golemTeam(Entity e) {
        return e instanceof org.bukkit.entity.LivingEntity le ? golems.get(le) : null;
    }

    /** Whether something is fair game for a team: a player, bot or golem of another team. */
    boolean enemyOf(Team t, org.bukkit.entity.LivingEntity e) {
        if (e instanceof Player p) return playing(p) && teamOf(p) != t;
        Bot b = botOf(e);
        if (b != null) return b.team != t && b.alive();
        Team g = golems.get(e);
        return g != null && g != t;
    }

    /** Every second: golems time out, fall out, and pick the closest enemy. */
    private void golemSecond() {
        for (var it = golems.entrySet().iterator(); it.hasNext(); ) {
            var en = it.next();
            org.bukkit.entity.LivingEntity g = en.getKey();
            Integer until = golemUntil.get(g);
            if (!g.isValid() || g.isDead() || g.getLocation().getY() < voidY || (until != null && seconds >= until)) {
                if (g.isValid()) {
                    world.spawnParticle(org.bukkit.Particle.POOF, g.getLocation().add(0, 1, 0), 12, 0.3, 0.6, 0.3, 0.02);
                    g.remove();
                }
                golemUntil.remove(g);
                it.remove();
                continue;
            }
            if (!(g instanceof org.bukkit.entity.Mob mob)) continue;
            org.bukkit.entity.LivingEntity best = null;
            double bestD = 16 * 16;
            for (org.bukkit.entity.LivingEntity e : enemiesOf(en.getValue())) {
                if (!e.getWorld().equals(world)) continue;
                double d = e.getLocation().distanceSquared(g.getLocation());
                if (d < bestD) { bestD = d; best = e; }
            }
            for (var other : golems.entrySet()) {
                if (other.getValue() == en.getValue() || !other.getKey().isValid()) continue;
                double d = other.getKey().getLocation().distanceSquared(g.getLocation());
                if (d < bestD) { bestD = d; best = other.getKey(); }
            }
            if (best != mob.getTarget()) mob.setTarget(best);
        }
    }

    // ---------------------------------------------------------------- sharing at the generator

    boolean isGenDrop(Item it) {
        return "gen".equals(it.getPersistentDataContainer().get(plugin.key(), PersistentDataType.STRING));
    }

    /** Someone on a team picked up generator drops: teammates (and teammate bots) standing on the generator get the same. */
    void shareGen(Team t, Material m, int n, Player byPlayer, Bot byBot, Location gen) {
        if (n <= 0 || t == null || gen == null) return;
        for (Player p : online()) {
            if (p == byPlayer || teamOf(p) != t || !playing(p) || !p.getWorld().equals(world) || p.getLocation().distanceSquared(gen) > 2.5 * 2.5) continue;
            p.getInventory().addItem(new ItemStack(m, n)).values().forEach(left -> world.dropItem(p.getLocation(), left));
            p.playSound(p.getLocation(), Sound.ENTITY_ITEM_PICKUP, 0.3f, 1.6f);
        }
        for (Bot b : bots) {
            if (b == byBot || b.team != t || !b.alive() || b.body.getLocation().distanceSquared(gen) > 2.5 * 2.5) continue;
            b.give(m, n);
        }
    }

    // ---------------------------------------------------------------- blocks

    boolean placedByPlayer(Block b) {
        return placed.contains(Loc.block(b));
    }

    void placed(Block b) {
        placed.add(Loc.block(b));
    }

    void unplaced(Block b) {
        placed.remove(Loc.block(b));
    }

    /** True if nobody may build here (team spawns, generators, shopkeepers). */
    static final int DEFENSE_BEHIND = 4, DEFENSE_FRONT = 4, DEFENSE_SIDE = 4;

    /** Whether a spot is in the building area around any team's bed. */
    boolean inDefenseZone(Location l) {
        for (Team t : teams) {
            Block foot = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".bed"));
            if (foot == null) continue;
            int dx = 0, dz = 0;
            Block head = foot.getBlockData() instanceof Bed ? Setup.otherHalf(foot) : null;
            if (head != null) { dx = head.getX() - foot.getX(); dz = head.getZ() - foot.getZ(); }
            if (dx == 0 && dz == 0) {   // bed already broken: work out the direction from the spawn
                Location sp = spawnOf(t);
                if (sp == null) continue;
                double ax = foot.getX() + 0.5 - sp.getX(), az = foot.getZ() + 0.5 - sp.getZ();
                if (Math.abs(ax) >= Math.abs(az)) dx = (int) Math.signum(ax); else dz = (int) Math.signum(az);
                if (dx == 0 && dz == 0) continue;
            }
            int rx = l.getBlockX() - foot.getX(), rz = l.getBlockZ() - foot.getZ();
            int along = rx * dx + rz * dz, across = Math.abs(rx * dz - rz * dx);
            int up = l.getBlockY() - foot.getY();
            if (along >= -DEFENSE_BEHIND && along <= 1 + DEFENSE_FRONT && across <= DEFENSE_SIDE && up >= -1 && up <= 6) return true;
        }
        return false;
    }

    /** A spawn spot with room to stand: if blocks were built on it, the first free spot above. */
    Location safe(Location s) {
        if (s == null) return null;
        Location l = s.clone();
        for (int i = 0; i < 12; i++) {
            Block feet = l.getBlock();
            if (feet.isPassable() && feet.getRelative(org.bukkit.block.BlockFace.UP).isPassable()) return l;
            l.add(0, 1, 0);
        }
        return s.clone().add(0, 12, 0);
    }

    boolean protectedSpot(Location l) {
        // Around each bed (4 blocks behind it, 4 to the front and sides) players may build bed defenses;
        // only the generator itself stays clear there. Respawns land on top of whatever is built.
        if (inDefenseZone(l)) {
            for (Team t : teams) {
                Block g = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".gen"));
                if (g != null && g.getX() == l.getBlockX() && g.getZ() == l.getBlockZ() && l.getBlockY() > g.getY() && l.getBlockY() <= g.getY() + 3) return true;
            }
            return false;
        }
        for (Location s : protectedSpots) {
            if (Math.abs(s.getX() - l.getX() - 0.5) <= 2.5 && Math.abs(s.getZ() - l.getZ() - 0.5) <= 2.5 && Math.abs(s.getY() - l.getY()) <= 3) return true;
        }
        return false;
    }

    /** Which team's bed this block is part of, or null. */
    Team bedOwner(Block b) {
        if (!(b.getBlockData() instanceof Bed)) return null;
        Block other = Setup.otherHalf(b);
        for (Team t : teams) {
            String pos = map.data().getString("teams." + t.key() + ".bed");
            if (pos != null && (pos.equals(Loc.block(b)) || (other != null && pos.equals(Loc.block(other))))) return t;
        }
        return null;
    }

    /** A player broke a bed. Returns false if they can't (their own). */
    boolean breakBed(Player p, Team owner) {
        if (owner == teamOf(p)) {
            Msg.error(p, "That's your own bed!");
            return false;
        }
        TeamState s = state(owner);
        if (!s.bed) return true;
        s.bed = false;
        if (ranked()) plugin.stats().add(p, "beds");
        say("<bold>BED DESTROYED!</bold> " + owner.tag() + " <gray>bed was broken by " + nameOf(p) + "<gray>!");
        for (Player pl : online()) {
            pl.playSound(pl.getLocation(), Sound.ENTITY_ENDER_DRAGON_GROWL, 0.6f, 1f);
            if (teamOf(pl) == owner) pl.showTitle(Title.title(Msg.parse("<red><bold>BED DESTROYED!"), Msg.parse("<gray>You won't come back if you die.")));
        }
        return true;
    }

    /** An owner in creative broke a bed (see BedwarsGame.onBreak). */
    void breakBedByOwner(Player p, Team owner) {
        TeamState s = state(owner);
        if (!s.bed) return;
        s.bed = false;
        say("<bold>BED DESTROYED!</bold> " + owner.tag() + " <gray>bed was broken by <white>" + p.getName() + "</white> <dark_gray>(owner)<gray>!");
    }

    private void breakBed(Team t) {
        Block b = Loc.blockAt(world, map.data().getString("teams." + t.key() + ".bed"));
        if (b == null || !(b.getBlockData() instanceof Bed)) return;
        Block other = Setup.otherHalf(b);
        setRecorded(b, Material.AIR, false);
        if (other != null) setRecorded(other, Material.AIR, false);
    }

    // ---------------------------------------------------------------- winning and closing

    private void checkWin() {
        if (phase != Phase.PLAYING) return;
        if (practice) return;   // practice never ends by itself
        Set<Team> left = new HashSet<>();
        for (UUID id : alive) if (players.contains(id)) left.add(teamOf.get(id));
        for (Bot b : bots) if (!b.eliminated) left.add(b.team);
        if (left.size() <= 1) end(left.isEmpty() ? null : left.iterator().next());
    }

    private void end(Team winner) {
        if (phase == Phase.ENDING || phase == Phase.CLOSED) return;
        phase = Phase.ENDING;
        if (winner == null) say("<yellow><bold>Game over!</bold> <gray>Nobody won this time.");
        else say("<gold><bold>" + winner.display.toUpperCase() + " WINS!</bold> " + winner.tag() + " <gray>team won on <white>" + map.name() + "</white>.");
        for (Player p : online()) {
            boolean won = winner != null && teamOf(p) == winner;
            if (won) if (ranked()) plugin.stats().add(p, "wins");
            if (won) map.beaten(p);   // a maker winning on their own map can publish it
            p.showTitle(Title.title(Msg.parse(won ? "<gold><bold>VICTORY!" : "<red><bold>GAME OVER"),
                    Msg.parse(winner == null ? "" : winner.tag() + " <gray>won")));
            p.playSound(p.getLocation(), won ? Sound.UI_TOAST_CHALLENGE_COMPLETE : Sound.ENTITY_WITHER_DEATH, 0.8f, 1f);
        }
        plugin.stats().save();
        if (winner != null) {
            for (Player o : Bukkit.getOnlinePlayers())
                if ("lobby".equals(JaceWorlds.get().place(o.getWorld())) && com.jace.core.Settings.on(o, "game_messages"))
                    Msg.raw(o, "<dark_gray>[<red>Bedwars</red>]</dark_gray> " + winner.tag() + " <gray>won on <white>" + map.name() + "</white>!");
        }
        com.jace.worlds.Replays.finish(world, winner == null ? null : winner.display + " won");
        Bukkit.getScheduler().runTaskLater(plugin, this::close, 20L * 8);
    }

    /** "Play again automatically": a moment in the lobby, then into the next Bedwars round. */
    private void requeue(Player p) {
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!p.isOnline() || !"lobby".equals(JaceWorlds.get().place(p.getWorld()))) return;
            for (com.jace.worlds.Game g : JaceWorlds.get().games()) if (g.id().equals("bedwars")) {
                Msg.raw(p, "<gray>Playing again... <dark_gray>(turn this off in /settings)");
                JaceWorlds.get().quickPlay(p, g);
                return;
            }
        }, 60L);
    }

    /** Sends everyone to the lobby and throws the copy away. */
    void close() {
        if (phase == Phase.CLOSED) return;
        phase = Phase.CLOSED;
        com.jace.worlds.Replays.finish(world, null);
        com.jace.worlds.GamePause.unregister(this);
        task.cancel();
        for (Bot b : bots) b.remove();
        for (var g : golems.keySet()) g.remove();
        golems.clear();
        game.forget(this);
        for (Player p : online()) {
            p.setScoreboard(Bukkit.getScoreboardManager().getMainScoreboard());
            if (p.getWorld().equals(world)) {
                JaceWorlds.get().toLobby(p);
                if (com.jace.core.Settings.on(p, "auto_requeue") && bots.isEmpty()) requeue(p);
            }
        }
        players.clear();
        plugin.stats().save();
        if (plugin.isEnabled()) Bukkit.getScheduler().runTaskLater(plugin, () -> JaceWorlds.get().maps().removeCopy(world), 40L);
        else JaceWorlds.get().maps().removeCopy(world);
    }

    // ---------------------------------------------------------------- sidebar

    private void sidebar() {
        Objective old = board.getObjective("bw");
        if (old != null) old.unregister();
        List<Player> watching = new ArrayList<>();
        for (UUID id : players) { Player w = Bukkit.getPlayer(id); if (w != null) watching.add(w); }
        Objective o = board.registerNewObjective("bw", Criteria.DUMMY, com.jace.core.Sidebar.title("BED WARS", "#ff5555", "#ffaa00", watching));
        o.setDisplaySlot(DisplaySlot.SIDEBAR);
        List<String> lines = new ArrayList<>();
        String mapName = map.name().length() > 18 ? map.name().substring(0, 18) : map.name();
        if (phase == Phase.PLAYING || phase == Phase.ENDING) {
            lines.add("§fTime: §a" + String.format("%d:%02d", seconds / 60, seconds % 60));
            lines.add("§1");
            for (Team t : teams) {
                int n = 0;
                for (UUID id : alive) if (teamOf.get(id) == t && players.contains(id)) n++;
                for (Bot b : bots) if (b.team == t && !b.eliminated) n++;
                String status = state(t).bed ? "§a✔" : n > 0 ? "§e" + n : "§c✘";
                if (!states.containsKey(t) || (!state(t).bed && n == 0)) status = "§c✘";
                lines.add(t.legacy + "§l" + t.letter() + " §f" + t.display + ": " + status);
            }
        } else {
            lines.add("§fMap: §a" + mapName);
            lines.add("§fPlayers: §a" + players.size() + "/" + max());
            lines.add("§2");
            lines.add(phase == Phase.COUNTDOWN ? "§fStarting in §a" + countdown + "s" : "§fWaiting for players...");
        }
        lines.add("§3");
        lines.add("§ejace.company");
        int score = lines.size();
        for (String l : lines) o.getScore(l).setScore(score--);
    }

    Component describe() {
        return Msg.parse(map.name() + " · " + phase.name().toLowerCase() + " · " + players.size() + "/" + max());
    }

}
