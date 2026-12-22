package com.jace.worlds;

import com.jace.core.Screen;
import com.jace.core.Screen.Look;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/**
 * The play steps (PvP style, mode, bots, maps) as custom layouts, for players with the Jace pack. Same buttons and
 * actions as {@link GameFlow}, laid out with the game's own buttons and window.
 */
final class FancyFlow {
    private FancyFlow() { }

    private static JaceWorlds plugin() { return JaceWorlds.get(); }

    // ---------------------------------------------------------------- PvP style: two choices side by side

    /** Layout: Modern (left) and Classic (right) cards with icon, button and a note; help in the middle; Back and Stats below. */
    public static Screen combatScreen(String game, boolean classic) {
        Screen sc = Screen.of(4).header(game + " - Pick your PvP");
        sc.slots(1, 0, 2, "Modern", classic ? Look.NORMAL : Look.ACTIVE);
        sc.slots(1, 6, 8, "Classic", classic ? Look.ACTIVE : Look.NORMAL);
        int l0 = Screen.x(0) - 1, l1 = Screen.x(3) - 1, r0 = Screen.x(6) - 1, r1 = Screen.x(9) - 1;
        sc.center(l0, l1, Screen.y(2) + 3, "26.3 style", Screen.SOFT);
        sc.center(r0, r1, Screen.y(2) + 3, "1.8 style", Screen.SOFT);
        sc.center(Screen.x(3) - 1, Screen.x(6) - 1, Screen.y(1) + 4, "Which?", Screen.SOFT);
        sc.slots(3, 0, 2, "Back", Look.NORMAL);
        sc.slots(3, 6, 8, "My stats", Look.NORMAL);
        return sc.footer(4, "Styles never mix");
    }

    static void combat(Player p, Game g, ItemStack modern, ItemStack old, ItemStack info) {
        boolean classic = Combat.classic(p);
        Menu m = new Menu(4, combatScreen(g.name(), classic));
        m.area(1, Menu.rect(0, 0, 2, 2), modern, c -> { GameFlow.click(p); Combat.choose(p, false); GameFlow.afterCombat(p, g); });
        m.area(7, Menu.rect(0, 6, 2, 8), old, c -> { GameFlow.click(p); Combat.choose(p, true); GameFlow.afterCombat(p, g); });
        m.area(4, Menu.rect(0, 3, 2, 5), info, null);
        m.area(-1, Menu.rect(3, 0, 3, 2), Menu.item(Material.ARROW, "<gray>Back"), c -> Menus.selector(p));
        m.area(-1, Menu.rect(3, 6, 3, 8), GameFlow.statsItem(p, g), c -> GameFlow.stats(p, g));
        m.open(p);
    }

    // ---------------------------------------------------------------- a list of choices, one row each

    /** Layout: one row per choice (icon at col 0, button cols 1-8), then Back / middle / Stats buttons. */
    public static Screen choicesScreen(String title, List<String> labels, String middle) {
        int rows = labels.size() + 1;
        Screen sc = Screen.of(rows).header(title);
        for (int r = 0; r < labels.size(); r++) sc.slots(r, 1, 8, labels.get(r), Look.NORMAL);
        sc.slots(rows - 1, 0, 2, "Back", Look.NORMAL);
        if (middle != null) sc.slots(rows - 1, 3, 5, middle, Look.NORMAL);
        sc.slots(rows - 1, 6, 8, "My stats", Look.NORMAL);
        return sc;
    }

    record Choice(String label, ItemStack item, java.util.function.Consumer<ClickType> action) { }

    static void choices(Player p, Game g, String title, List<Choice> list, Runnable back, String middle, ItemStack middleItem, Runnable middleAction) {
        List<String> labels = new ArrayList<>();
        for (Choice c : list) labels.add(c.label());
        int rows = list.size() + 1;
        Menu m = new Menu(rows, choicesScreen(title, labels, middle));
        for (int r = 0; r < list.size(); r++) {
            Choice c = list.get(r);
            m.area(r * 9, Menu.rect(r, 0, r, 8), c.item(), c.action());
        }
        int last = (rows - 1) * 9;
        m.area(-1, new int[] {last, last + 1, last + 2}, Menu.item(Material.ARROW, "<gray>Back"), c -> back.run());
        if (middle != null) m.area(-1, new int[] {last + 3, last + 4, last + 5}, middleItem, c -> middleAction.run());
        m.area(-1, new int[] {last + 6, last + 7, last + 8}, GameFlow.statsItem(p, g), c -> GameFlow.stats(p, g));
        m.open(p);
    }

    // ---------------------------------------------------------------- maps: named buttons, 4 a page

    /** Layout: 4 maps as named buttons, then Prev / Verified-or-Community / Next, then Back / Quick Play / New map. */
    public static Screen mapsScreen(String title, List<String> names, int page, int pages, boolean community) {
        Screen sc = Screen.of(4).header(title);
        for (int r = 0; r < names.size(); r++) sc.slots(r, 1, 8, names.get(r), Look.NORMAL);
        if (names.isEmpty()) {
            sc.center(0, Screen.WIDTH, Screen.y(1) + 1, community ? "No community maps yet" : "No Jace Verified maps yet", Screen.LABEL);
            sc.center(0, Screen.WIDTH, Screen.y(1) + 11, "Make one with New map!", Screen.SOFT);
        }
        // The buttons go under the maps (no icons there), so the menu sits in the middle of the window.
        sc.lowerBar(4, 0, 0, 2, "< Page", page > 0 ? Look.NORMAL : Look.OFF);
        sc.lowerBar(4, 0, 3, 5, community ? "Verified" : "Community", Look.NORMAL);
        sc.lowerBar(4, 0, 6, 8, "Page >", page < pages - 1 ? Look.NORMAL : Look.OFF);
        sc.lowerBar(4, 1, 0, 2, "Back", Look.NORMAL);
        sc.lowerBar(4, 1, 3, 5, "Quick Play", Look.ACTIVE);
        sc.lowerBar(4, 1, 6, 8, "New map", Look.NORMAL);
        return sc.footer(4, "Page " + (page + 1) + " of " + pages);
    }

    static void maps(Player p, Game g, PlayMode mode, BotLevel bots, boolean community, int page, List<GameMap> list, String title,
                     Runnable back, ItemStack qp, ItemStack toggle) {
        int per = 4, pages = Math.max(1, (list.size() + per - 1) / per);
        int pg = Math.max(0, Math.min(page, pages - 1));
        List<GameMap> shown = list.subList(pg * per, Math.min(list.size(), pg * per + per));
        List<String> names = new ArrayList<>();
        for (GameMap map : shown) names.add(map.name);
        Menu m = new Menu(4, mapsScreen(title, names, pg, pages, community));
        for (int r = 0; r < shown.size(); r++) {
            GameMap map = shown.get(r);
            m.area(r * 9, Menu.rect(r, 0, r, 8), Menus.mapItem(p, map, g), c -> {
                if (c == ClickType.RIGHT && p.hasPermission("jaceworlds.verify")) {
                    Menus.setVerified(p, map, !map.verified);
                    GameFlow.maps(p, g, mode, bots, community, pg);
                    return;
                }
                p.closeInventory();
                plugin().maker().play(p, map, mode, bots);
            });
        }
        if (pg > 0) m.lower(0, 0, 2, c -> GameFlow.maps(p, g, mode, bots, community, pg - 1));
        m.lower(0, 3, 5, c -> GameFlow.maps(p, g, mode, bots, !community, 0));
        if (pg < pages - 1) m.lower(0, 6, 8, c -> GameFlow.maps(p, g, mode, bots, community, pg + 1));
        m.lower(1, 0, 2, c -> back.run());
        m.lower(1, 3, 5, c -> { p.closeInventory(); plugin().quickPlay(p, g, mode, bots); });
        m.lower(1, 6, 8, c -> Menus.newMap(p, g));
        m.open(p);
    }
}
