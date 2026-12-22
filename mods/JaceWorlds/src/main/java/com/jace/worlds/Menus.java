package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.bukkit.Bukkit;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** The chest menus: game selector, map lists (Jace Verified and Community), Map Maker and map settings. */
final class Menus {
    private Menus() { }

    private static JaceWorlds plugin() { return JaceWorlds.get(); }

    private static ItemStack back() {
        return Menu.item(Material.ARROW, "<gray>Back");
    }

    // ---------------------------------------------------------------- game selector

    /** The game menu's rows, top to bottom. Games not listed go in Minigames. */
    static final List<String> CATEGORIES = List.of("PvP", "Minigames", "Realms", "Build");

    static String categoryOf(Game g) {
        if (g.category() != null && CATEGORIES.contains(g.category())) return g.category();
        return switch (g.id()) {
            case "bedwars", "skywars", "duels", "bridge", "koth" -> "PvP";
            case "creative", "survival" -> "Realms";
            case "oneblock", "skyblock" -> "Build";
            default -> "Minigames";
        };
    }

    static void selector(Player p) { selector(p, null); }

    /** One entry in the game menu: a game, or Map Maker. */
    private record Entry(ItemStack item, java.util.function.Consumer<ClickType> click) { }

    /** The category each player last looked at, so Back from a game comes back to it. */
    private static final java.util.Map<java.util.UUID, String> LAST_TAB = new java.util.HashMap<>();

    /**
     * Draws the game menu (no items): the categories as tabs down the left, the chosen category's games on the right
     * (one labeled row each, or tiles when there are more than 5), and a bottom bar.
     */
    public static com.jace.core.Screen pickerScreen(int tab, List<String> names, boolean inLobby) {
        var L = com.jace.core.Screen.Look.NORMAL;
        com.jace.core.Screen sc = com.jace.core.Screen.of(5).header("Games - " + CATEGORIES.get(tab));
        for (int i = 0; i < CATEGORIES.size(); i++) sc.slots(i, 0, 2, CATEGORIES.get(i), i == tab ? com.jace.core.Screen.Look.ACTIVE : L);
        if (names.size() <= 5) {
            for (int r = 0; r < names.size(); r++) sc.row(r, 3, 8, names.get(r), null, L);
        } else {
            for (int i = 0; i < Math.min(30, names.size()); i++) sc.tile(i / 6, 3 + i % 6, L);
        }
        // The very bottom of the window: every game's leaderboard, and Lobby when you're not there.
        if (inLobby) sc.lowerBar(5, 0, 8, "All games leaderboard", L);
        else {
            sc.lowerBar(5, 0, 1, "Lobby", L);
            sc.lowerBar(5, 2, 8, "All games leaderboard", L);
        }
        return sc;
    }

    /** The game menu: categories on the left (PvP, Minigames, Realms, Build), that category's games on the right. */
    static void selector(Player p, String category) {
        if (category == null || !CATEGORIES.contains(category)) category = LAST_TAB.getOrDefault(p.getUniqueId(), CATEGORIES.get(0));
        LAST_TAB.put(p.getUniqueId(), category);
        int tab = CATEGORIES.indexOf(category);
        List<Game> games = plugin().games();
        List<Entry> list = new ArrayList<>();
        List<String> names = new ArrayList<>();
        for (Game g : games) {
            if (!categoryOf(g).equals(category)) continue;
            List<String> lore = new ArrayList<>(List.of(g.description().split("\n")));
            lore.add("");
            int n = g.playing();
            lore.add("<gray>Playing now: <white>" + n);
            if (!g.status().isEmpty()) lore.add(g.status());
            if (g.usesMaps()) lore.add("<gray>Maps: <white>" + plugin().maps().verified(g.id()).size() + " <aqua>Jace Verified</aqua><gray>, <white>"
                    + plugin().maps().community(g.id()).size() + " <gray>community");
            lore.add("");
            lore.add("<yellow>Click: play");
            lore.add(g.rightClickHint() != null ? g.rightClickHint() : "<aqua>Right-click: leaderboard");
            if (g.usesMaps()) lore.add("<gray>Shift-click: Quick Play");
            ItemStack it = Menu.item(g.icon(), "<green><bold>" + g.name() + "</bold>", lore.toArray(String[]::new));
            if (n > 0) it.setAmount(Math.min(64, n));
            list.add(new Entry(it, c -> gameClick(p, g, c)));
            names.add(g.name());
        }
        if (category.equals("Build")) {
            list.add(new Entry(Menu.item(Material.BRICKS, "<gold><bold>Map Maker</bold>",
                    "<gray>Build your own maps for any game.", "<gray>The best ones become <aqua>Jace Verified</aqua>!", "", "<yellow>Click: your maps"), c -> maker(p)));
            names.add("Map Maker");
        }
        boolean inLobby = plugin().lobby().in(p);
        boolean fancy = Menu.fancy(p);
        Menu m = fancy ? new Menu(5, pickerScreen(tab, names, inLobby)) : new Menu(6, "<dark_gray>Games · " + category);
        for (int i = 0; i < CATEGORIES.size(); i++) {
            String cat = CATEGORIES.get(i);
            boolean here = i == tab;
            ItemStack t = Menu.item(categoryIcon(cat), (here ? "<green><bold>» " : "<yellow><bold>") + cat, here ? "<gray>You're here" : "<gray>Click to see these games");
            java.util.function.Consumer<ClickType> go = c -> selector(p, cat);
            if (fancy) m.area(-1, Menu.rect(i, 0, i, 2), t, go); else m.button(i * 9, t, go);
        }
        boolean rows = list.size() <= 5;
        for (int i = 0; i < Math.min(30, list.size()); i++) {
            Entry e = list.get(i);
            if (fancy && rows) m.area(i * 9 + 3, Menu.rect(i, 3, i, 8), e.item(), e.click());
            else if (fancy) m.button((i / 6) * 9 + 3 + i % 6, e.item(), e.click());
            else m.button((i / 6) * 9 + 3 + i % 6, e.item(), e.click());
        }
        ItemStack boards = Menu.item(Material.NETHER_STAR, "<gold><bold>All games leaderboard</bold>", "<gray>Most wins across every game.",
                "<gray>Right-click a game to see just that one.", "", "<yellow>Click to open");
        java.util.function.Consumer<ClickType> openBoards = c -> plugin().leaderboards().open(p, null);
        ItemStack lobby = Menu.item(Material.RED_BED, "<red><bold>Back to the lobby");
        java.util.function.Consumer<ClickType> toLobby = c -> { p.closeInventory(); plugin().toLobby(p); };
        if (fancy) {
            // Just under the games (the lower bar), so the whole menu sits in the middle of the window.
            if (inLobby) m.lower(0, 8, openBoards);
            else {
                m.lower(0, 1, toLobby);
                m.lower(2, 8, openBoards);
            }
        } else {
            m.button(49, boards, openBoards);
            if (!inLobby) m.button(45, lobby, toLobby);
            m.button(53, Menu.item(Material.CLOCK, "<light_purple><bold>Replays</bold>", "<gray>Watch recent games again.", "", "<yellow>Click to open"), c -> plugin().replays().menu(p, 0));
        }
        m.open(p);
    }

    private static Material categoryIcon(String cat) {
        return switch (cat) {
            case "PvP" -> Material.IRON_SWORD;
            case "Minigames" -> Material.SLIME_BALL;
            case "Realms" -> Material.GRASS_BLOCK;
            default -> Material.BRICKS;
        };
    }

    private static void gameClick(Player p, Game g, org.bukkit.event.inventory.ClickType c) {
        if (c.isShiftClick() && g.usesMaps()) { p.closeInventory(); plugin().quickPlay(p, g); return; }
        if (c.isRightClick()) {
            if (!g.rightClick(p)) plugin().leaderboards().open(p, g);
            return;
        }
        GameFlow.open(p, g);
    }

    // ---------------------------------------------------------------- map lists

    static ItemStack mapItem(Player p, GameMap map, Game g) {
        List<String> lore = new ArrayList<>();
        lore.add("<gray>By <white>" + map.authorName);
        if (map.verified) lore.add("<aqua>✔ Jace Verified");
        lore.add("<gray>Played <white>" + map.plays + "</white> times");
        if (g != null) for (String l : g.mapInfo(map)) lore.add(l);
        lore.add("");
        lore.add("<yellow>Click to play!");
        if (p.hasPermission("jaceworlds.verify")) lore.add("<dark_aqua>Right-click: " + (map.verified ? "remove Jace Verified" : "make Jace Verified"));
        ItemStack it = Menu.item(g == null ? Material.MAP : g.icon(), (map.verified ? "<aqua>" : "<white>") + map.name, lore.toArray(String[]::new));
        if (map.verified) it.editMeta(m -> m.setEnchantmentGlintOverride(true));
        return it;
    }

    static void maps(Player p, Game g, boolean community, int page) {
        List<GameMap> list = community ? plugin().maps().community(g.id(), p) : plugin().maps().verified(g.id());
        int per = 45, pages = Math.max(1, (list.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>" + g.name() + (community ? " · Community maps" : " · Jace Verified maps"));
        int start = page * per;
        for (int i = 0; i < per && start + i < list.size(); i++) {
            GameMap map = list.get(start + i);
            m.button(i, mapItem(p, map, g), c -> {
                if (c == ClickType.RIGHT && p.hasPermission("jaceworlds.verify")) {
                    setVerified(p, map, !map.verified);
                    maps(p, g, community, 0);
                    return;
                }
                p.closeInventory();
                plugin().maker().play(p, map);
            });
        }
        if (list.isEmpty()) {
            m.button(22, Menu.item(Material.GLASS_PANE, community ? "<gray>No community maps yet" : "<gray>No Jace Verified maps yet",
                    community ? "<gray>Make one with the Map Maker!" : "<gray>Try the community maps below,", community ? "" : "<gray>or make your own."), null);
        }
        final int pg = page;
        m.button(45, back(), c -> selector(p));
        if (page > 0) m.button(48, Menu.item(Material.PAPER, "<gray>Previous page"), c -> maps(p, g, community, pg - 1));
        if (page < pages - 1) m.button(50, Menu.item(Material.PAPER, "<gray>Next page"), c -> maps(p, g, community, pg + 1));
        m.button(49, community
                ? Menu.item(Material.DIAMOND, "<aqua><bold>Jace Verified maps</bold>", "<gray>The best maps, picked by the owner.")
                : Menu.item(Material.PLAYER_HEAD, "<gold><bold>Community maps</bold>", "<gray>Maps made by players.", "<gray>The best ones become Jace Verified!"),
                c -> maps(p, g, !community, 0));
        m.button(53, Menu.item(Material.BRICKS, "<gold>Make a " + g.name() + " map"), c -> newMap(p, g));
        m.button(47, Menu.item(Material.NETHER_STAR, "<aqua><bold>Quick Play", "<gray>Jump straight into a game", "<gray>on a Jace Verified map."),
                c -> { p.closeInventory(); plugin().quickPlay(p, g); });
        m.open(p);
    }

    static void setVerified(Player p, GameMap map, boolean on) {
        if (on && (!map.published || !map.visibility.equals("public"))) { Msg.error(p, "Only maps published for everyone (Public) can be Jace Verified."); return; }
        map.verified = on;
        map.save();
        Msg.ok(p, (on ? "Made <white><n></white> Jace Verified." : "<white><n></white> isn't Jace Verified any more."), Msg.p("n", map.name));
        plugin().getLogger().info(p.getName() + (on ? " verified " : " unverified ") + "map " + map.name + " (" + map.id + ").");
        Player author = Bukkit.getPlayer(map.author);
        if (on && author != null && !author.equals(p)) {
            Msg.send(author, "<aqua><bold>Your map <white><n></white> is now Jace Verified!</bold> <gray>It shows in the main map menu.", Msg.p("n", map.name));
        }
    }

    // ---------------------------------------------------------------- Map Maker

    /** Draws the Map Maker layout: your maps as labeled rows (or a grid when there are many), then New map / Build together. */
    public static com.jace.core.Screen makerScreen(List<String> names, List<String> notes, String count) {
        var L = com.jace.core.Screen.Look.NORMAL;
        com.jace.core.Screen sc = com.jace.core.Screen.of(5).header("Map Maker - your maps " + count);
        if (names.isEmpty()) {
            sc.center(0, com.jace.core.Screen.WIDTH, com.jace.core.Screen.y(1) + 4, "You haven't made any maps yet", com.jace.core.Screen.LABEL);
            sc.center(0, com.jace.core.Screen.WIDTH, com.jace.core.Screen.y(2) + 4, "Click New map to start one!", com.jace.core.Screen.SOFT);
        } else if (names.size() <= 4) {
            for (int r = 0; r < names.size(); r++) listRow(sc, r, 0, 8, names.get(r), notes.get(r), L);
        } else {
            for (int i = 0; i < Math.min(36, names.size()); i++) sc.tile(i / 9, i % 9, L);
        }
        sc.center(0, com.jace.core.Screen.WIDTH, com.jace.core.Screen.y(4) + 4, "Click: build - Right-click: play", com.jace.core.Screen.SOFT);
        // Under the rows (no icons there), so the menu sits in the middle of the window.
        sc.lowerBar(5, 0, 1, "Back", L);
        sc.lowerBar(5, 2, 5, "New map", com.jace.core.Screen.Look.ACTIVE);
        sc.lowerBar(5, 6, 8, "Together", L);
        return sc;
    }

    /** A wide button over row r, columns c0..c1, with the item icon at c0 and the label written after it. */
    static void listRow(com.jace.core.Screen sc, int r, int c0, int c1, String label, String note, com.jace.core.Screen.Look look) {
        sc.row(r, c0, c1, label, note, look);
    }

    static void oldListRow(com.jace.core.Screen sc, int r, int c0, int c1, String label, String note, com.jace.core.Screen.Look look) {
        int x0 = com.jace.core.Screen.x(c0) - 1, w = (c1 - c0 + 1) * 18;
        sc.button(x0, com.jace.core.Screen.y(r) - 2, w, null, look);
        int tx = com.jace.core.Screen.x(c0) + 19, room = x0 + w - 4 - tx;
        int noteW = note == null ? 0 : Math.min(room / 2, com.jace.core.Screen.width(com.jace.core.Screen.clean(note)));
        if (noteW > 0) sc.text(x0 + w - 4 - noteW, com.jace.core.Screen.y(r) + 4, noteW, note, com.jace.core.Screen.BUTTON_OFF);
        sc.text(tx, com.jace.core.Screen.y(r) + 4, room - noteW - (noteW > 0 ? 6 : 0), label,
                look == com.jace.core.Screen.Look.ACTIVE ? com.jace.core.Screen.BUTTON_ACTIVE : com.jace.core.Screen.BUTTON);
    }

    static void maker(Player p) {
        List<GameMap> mine = plugin().maps().madeBy(p.getUniqueId());
        long max = plugin().getConfig().getLong("maps.max-per-player", 3);
        boolean unlimited = p.hasPermission("jaceworlds.maps.unlimited");
        List<ItemStack> icons = new ArrayList<>();
        List<java.util.function.Consumer<ClickType>> clicks = new ArrayList<>();
        List<String> names = new ArrayList<>(), notes = new ArrayList<>();
        for (GameMap map : mine) {
            Game g = plugin().game(map.game);
            List<String> lore = new ArrayList<>();
            lore.add("<gray>Game: <white>" + (g == null ? map.game : g.name()));
            lore.add(map.verified ? "<aqua>✔ Jace Verified" : map.published ? "<green>Published: " + visibilityName(map.visibility) : map.cleared ? "<yellow>Not published yet <green>(beaten)" : "<yellow>Not published yet");
            if (!map.author.equals(p.getUniqueId())) lore.add("<gray>You're a builder (made by " + map.authorName + ")");
            lore.add("<gray>Played <white>" + map.plays + "</white> times");
            lore.add("");
            lore.add("<yellow>Click to build");
            lore.add("<yellow>Right-click to play it");
            icons.add(Menu.item(g == null ? Material.MAP : g.icon(), "<white>" + map.name, lore.toArray(String[]::new)));
            clicks.add(c -> {
                p.closeInventory();
                if (c == ClickType.RIGHT) plugin().maker().play(p, map);
                else plugin().maker().edit(p, map);
            });
            names.add(map.name);
            notes.add((g == null ? map.game : g.name()) + (map.verified ? " - Verified" : map.published ? " - Public" : " - Draft"));
        }
        int open = plugin().maps().openToBuild(p).size();
        ItemStack together = Menu.item(Material.BRICKS, "<gold><bold>Build together</bold>", "<gray>Maps your friends (or anyone)", "<gray>opened for building.",
                "<white>" + open + "</white> <gray>open to you right now.");
        ItemStack add = Menu.item(Material.EMERALD, "<green><bold>+ New map</bold>",
                "<gray>Pick a game, name it, and start building.",
                unlimited ? "" : "<gray>You can make <white>" + max + "</white> maps.");
        if (Menu.fancy(p)) {
            String count = unlimited ? "(" + mine.size() + ")" : "(" + plugin().maps().ownedBy(p.getUniqueId()) + "/" + max + ")";
            Menu m = new Menu(5, makerScreen(names, notes, count));
            if (mine.size() <= 4) {
                for (int r = 0; r < mine.size(); r++) m.area(r * 9, Menu.rect(r, 0, r, 8), icons.get(r), clicks.get(r));
            } else {
                for (int i = 0; i < Math.min(36, mine.size()); i++) m.button(i, icons.get(i), clicks.get(i));
            }
            m.lower(0, 1, c -> selector(p));
            m.lower(2, 5, c -> chooseGame(p));
            m.lower(6, 8, c -> buildTogether(p));
            m.open(p);
            return;
        }
        Menu m = new Menu(6, "<dark_gray>Map Maker · your maps");
        for (int i = 0; i < Math.min(45, mine.size()); i++) m.button(i, icons.get(i), clicks.get(i));
        if (mine.isEmpty()) m.button(22, Menu.item(Material.GLASS_PANE, "<gray>You haven't made any maps yet"), null);
        m.button(45, back(), c -> selector(p));
        m.button(51, together, c -> buildTogether(p));
        m.button(49, add, c -> chooseGame(p));
        m.open(p);
    }

    static void buildTogether(Player p) {
        List<GameMap> list = plugin().maps().openToBuild(p);
        Menu m = new Menu(6, "<dark_gray>Map Maker · Build together");
        for (int i = 0; i < Math.min(45, list.size()); i++) {
            GameMap map = list.get(i);
            Game g = plugin().game(map.game);
            org.bukkit.World w = Bukkit.getWorld(map.worldName);
            int here = w == null ? 0 : w.getPlayers().size();
            m.button(i, Menu.item(g == null ? Material.MAP : g.icon(), "<white>" + map.name,
                    "<gray>Game: <white>" + (g == null ? map.game : g.name()),
                    "<gray>Made by <white>" + map.authorName,
                    "<gray>Open to: <white>" + (map.collab.equals("anyone") ? "anyone" : "friends"),
                    here > 0 ? "<green>" + here + " building now" : "<gray>Nobody building right now",
                    "", "<yellow>Click to help build"), c -> {
                p.closeInventory();
                plugin().maker().edit(p, map);
                Player owner = Bukkit.getPlayer(map.author);
                if (owner != null && !owner.equals(p)) Msg.send(owner, "<gold><n></gold> <gray>joined in building your map <white><m></white>.", Msg.p("n", p.getName()), Msg.p("m", map.name));
            });
        }
        if (list.isEmpty()) m.button(22, Menu.item(Material.GLASS_PANE, "<gray>No maps open to you yet",
                "<gray>When a friend sets their map to", "<gray><white>Build together</white>, it shows here."), null);
        m.button(45, back(), c -> maker(p));
        m.open(p);
    }

    /** Every game that uses maps, so a new map can be for any of them (pages of 28 if there are lots). */
    static void chooseGame(Player p) { chooseGame(p, 0); }

    static void chooseGame(Player p, int page) {
        List<Game> list = new java.util.ArrayList<>();
        for (Game g : plugin().games()) if (g.usesMaps()) list.add(g);
        int per = 28, pages = Math.max(1, (list.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        int rows = list.size() <= 7 ? 3 : list.size() <= 14 ? 4 : list.size() <= 21 ? 5 : 6;
        Menu m = new Menu(rows, "<dark_gray>New map: which game?" + (pages > 1 ? " (" + (page + 1) + "/" + pages + ")" : ""));
        int i = 0;
        for (Game g : list.subList(page * per, Math.min(list.size(), page * per + per))) {
            int slot = 10 + (i / 7) * 9 + i % 7;
            m.button(slot, Menu.item(g.icon(), "<green>" + g.name(), "<gray>Make a " + g.name() + " map"), c -> newMap(p, g));
            i++;
        }
        int last = (rows - 1) * 9;
        if (list.isEmpty()) m.button(13, Menu.item(Material.BARRIER, "<gray>No games that use maps are installed"), null);
        m.button(last, back(), c -> maker(p));
        final int at = page;
        if (page > 0) m.button(last + 3, Menu.item(Material.ARROW, "<yellow>Previous page"), c -> chooseGame(p, at - 1));
        if (page < pages - 1) m.button(last + 5, Menu.item(Material.ARROW, "<yellow>Next page"), c -> chooseGame(p, at + 1));
        m.open(p);
    }

    static void newMap(Player p, Game g) {
        long max = plugin().getConfig().getLong("maps.max-per-player", 3);
        if (!p.hasPermission("jaceworlds.maps.unlimited") && plugin().maps().ownedBy(p.getUniqueId()) >= max) {
            Msg.error(p, "You already have " + max + " maps. Delete one first (Map Settings → Delete).");
            return;
        }
        if (JaceWorlds.mapImporter == null) { nameNewMap(p, g, false); return; }
        Menu m = new Menu(3, "<dark_gray>New " + g.name() + " map: start from?");
        m.button(11, Menu.item(Material.WHITE_CONCRETE, "<green><bold>Empty map", "<gray>An empty sky with a small", "<gray>platform to start building on."), c -> nameNewMap(p, g, false));
        m.button(15, Menu.item(Material.FILLED_MAP, "<gold><bold>Import a world", "<gray>Upload a world you already have", "<gray>(singleplayer or another server)", "<gray>as a .zip, and build on it."), c -> nameNewMap(p, g, true));
        m.button(18, back(), c -> chooseGame(p));
        m.open(p);
    }

    private static void nameNewMap(Player p, Game g, boolean imported) {
        p.closeInventory();
        plugin().maker().ask(p, "<gold>What's your new " + g.name() + " map called?", name -> {
            String clean = name.replaceAll("[<>]", "").trim();
            if (clean.isEmpty() || clean.length() > 32) { Msg.error(p, "Use 1 to 32 characters."); return; }
            if (imported) { JaceWorlds.mapImporter.link(p, g, clean); return; }
            GameMap map = plugin().maps().create(g, clean, p);
            Msg.ok(p, "Made <white><n></white>! Taking you there...", Msg.p("n", clean));
            plugin().maker().edit(p, map);
        });
    }

    // ---------------------------------------------------------------- settings for the map being built

    static void settings(Player p, GameMap map) {
        Game g = plugin().game(map.game);
        boolean owner = map.author.equals(p.getUniqueId()) || p.hasPermission("jaceworlds.admin");
        List<String> problems = g == null ? List.of("The game " + map.game + " isn't installed.") : g.problems(map);
        Menu m = new Menu(4, "<dark_gray>Map Settings · " + map.name);

        List<String> pub = new ArrayList<>();
        if (map.published) {
            pub.add(map.verified ? "<aqua>✔ Jace Verified" : "<green>Published: " + visibilityName(map.visibility));
            pub.add("");
            pub.add("<yellow>Click to change who can play it");
        } else if (!problems.isEmpty()) {
            pub.add("<red>Not ready yet:");
            for (String s : problems) pub.add("<gray>• " + s);
        } else if (!map.cleared) {
            pub.add("<yellow>Beat it first!");
            pub.add("<gray>To publish, " + (g == null ? "beat it" : g.beatHow()) + ".");
            pub.add("<gray>Use <white>Test play</white> (diamond boots).");
        } else {
            pub.add("<green>✔ You beat it. Ready to publish!");
            pub.add("");
            pub.add("<yellow>Click to publish");
        }
        m.button(10, Menu.item(map.published ? Material.LIME_DYE : problems.isEmpty() && map.cleared ? Material.GREEN_CONCRETE : Material.GRAY_DYE,
                map.published ? "<green><bold>Published</bold>" : "<white><bold>Publish</bold>", pub.toArray(String[]::new)), c -> publish(p, map));
        m.button(11, Menu.item(Material.RED_BED, "<white><bold>Set spawn here</bold>", "<gray>Where players start on this map."), c -> {
            map.setSpawn(p.getLocation());
            Msg.ok(p, "Map spawn set to where you're standing.");
            p.closeInventory();
        });
        m.button(12, Menu.item(Material.NAME_TAG, "<white><bold>Rename</bold>", "<gray>Now: <white>" + map.name), c -> {
            if (!owner) { Msg.error(p, "Only " + map.authorName + " can rename it."); return; }
            plugin().maker().ask(p, "<gold>New name for the map?", name -> {
                String clean = name.replaceAll("[<>]", "").trim();
                if (clean.isEmpty() || clean.length() > 32) { Msg.error(p, "Use 1 to 32 characters."); return; }
                map.name = clean;
                map.save();
                Msg.ok(p, "Renamed to <white><n></white>.", Msg.p("n", clean));
            });
        });
        List<String> b = new ArrayList<>();
        b.add("<gray>Friends who can build this map:");
        if (map.builders.isEmpty()) b.add("<gray>• nobody yet");
        for (UUID id : map.builders) {
            OfflinePlayer o = Bukkit.getOfflinePlayer(id);
            b.add("<gray>• <white>" + (o.getName() == null ? id.toString().substring(0, 8) : o.getName()));
        }
        b.add("");
        b.add("<yellow>Click to add someone");
        b.add("<yellow>Right-click to remove someone");
        m.button(13, Menu.item(Material.PLAYER_HEAD, "<white><bold>Builders</bold>", b.toArray(String[]::new)), c -> {
            if (!owner) { Msg.error(p, "Only " + map.authorName + " can change builders."); return; }
            boolean add = c != ClickType.RIGHT;
            plugin().maker().ask(p, add ? "<gold>Who should be able to build this map?" : "<gold>Who should stop building this map?", name -> {
                OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(name);
                if (o == null) { Msg.error(p, name + " hasn't joined the server."); return; }
                if (add) {
                    map.builders.add(o.getUniqueId());
                    Msg.ok(p, "<white><n></white> can build this map now.", Msg.p("n", o.getName()));
                    if (o.getPlayer() != null) Msg.send(o.getPlayer(), "<gold><a></gold> added you as a builder on the map <white><m></white>. Open the Map Maker to build it.",
                            Msg.p("a", p.getName()), Msg.p("m", map.name));
                } else {
                    map.builders.remove(o.getUniqueId());
                    Msg.ok(p, "<white><n></white> can't build this map any more.", Msg.p("n", o.getName()));
                }
                map.save();
            });
        });
        String co = map.collab;
        m.button(20, Menu.item(co.equals("off") ? Material.GRAY_DYE : co.equals("friends") ? Material.YELLOW_DYE : Material.LIME_DYE,
                "<white><bold>Build together: " + (co.equals("off") ? "<gray>Off" : co.equals("friends") ? "<yellow>Friends" : "<green>Anyone"),
                "<gray>Let others join in building", "<gray>from the Map Maker's", "<gray><white>Build together</white> list.", "",
                "<gray>Off → Friends → Anyone", "<yellow>Click to change"), c -> {
            if (!map.author.equals(p.getUniqueId()) && !p.hasPermission("jaceworlds.admin")) { Msg.error(p, "Only " + map.authorName + " can change that."); return; }
            map.collab = co.equals("off") ? "friends" : co.equals("friends") ? "anyone" : "off";
            map.save();
            Msg.ok(p, switch (map.collab) {
                case "friends" -> "Your friends can now join in building this map (Map Maker → Build together).";
                case "anyone" -> "Anyone can now join in building this map (Map Maker → Build together).";
                default -> "Build together is off. Only you and your builders can build it.";
            });
            settings(p, map);
        });
        m.button(14, Menu.item(Material.ENDER_PEARL, "<white><bold>Go to the map spawn</bold>"), c -> { p.closeInventory(); p.teleportAsync(map.spawn()); });
        m.button(15, Menu.item(Material.DIAMOND_BOOTS, "<green><bold>Try it out</bold>", "<gray>Play your map, then come right back", "<gray>here to keep building.",
                "<gray>To publish: " + (g == null ? "beat it" : g.beatHow()) + ".", map.cleared ? "<green>✔ Beaten" : "<yellow>Not beaten yet",
                "", "<dark_gray>Shortcut: sneak + right-click the star"), c -> {
            p.closeInventory();
            plugin().maker().test(p, map);
        });
        if (map.published && map.visibility.equals("friends")) {
            List<String> inv = new ArrayList<>();
            inv.add("<gray>Friends who can play this map:");
            if (map.invited.isEmpty()) inv.add("<gray>• nobody yet");
            for (UUID id : map.invited) {
                OfflinePlayer o = Bukkit.getOfflinePlayer(id);
                inv.add("<gray>• <white>" + (o.getName() == null ? id.toString().substring(0, 8) : o.getName()));
            }
            inv.add("");
            inv.add("<yellow>Click to invite someone");
            inv.add("<yellow>Right-click to un-invite someone");
            m.button(22, Menu.item(Material.WRITABLE_BOOK, "<white><bold>Invited friends</bold>", inv.toArray(String[]::new)), c -> {
                if (!owner) { Msg.error(p, "Only " + map.authorName + " can change invites."); return; }
                if (c == ClickType.RIGHT) askUninvite(p, map); else inviteChoice(p, map);
            });
        }
        m.button(16, Menu.item(Material.OAK_DOOR, "<white><bold>Back to the lobby</bold>", "<gray>Your building stuff is kept for next time."), c -> {
            p.closeInventory();
            plugin().toLobby(p);
        });
        if (owner) {
            m.button(31, Menu.item(Material.TNT, "<red><bold>Delete map</bold>", "<gray>Asks first. The owner can bring it back."), c -> confirmDelete(p, map));
        }
        if (MapExport.mayExport(p, map)) {
            m.button(29, Menu.item(Material.CHEST_MINECART, "<gold><bold>Export map</bold>", "<gray>Download this map as a .zip:", "<gray>the world (opens in singleplayer)", "<gray>plus its game setup."), c -> {
                p.closeInventory();
                MapExport.export(plugin(), p, map);
            });
        }
        m.open(p);
    }

    static String visibilityName(String v) {
        return switch (v) { case "friends" -> "invited friends only"; case "private" -> "private (only you and your builders)"; default -> "everyone (Community maps)"; };
    }

    /** /publish and the Publish button: checks the map is ready and beaten, then asks who can play it. */
    static void publish(Player p, GameMap map) {
        Game g = plugin().game(map.game);
        boolean owner = map.author.equals(p.getUniqueId()) || p.hasPermission("jaceworlds.admin");
        if (!owner) { Msg.error(p, "Only " + map.authorName + " can publish this map."); return; }
        if (!map.published) {
            List<String> problems = g == null ? List.of("The game " + map.game + " isn't installed.") : g.problems(map);
            if (!problems.isEmpty()) { Msg.error(p, "Not ready yet: " + String.join(" ", problems)); return; }
            if (!map.cleared) {
                p.closeInventory();
                Msg.error(p, "Beat your map first: " + (g == null ? "beat it" : g.beatHow()) + ". Use Test play in the Map Settings star.");
                return;
            }
        }
        Menu m = new Menu(3, "<dark_gray>Who can play " + map.name + "?");
        m.button(11, Menu.item(Material.LIME_CONCRETE, "<green><bold>Public", "<gray>Everyone can find it in", "<gray>Community maps.",
                map.published && map.visibility.equals("public") ? "<green>✔ Now" : ""), c -> setVisibility(p, map, "public"));
        m.button(13, Menu.item(Material.YELLOW_CONCRETE, "<yellow><bold>Invited friends", "<gray>Only players you invite", "<gray>(and your builders) can play it.",
                map.published && map.visibility.equals("friends") ? "<green>✔ Now" : ""), c -> setVisibility(p, map, "friends"));
        m.button(15, Menu.item(Material.RED_CONCRETE, "<red><bold>Private", "<gray>Only you and your builders", "<gray>can play it.",
                map.published && map.visibility.equals("private") ? "<green>✔ Now" : ""), c -> setVisibility(p, map, "private"));
        if (map.published) m.button(22, Menu.item(Material.BARRIER, "<gray><bold>Unpublish", "<gray>Hide it until you publish again."), c -> {
            map.published = false;
            map.verified = false;
            map.save();
            p.closeInventory();
            Msg.ok(p, "Unpublished. It's hidden until you publish it again.");
        });
        m.button(18, back(), c -> settings(p, map));
        m.open(p);
    }

    static void setVisibility(Player p, GameMap map, String v) {
        boolean first = !map.published;
        map.published = true;
        map.visibility = v;
        if (!v.equals("public")) map.verified = false;   // only public maps can be Jace Verified
        map.save();
        p.closeInventory();
        switch (v) {
            case "friends" -> {
                Msg.ok(p, (first ? "Published" : "Changed") + " for <white>invited friends</white>. Invite more any time in Map Settings or with /map invite <name>.");
                if (map.invited.isEmpty()) inviteChoice(p, map);
            }
            case "private" -> Msg.ok(p, (first ? "Published" : "Changed") + " as <white>private</white>: only you and your builders can play it.");
            default -> Msg.ok(p, (first ? "Published" : "Changed") + "! It's in <white>Community maps</white> for everyone. The owner can make it <aqua>Jace Verified</aqua>.");
        }
        plugin().getLogger().info(p.getName() + " published map " + map.name + " (" + map.id + ") as " + v + ".");
    }

    /** Invite all your friends at once, or type names. */
    static void inviteChoice(Player p, GameMap map) {
        java.util.Set<UUID> friends = com.jace.core.Hooks.friends.of(p.getUniqueId());
        Menu m = new Menu(3, "<dark_gray>Invite who?");
        m.button(11, Menu.item(Material.PLAYER_HEAD, "<green><bold>Invite all my friends", "<gray>You have <white>" + friends.size() + "</white> friends.",
                friends.isEmpty() ? "<gray>Add friends with /friend add" : ""), c -> {
            p.closeInventory();
            if (friends.isEmpty()) { Msg.error(p, "You don't have any friends added yet. Use /friend add <name>, or type names instead."); return; }
            map.invited.addAll(friends);
            map.save();
            Msg.ok(p, "Invited all " + friends.size() + " of your friends.");
            for (UUID id : friends) {
                Player f = Bukkit.getPlayer(id);
                if (f != null) Msg.send(f, "<gold><a></gold> invited you to play their map <white><m></white>! Find it in the game's Community maps.",
                        Msg.p("a", p.getName()), Msg.p("m", map.name));
            }
        });
        m.button(15, Menu.item(Material.NAME_TAG, "<white><bold>Type names", "<gray>Invite certain players"), c -> askInvite(p, map));
        m.open(p);
    }

    static void askInvite(Player p, GameMap map) {
        plugin().maker().ask(p, "<gold>Who do you want to invite to <white>" + map.name + "</white>? <gray>(names, separated by spaces)", text -> {
            for (String name : text.split("[ ,]+")) invite(p, map, name, true);
        });
    }

    static void askUninvite(Player p, GameMap map) {
        plugin().maker().ask(p, "<gold>Who should stop being invited?", text -> { for (String name : text.split("[ ,]+")) invite(p, map, name, false); });
    }

    static void invite(Player p, GameMap map, String name, boolean add) {
        if (name.isBlank()) return;
        OfflinePlayer o = Bukkit.getOfflinePlayerIfCached(name);
        if (o == null) { Msg.error(p, name + " hasn't joined the server."); return; }
        if (add) {
            map.invited.add(o.getUniqueId());
            Msg.ok(p, "Invited <white><n></white>.", Msg.p("n", o.getName()));
            if (o.getPlayer() != null) Msg.send(o.getPlayer(), "<gold><a></gold> invited you to play their map <white><m></white>! Find it in the game's Community maps.",
                    Msg.p("a", p.getName()), Msg.p("m", map.name));
        } else {
            map.invited.remove(o.getUniqueId());
            Msg.ok(p, "<white><n></white> isn't invited any more.", Msg.p("n", o.getName()));
        }
        map.save();
    }

    static void confirmDelete(Player p, GameMap map) {
        Menu m = new Menu(3, "<dark_red>Delete " + map.name + "?");
        m.button(11, Menu.item(Material.RED_CONCRETE, "<red><bold>Yes, delete it"), c -> {
            p.closeInventory();
            String name = map.name;
            if (plugin().maps().delete(map)) Msg.ok(p, "Deleted <white><n></white>.", Msg.p("n", name));
            else Msg.error(p, "Couldn't delete it right now. Try again in a moment.");
        });
        m.button(15, Menu.item(Material.LIME_CONCRETE, "<green><bold>No, keep it"), c -> settings(p, map));
        m.open(p);
    }
}
