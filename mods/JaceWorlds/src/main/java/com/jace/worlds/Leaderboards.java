package com.jace.worlds;

import com.jace.core.Msg;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Display;
import org.bukkit.entity.Player;
import org.bukkit.entity.TextDisplay;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.SkullMeta;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** /leaderboard: top players by wins across every game, or in one game. Staff can put it up in the lobby as a sign. */
final class Leaderboards {
    private final JaceWorlds plugin;
    private TextDisplay sign;

    Leaderboards(JaceWorlds plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::refreshSign, 100L, 20L * 60);
    }

    record Row(UUID id, String name, int wins, Map<String, Integer> perGame) { }

    /** Everyone with a win, most wins first. game = null for all games together. */
    List<Row> rows(Game game) {
        Map<UUID, Row> all = new HashMap<>();
        for (Game g : plugin.games()) {
            if (game != null && g != game) continue;
            Map<UUID, Integer> w;
            try { w = g.wins(); } catch (Throwable t) { continue; }
            for (var e : w.entrySet()) {
                if (e.getValue() == null || e.getValue() <= 0) continue;
                Row r = all.computeIfAbsent(e.getKey(), id -> new Row(id, nameOf(id), 0, new LinkedHashMap<>()));
                r.perGame().merge(g.name(), e.getValue(), Integer::sum);
                all.put(r.id(), new Row(r.id(), r.name(), r.wins() + e.getValue(), r.perGame()));
            }
        }
        List<Row> out = new ArrayList<>(all.values());
        out.sort((a, b) -> b.wins() != a.wins() ? Integer.compare(b.wins(), a.wins()) : a.name().compareToIgnoreCase(b.name()));
        return out;
    }

    private static String nameOf(UUID id) {
        OfflinePlayer o = Bukkit.getOfflinePlayer(id);
        return o.getName() == null ? "?" : o.getName();
    }

    private static final String[] MEDAL = {"<gold>", "<white>", "<#cd7f32>"};

    void open(Player p, Game game) {
        if (Menu.fancy(p)) { openFancy(p, game); return; }
        Menu m = new Menu(6, "<dark_gray>Leaderboard · " + (game == null ? "All games" : game.name()));
        List<Row> rows = rows(game);
        int[] slots = {13, 21, 22, 23, 29, 30, 31, 32, 33, 40};
        for (int i = 0; i < slots.length; i++) {
            if (i >= rows.size()) { m.button(slots[i], Menu.item(Material.GRAY_STAINED_GLASS_PANE, "<gray>#" + (i + 1) + " <dark_gray>- nobody yet"), null); continue; }
            Row r = rows.get(i);
            List<String> lore = new ArrayList<>();
            lore.add("<yellow>" + r.wins() + " <gray>win" + (r.wins() == 1 ? "" : "s"));
            if (game == null && !r.perGame().isEmpty()) {
                lore.add("");
                r.perGame().entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
                        .forEach(e -> lore.add("<gray>" + e.getKey() + ": <white>" + e.getValue()));
            }
            ItemStack head = Menu.item(Material.PLAYER_HEAD, (i < 3 ? MEDAL[i] : "<gray>") + "<bold>#" + (i + 1) + "</bold> <white>" + r.name(), lore.toArray(String[]::new));
            head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(Bukkit.getOfflinePlayer(r.id())); });
            m.button(slots[i], head, null);
        }
        // Where you are.
        int mine = -1;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(p.getUniqueId())) { mine = i; break; }
        m.button(4, Menu.item(game == null ? Material.NETHER_STAR : game.icon(), "<gold><bold>" + (game == null ? "All games" : game.name()) + "</bold>",
                "<gray>Most wins" + (game == null ? " across every game." : " in " + game.name() + "."), "",
                mine < 0 ? "<gray>You: <white>no wins yet" : "<gray>You: <white>#" + (mine + 1) + " <gray>with <yellow>" + rows.get(mine).wins() + " <gray>wins"), null);
        // Game tabs along the bottom.
        int slot = 45;
        m.button(slot++, Menu.item(Material.NETHER_STAR, (game == null ? "<green>» " : "<white>") + "All games", "<yellow>Click to see"), c -> open(p, null));
        for (Game g : plugin.games()) {
            if (slot > 53) break;
            boolean has;
            try { has = !g.wins().isEmpty(); } catch (Throwable t) { has = false; }
            if (!has && g != game) continue;
            m.button(slot++, Menu.item(g.icon(), (g == game ? "<green>» " : "<white>") + g.name(), "<yellow>Click to see"), c -> open(p, g));
        }
        m.open(p);
    }

    /**
     * The clean leaderboard: the top 5 as wide rows, "#1 Name" on the left and the wins on the right (your own row
     * highlighted). Other games' leaderboards: right-click a game in the game menu.
     */
    private void openFancy(Player p, Game game) {
        var L = com.jace.core.Screen.Look.NORMAL;
        List<Row> rows = rows(game);
        int mine = -1;
        for (int i = 0; i < rows.size(); i++) if (rows.get(i).id().equals(p.getUniqueId())) { mine = i; break; }
        String what = game == null ? "All games" : game.name();
        com.jace.core.Screen sc = com.jace.core.Screen.of(5).header(mine < 0 ? "Leaderboard - " + what : what + " - you're #" + (mine + 1));
        for (int i = 0; i < 5; i++) {
            if (i < rows.size()) {
                Row r = rows.get(i);
                sc.row(i, 0, 8, "#" + (i + 1) + " " + r.name(), r.wins() + (r.wins() == 1 ? " win" : " wins"), r.id().equals(p.getUniqueId()) ? com.jace.core.Screen.Look.ACTIVE : L);
            } else sc.row(i, 0, 8, "#" + (i + 1) + " nobody yet", null, com.jace.core.Screen.Look.OFF);
        }
        Menu m = new Menu(5, sc);
        for (int i = 0; i < Math.min(5, rows.size()); i++) {
            Row r = rows.get(i);
            List<String> lore = new ArrayList<>();
            lore.add("<yellow>" + r.wins() + " <gray>win" + (r.wins() == 1 ? "" : "s"));
            if (game == null && !r.perGame().isEmpty()) {
                lore.add("");
                r.perGame().entrySet().stream().sorted((a, b) -> b.getValue() - a.getValue()).limit(6)
                        .forEach(e -> lore.add("<gray>" + e.getKey() + ": <white>" + e.getValue()));
            }
            ItemStack head = Menu.item(Material.PLAYER_HEAD, (i < 3 ? MEDAL[i] : "<gray>") + "<bold>#" + (i + 1) + "</bold> <white>" + r.name(), lore.toArray(String[]::new));
            head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(Bukkit.getOfflinePlayer(r.id())); });
            m.area(i * 9, Menu.rect(i, 0, i, 8), head, null);
        }
        m.open(p);
    }

    // ---------------------------------------------------------------- the lobby sign

    void place(Player p) {
        Location l = p.getLocation().clone();
        plugin.getConfig().set("leaderboard.world", l.getWorld().getName());
        plugin.getConfig().set("leaderboard.x", l.getX());
        plugin.getConfig().set("leaderboard.y", l.getY() + 1.5);
        plugin.getConfig().set("leaderboard.z", l.getZ());
        plugin.saveConfig();
        removeSign();
        refreshSign();
        Msg.ok(p, "Leaderboard put up here. It updates every minute.");
    }

    void remove(Player p) {
        plugin.getConfig().set("leaderboard", null);
        plugin.saveConfig();
        removeSign();
        Msg.ok(p, "Leaderboard taken down.");
    }

    void removeSign() {
        if (sign != null && sign.isValid()) sign.remove();
        sign = null;
    }

    void refreshSign() {
        var c = plugin.getConfig();
        if (!c.contains("leaderboard.world")) return;
        var w = Bukkit.getWorld(c.getString("leaderboard.world", ""));
        if (w == null) return;
        Location l = new Location(w, c.getDouble("leaderboard.x"), c.getDouble("leaderboard.y"), c.getDouble("leaderboard.z"));
        if (!w.isChunkLoaded(l.getBlockX() >> 4, l.getBlockZ() >> 4)) return;
        StringBuilder t = new StringBuilder("<gold><bold>TOP PLAYERS</bold>\n<gray>Wins across all games\n");
        List<Row> rows = rows(null);
        for (int i = 0; i < 10; i++) {
            if (i < rows.size()) t.append("\n").append(i < 3 ? MEDAL[i] : "<gray>").append("#").append(i + 1).append(" <white>").append(rows.get(i).name())
                    .append(" <dark_gray>- <yellow>").append(rows.get(i).wins());
            else t.append("\n<dark_gray>#").append(i + 1).append(" -");
        }
        t.append("\n\n<gray>/leaderboard <dark_gray>for more");
        if (sign == null || !sign.isValid()) {
            sign = w.spawn(l, TextDisplay.class, d -> {
                d.setBillboard(Display.Billboard.CENTER);
                d.setPersistent(false);
                d.setShadowed(true);
                d.setLineWidth(220);
            });
        }
        sign.text(Msg.parse(t.toString()));
    }
}
