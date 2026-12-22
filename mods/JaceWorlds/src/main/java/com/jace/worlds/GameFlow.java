package com.jace.worlds;

import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

/**
 * The same menu style for every game: pick a mode (1v1, 2v2...), then "play with bots?", then the maps that fit,
 * with a big Quick Play button. Steps a game doesn't need are skipped. Right-clicking a game shows the player's stats.
 */
public final class GameFlow {
    private GameFlow() { }

    private static JaceWorlds plugin() { return JaceWorlds.get(); }

    /** Opens the game's menu (or joins straight away for games without maps). */
    public static void open(Player p, Game g) {
        click(p);
        if (!g.usesMaps()) { p.closeInventory(); g.join(p); return; }
        if (g.pvp()) combat(p, g);
        else afterCombat(p, g);
    }

    static void afterCombat(Player p, Game g) {
        if (g.modes().isEmpty() && !g.pickMaps(null)) { g.startMode(p, null); return; }   // e.g. Parkour: "one map or a bundle?" first
        if (!g.modes().isEmpty()) modes(p, g);
        else if (g.hasBots()) bots(p, g, null);
        else maps(p, g, null, BotLevel.NONE, false, 0);
    }

    // ---------------------------------------------------------------- step 0: PvP style (fighting games)

    public static void combat(Player p, Game g) {
        Menu m = new Menu(4, "<dark_gray>" + g.name() + " · Pick your PvP");
        boolean classic = Combat.classic(p);
        ItemStack modern = Menu.item(Material.NETHERITE_SWORD, "<aqua><bold>Modern PvP</bold> <gray>(26.3)",
                "<gray>Wait for the attack cooldown,", "<gray>sweeping hits, timing matters.", "",
                "<gray>Playing now with this: <white>" + g.playing(), "", classic ? "<yellow>Click to pick!" : "<green>Your last pick. <yellow>Click to play!");
        ItemStack old = Menu.item(Material.GOLDEN_SWORD, "<gold><bold>Classic PvP</bold> <gray>(1.8)",
                "<gray>No cooldown: click as fast", "<gray>as you can. No sweeping.", "",
                !classic ? "<yellow>Click to pick!" : "<green>Your last pick. <yellow>Click to play!");
        (classic ? old : modern).editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        ItemStack which = Menu.item(Material.BOOK, "<white><bold>Which one?",
                "<gray>Rounds only mix players who", "<gray>picked the same PvP style.", "<gray>Quick Play uses your last pick.");
        if (Menu.fancy(p)) { FancyFlow.combat(p, g, modern, old, which); return; }
        m.button(11, modern, c -> { click(p); Combat.choose(p, false); afterCombat(p, g); });
        m.button(15, old, c -> { click(p); Combat.choose(p, true); afterCombat(p, g); });
        m.button(13, which, null);
        m.button(27, Menu.item(Material.ARROW, "<gray>Back"), c -> Menus.selector(p));
        m.button(35, statsItem(p, g), c -> stats(p, g));
        m.open(p);
    }

    // ---------------------------------------------------------------- step 1: mode

    public static void modes(Player p, Game g) {
        List<PlayMode> modes = g.modes();
        if (Menu.fancy(p) && modes.size() <= 5) {
            List<FancyFlow.Choice> list = new ArrayList<>();
            for (PlayMode mode : modes) {
                List<String> lore = new ArrayList<>(List.of(mode.description().split("\n")));
                int n = g.playing(mode);
                lore.add("");
                lore.add("<gray>Playing now: <white>" + n);
                lore.add("");
                lore.add("<yellow>Click to pick!");
                list.add(new FancyFlow.Choice(mode.name() + (n > 0 ? " (" + n + " playing)" : ""),
                        Menu.item(mode.icon(), "<green><bold>" + mode.name() + "</bold>", lore.toArray(String[]::new)),
                        c -> { click(p); afterMode(p, g, mode); }));
            }
            FancyFlow.choices(p, g, g.name() + " - Pick a mode", list, () -> { if (g.pvp()) combat(p, g); else Menus.selector(p); },
                    "Quick Play", Menu.item(Material.NETHER_STAR, "<aqua><bold>Quick Play</bold>", "<gray>Jump into the busiest", "<gray>" + g.name() + " game right now."),
                    () -> { p.closeInventory(); plugin().quickPlay(p, g); });
            return;
        }
        int rows = modes.size() > 7 ? 5 : 4;
        Menu m = new Menu(rows, "<dark_gray>" + g.name() + " · Pick a mode");
        int[] slots = modes.size() <= 4 ? new int[] {10, 12, 14, 16} : modes.size() <= 7 ? new int[] {10, 11, 12, 13, 14, 15, 16}
                : new int[] {10, 11, 12, 13, 14, 15, 16, 19, 20, 21, 22, 23, 24, 25};
        for (int i = 0; i < modes.size() && i < slots.length; i++) {
            PlayMode mode = modes.get(i);
            List<String> lore = new ArrayList<>(List.of(mode.description().split("\n")));
            lore.add("");
            int n = g.playing(mode);
            lore.add("<gray>Playing now: <white>" + n);
            lore.add("");
            lore.add("<yellow>Click to pick!");
            m.button(slots[i], Menu.item(mode.icon(), "<green><bold>" + mode.name() + "</bold>", lore.toArray(String[]::new)), c -> {
                click(p);
                afterMode(p, g, mode);
            });
        }
        int last = rows * 9;
        m.button(last - 9, Menu.item(Material.ARROW, "<gray>Back"), c -> { if (g.pvp()) combat(p, g); else Menus.selector(p); });
        m.button(last - 5, Menu.item(Material.NETHER_STAR, "<aqua><bold>Quick Play</bold>", "<gray>Jump into the busiest", "<gray>" + g.name() + " game right now."),
                c -> { p.closeInventory(); plugin().quickPlay(p, g); });
        m.button(last - 1, statsItem(p, g), c -> stats(p, g));
        m.open(p);
    }

    /** After picking a mode: bots, the map list, or (modes that start by themselves) straight in. */
    static void afterMode(Player p, Game g, PlayMode mode) {
        if (!g.pickMaps(mode)) { p.closeInventory(); g.startMode(p, mode); return; }
        if (g.hasBots()) bots(p, g, mode); else maps(p, g, mode, BotLevel.NONE, false, 0);
    }

    // ---------------------------------------------------------------- step 2: bots?

    public static void bots(Player p, Game g, PlayMode mode) {
        if (Menu.fancy(p)) {
            List<FancyFlow.Choice> list = new ArrayList<>();
            ItemStack head = Menu.item(Material.PLAYER_HEAD, "<green><bold>Real players only</bold>", "<gray>Join a round with other players.",
                    "<gray>It starts when enough people join.", "", "<yellow>Click to pick!");
            head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(p); });
            list.add(new FancyFlow.Choice("Real players only", head, c -> { click(p); maps(p, g, mode, BotLevel.NONE, false, 0); }));
            Material[] icons = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD};
            String[] about = {"<gray>Relaxed bots. Good for learning.", "<gray>Bots that play like normal players.", "<gray>Fast, tough bots. Good luck!"};
            BotLevel[] levels = {BotLevel.EASY, BotLevel.NORMAL, BotLevel.HARD};
            for (int i = 0; i < 3; i++) {
                BotLevel lv = levels[i];
                list.add(new FancyFlow.Choice("Bots: " + lv.nice(), Menu.item(icons[i], "<gold><bold>Bots: " + lv.nice() + "</bold>", about[i],
                        "<gray>Bots fill every empty place,", "<gray>on the other teams and yours.", "<dark_gray>Doesn't count for stats.", "", "<yellow>Click to pick!"),
                        c -> { click(p); maps(p, g, mode, lv, false, 0); }));
            }
            FancyFlow.choices(p, g, g.name() + (mode == null ? "" : " - " + mode.name()) + " - Bots?", list,
                    () -> { if (!g.modes().isEmpty()) modes(p, g); else if (g.pvp()) combat(p, g); else Menus.selector(p); }, null, null, null);
            return;
        }
        Menu m = new Menu(4, "<dark_gray>" + g.name() + (mode == null ? "" : " · " + mode.name()) + " · Play with bots?");
        m.button(11, Menu.item(Material.PLAYER_HEAD, "<green><bold>Real players only</bold>", "<gray>Join a round with other players.",
                "<gray>It starts when enough people join.", "", "<yellow>Click to pick!"), c -> { click(p); maps(p, g, mode, BotLevel.NONE, false, 0); });
        Material[] icons = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD};
        String[] about = {"<gray>Relaxed bots. Good for learning.", "<gray>Bots that play like normal players.", "<gray>Fast, tough bots. Good luck!"};
        BotLevel[] levels = {BotLevel.EASY, BotLevel.NORMAL, BotLevel.HARD};
        for (int i = 0; i < 3; i++) {
            BotLevel lv = levels[i];
            m.button(13 + i, Menu.item(icons[i], "<gold><bold>Bots: " + lv.nice() + "</bold>", about[i],
                    "<gray>Bots fill every empty place,", "<gray>on the other teams and yours.", "<dark_gray>Doesn't count for stats.", "", "<yellow>Click to pick!"),
                    c -> { click(p); maps(p, g, mode, lv, false, 0); });
        }
        m.button(27, Menu.item(Material.ARROW, "<gray>Back"), c -> { if (!g.modes().isEmpty()) modes(p, g); else if (g.pvp()) combat(p, g); else Menus.selector(p); });
        m.button(35, statsItem(p, g), c -> stats(p, g));
        m.open(p);
    }

    // ---------------------------------------------------------------- step 3: maps + Quick Play

    public static void maps(Player p, Game g, PlayMode mode, BotLevel bots, boolean community, int page) {
        List<GameMap> all = community ? plugin().maps().community(g.id(), p) : plugin().maps().verified(g.id());
        List<GameMap> list = mode == null ? all : all.stream().filter(map -> g.fits(map, mode)).toList();
        String what = (g.pvp() ? (Combat.classic(p) ? " · 1.8" : " · 26.3") : "") + (mode == null ? "" : " · " + mode.name()) + (bots == BotLevel.NONE ? "" : " · " + bots.nice() + " bots");
        if (Menu.fancy(p)) {
            ItemStack toggle = community
                    ? Menu.item(Material.DIAMOND, "<aqua><bold>Jace Verified maps</bold>", "<gray>The best maps, picked by the owner.")
                    : Menu.item(Material.PLAYER_HEAD, "<gold><bold>Community maps</bold>", "<gray>Maps made by players.", "<gray>The best ones become Jace Verified!");
            ItemStack qp = Menu.item(Material.NETHER_STAR, "<aqua><bold>QUICK PLAY</bold>", "<gray>Jump straight in" + (mode == null ? "" : " (" + mode.name() + ")"),
                    bots == BotLevel.NONE ? "<gray>with other players." : "<gray>with " + bots.nice() + " bots.", "", "<yellow>Click to play!");
            Runnable back = () -> {
                if (g.hasBots()) bots(p, g, mode);
                else if (!g.modes().isEmpty()) modes(p, g);
                else if (g.pvp()) combat(p, g);
                else Menus.selector(p);
            };
            FancyFlow.maps(p, g, mode, bots, community, page, list, g.name() + what.replace(" · ", " - ") + (community ? " - Community" : ""), back, qp, toggle);
            return;
        }
        // The plain menu's own paging (36 a page); the fancy one above pages by 4 itself.
        int per = 36, pages = Math.max(1, (list.size() + per - 1) / per);
        page = Math.max(0, Math.min(page, pages - 1));
        Menu m = new Menu(6, "<dark_gray>" + g.name() + what);
        int start = page * per;
        for (int i = 0; i < per && start + i < list.size(); i++) {
            GameMap map = list.get(start + i);
            m.button(i, Menus.mapItem(p, map, g), c -> {
                if (c == ClickType.RIGHT && p.hasPermission("jaceworlds.verify")) {
                    Menus.setVerified(p, map, !map.verified);
                    maps(p, g, mode, bots, community, 0);
                    return;
                }
                p.closeInventory();
                plugin().maker().play(p, map, mode, bots);
            });
        }
        if (list.isEmpty()) {
            m.button(22, Menu.item(Material.GLASS_PANE, community ? "<gray>No community maps for this yet" : "<gray>No Jace Verified maps for this yet",
                    "<gray>Try the " + (community ? "Jace Verified" : "community") + " maps,", "<gray>or make your own with the Map Maker."), null);
        }
        for (int s = 36; s < 45; s++) m.button(s, Menu.item(Material.GRAY_STAINED_GLASS_PANE, " "), null);
        final int pg = page;
        m.button(45, Menu.item(Material.ARROW, "<gray>Back"), c -> {
            if (g.hasBots()) bots(p, g, mode);
            else if (!g.modes().isEmpty()) modes(p, g);
            else if (g.pvp()) combat(p, g);
            else Menus.selector(p);
        });
        if (page > 0) m.button(46, Menu.item(Material.PAPER, "<gray>Previous page"), c -> maps(p, g, mode, bots, community, pg - 1));
        m.button(47, community
                ? Menu.item(Material.DIAMOND, "<aqua><bold>Jace Verified maps</bold>", "<gray>The best maps, picked by the owner.")
                : Menu.item(Material.PLAYER_HEAD, "<gold><bold>Community maps</bold>", "<gray>Maps made by players.", "<gray>The best ones become Jace Verified!"),
                c -> maps(p, g, mode, bots, !community, 0));
        ItemStack qp = Menu.item(Material.NETHER_STAR, "<aqua><bold>QUICK PLAY</bold>", "<gray>Jump straight in" + (mode == null ? "" : " (" + mode.name() + ")"),
                bots == BotLevel.NONE ? "<gray>with other players." : "<gray>with " + bots.nice() + " bots.", "", "<yellow>Click to play!");
        qp.editMeta(meta -> meta.setEnchantmentGlintOverride(true));
        m.button(49, qp, c -> { p.closeInventory(); plugin().quickPlay(p, g, mode, bots); });
        if (page < pages - 1) m.button(52, Menu.item(Material.PAPER, "<gray>Next page"), c -> maps(p, g, mode, bots, community, pg + 1));
        m.button(51, statsItem(p, g), c -> stats(p, g));
        m.button(53, Menu.item(Material.BRICKS, "<gold>Make a " + g.name() + " map"), c -> Menus.newMap(p, g));
        m.open(p);
    }

    // ---------------------------------------------------------------- stats

    static ItemStack statsItem(Player p, Game g) {
        ItemStack head = Menu.item(Material.PLAYER_HEAD, "<yellow><bold>Your " + g.name() + " stats</bold>", "<gray>Click to see them.");
        head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(p); });
        return head;
    }

    /** The player's stats for a game. */
    public static void stats(Player p, Game g) {
        click(p);
        List<String> lines = g.stats(p);
        Menu m = new Menu(3, "<dark_gray>" + g.name() + " · Your stats");
        ItemStack head = Menu.item(Material.PLAYER_HEAD, "<yellow><bold>" + p.getName() + "</bold> <gray>· " + g.name(),
                lines.isEmpty() ? new String[] {"<gray>No stats yet. Play a game!"} : lines.toArray(String[]::new));
        head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(p); });
        m.button(13, head, null);
        int slot = 10;
        for (String l : lines) {
            if (slot > 16) break;
            if (slot == 13) slot++;
            m.button(slot++, Menu.item(Material.PAPER, l), null);
        }
        m.button(18, Menu.item(Material.ARROW, "<gray>Back"), c -> Menus.selector(p));
        m.button(22, Menu.item(g.icon(), "<green><bold>Play " + g.name() + "</bold>"), c -> open(p, g));
        m.open(p);
    }

    static void click(Player p) {
        p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.5f, 1.4f);
    }

    static void noMaps(Player p, Game g) {
        Msg.error(p, "There are no " + g.name() + " maps for that yet. Make one with /map!");
    }
}
