package com.jace.worlds;

import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;

/**
 * A game in the lobby's game selector. Survival is one; Jace Parkour and Jace Bedwars add theirs with
 * {@code JaceWorlds.get().register(game)}. Games that use maps get map menus and the Map Maker for free.
 */
public interface Game {
    /** Short id, e.g. "parkour". */
    String id();
    /** Shown name, e.g. "Parkour". */
    String name();
    Material icon();
    /** Lines under the name in the selector ("\n" for new lines). */
    String description();

    /** An extra line in the selector, e.g. "3 playing". */
    default String status() { return ""; }

    /** True if the game is played on maps players can make. */
    default boolean usesMaps() { return true; }

    /** Join a game that doesn't use maps (Survival). */
    default void join(Player p) { }

    /** Start playing a map. The player is already allowed into the map's world. */
    default void play(Player p, GameMap map) { }

    /** The player started building this map: give them this game's setup tools (slots 0-7; slot 8 is Map Settings). */
    default void startEditing(Player p, GameMap map) { }

    /** What still has to be done before the map can be published. Empty = ready. */
    default List<String> problems(GameMap map) { return List.of(); }

    /** The player stopped playing or editing (left the world, quit, went to the lobby). */
    default void leave(Player p) { }

    /** Extra lines about a map in the map menus, e.g. "Record: 31.2s by Jace". */
    default List<String> mapInfo(GameMap map) { return List.of(); }

    /** True while the game is busy in this map's world (keeps it loaded). */
    default boolean busy(GameMap map) { return false; }

    /**
     * Quick Play: which of these maps to send the player to (Jace Verified ones, or community maps if there are none).
     * Default: a random one. Bedwars picks the round that's closest to starting.
     */
    default GameMap quickPick(List<GameMap> maps) {
        return maps.isEmpty() ? null : maps.get(java.util.concurrent.ThreadLocalRandom.current().nextInt(maps.size()));
    }

    /** Players playing this game right now (for the selector). */
    default int playing() { return 0; }

    /** Lines for this game's leaderboard in the lobby (MiniMessage; the first line is the heading). Empty = no board. */
    default List<String> leaderboard() { return List.of(); }

    /** Everyone's wins in this game (player -> wins), for the global leaderboard. Empty = this game has no wins. */
    default java.util.Map<java.util.UUID, Integer> wins() { return java.util.Map.of(); }

    // ---------------------------------------------------------------- the game menu (mode, then bots, then maps)

    /** Ways to play, asked first (e.g. 1v1, 2v2). Empty = no question. */
    default List<PlayMode> modes() { return List.of(); }

    /** True for fighting games: the menu asks first which PvP style (Modern 26.3 or Classic 1.8). See {@link Combat}. */
    default boolean pvp() { return false; }

    /** True if the menu should ask "Play with bots?" after the mode. */
    default boolean hasBots() { return false; }

    /** Players playing this mode right now (shown in the mode menu). */
    default int playing(PlayMode mode) { return 0; }

    /** Whether this map can be played in this mode (the map list only shows maps that fit). */
    default boolean fits(GameMap map, PlayMode mode) { return true; }

    /** Plays a map in a mode, with or without bots. Default: the plain {@link #play(Player, GameMap)}. */
    default void play(Player p, GameMap map, PlayMode mode, BotLevel bots) { play(p, map); }

    /** Quick Play in a mode: which map to use. Default: the plain {@link #quickPick(List)}. */
    default GameMap quickPick(List<GameMap> maps, PlayMode mode, BotLevel bots) { return quickPick(maps); }

    /** The player's stats for this game (MiniMessage lines), shown when they right-click the game. Empty = none yet. */
    default List<String> stats(Player p) { return List.of(); }

    /**
     * Puts this player into the same round as another player (party members following their leader).
     * Returns false if that isn't possible (no round, it's full or already playing).
     */
    default boolean joinWith(Player member, Player leader) { return false; }

    /** Right-click on this game in the game menu. Return true if handled; false shows the game's leaderboard. */
    default boolean rightClick(Player p) { return false; }

    /** The game menu's right-click line for this game (MiniMessage), or null for "Right-click: leaderboard". */
    default String rightClickHint() { return null; }

    /** The game menu row this game is in: "PvP", "Minigames", "Realms" or "Build". Null = picked by its id. */
    default String category() { return null; }

    /** What a maker has to do to beat their map before publishing it (shown in Map Settings). */
    default String beatHow() { return "win a game on it"; }

    /** "Test play" in Map Settings: play your own map so you can beat it. Games call {@link GameMap#beaten} when you do. */
    default void test(Player p, GameMap map) { play(p, map); }

    /** Whether this player may pause on their own right now (/pause outside a team game). False e.g. mid-race. */
    default boolean canPause(org.bukkit.entity.Player p) { return true; }

    /** The player paused (true) or went on (false) by themselves: stop or start their clock. */
    default void paused(org.bukkit.entity.Player p, boolean paused) { }

    /** False for a mode that starts by itself (no map to pick, e.g. Dropper bundles of random maps): see startMode. mode null = a game without modes, before its map list. */
    default boolean pickMaps(PlayMode mode) { return true; }

    /** Starts a mode that doesn't use the map list (pickMaps false). */
    default void startMode(Player p, PlayMode mode) { }
}
