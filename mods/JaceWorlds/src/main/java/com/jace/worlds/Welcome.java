package com.jace.worlds;

import com.jace.core.Screen;
import com.jace.core.Screen.Look;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;

/** "Welcome to Jace Server": opens on a player's first join, and with /welcome. */
final class Welcome {
    private Welcome() { }

    private static JaceWorlds plugin() { return JaceWorlds.get(); }

    /** Saved on the player: they've had the welcome menu once (old and new players both get it one time). */
    private static final org.bukkit.NamespacedKey SEEN = new org.bukkit.NamespacedKey("jaceworlds", "welcome_seen");

    static boolean seen(Player p) {
        return p.getPersistentDataContainer().has(SEEN, org.bukkit.persistence.PersistentDataType.BYTE);
    }

    /** Names (lower case) whose welcome menu staff reset while they were offline: cleared when they join. */
    private static java.io.File resetFile() { return new java.io.File(plugin().getDataFolder(), "welcome-reset.txt"); }

    private static java.util.Set<String> pending() {
        java.util.Set<String> out = new java.util.TreeSet<>();
        try { if (resetFile().exists()) for (String l : java.nio.file.Files.readAllLines(resetFile().toPath())) if (!l.isBlank()) out.add(l.trim().toLowerCase(java.util.Locale.ROOT)); }
        catch (java.io.IOException ignore) { }
        return out;
    }

    private static void savePending(java.util.Set<String> names) {
        try { java.nio.file.Files.write(resetFile().toPath(), names); } catch (java.io.IOException e) { plugin().getLogger().warning("Can't save welcome-reset.txt: " + e.getMessage()); }
    }

    /** Staff: /welcome reset <player>: they get the welcome menu again (now if they're online in the lobby, or when they next join). */
    static void reset(org.bukkit.command.CommandSender s, String name) {
        Player p = Bukkit.getPlayerExact(name);
        if (p != null) {
            p.getPersistentDataContainer().remove(SEEN);
            com.jace.core.Msg.ok(s, p.getName() + " gets the welcome menu again.");
            firstJoin(p);
            return;
        }
        java.util.Set<String> names = pending();
        names.add(name.toLowerCase(java.util.Locale.ROOT));
        savePending(names);
        com.jace.core.Msg.ok(s, name + " gets the welcome menu when they next join.");
    }

    /** Staff: /welcome reset all: everyone who has ever joined gets it again (online now, the rest when they next join). */
    static void resetAll(org.bukkit.command.CommandSender s) {
        java.util.Set<String> names = pending();
        int online = 0, later = 0;
        for (org.bukkit.OfflinePlayer o : Bukkit.getOfflinePlayers()) {
            if (o.getName() == null || o.isOnline()) continue;
            if (names.add(o.getName().toLowerCase(java.util.Locale.ROOT))) later++;
        }
        savePending(names);
        for (Player p : Bukkit.getOnlinePlayers()) {
            p.getPersistentDataContainer().remove(SEEN);
            firstJoin(p);
            online++;
        }
        com.jace.core.Msg.ok(s, "Everyone gets the welcome menu again: " + online + " online now, " + later + " more when they next join.");
    }

    /** On join: clears the flag if staff reset it while they were away. */
    static void checkReset(Player p) {
        java.util.Set<String> names = pending();
        if (!names.remove(p.getName().toLowerCase(java.util.Locale.ROOT))) return;
        p.getPersistentDataContainer().remove(SEEN);
        savePending(names);
    }

    private static void markSeen(Player p) {
        p.getPersistentDataContainer().set(SEEN, org.bukkit.persistence.PersistentDataType.BYTE, (byte) 1);
    }

    /** The layout: a hello, five big buttons (one row each, icon on the left), then "Let's go!". */
    public static Screen screen(String name) {
        Screen sc = Screen.of(6).header("Welcome to Jace Server!");
        String hi = "Hi " + name + "! What will you do?";
        sc.center(0, Screen.WIDTH, Screen.y(0) + 4, Screen.width(hi) <= 160 ? hi : "Hi " + name + "!", Screen.LABEL);
        sc.slots(1, 1, 8, "Play minigames", Look.NORMAL);
        sc.slots(2, 1, 8, "My own Survival world", Look.NORMAL);
        sc.slots(3, 1, 8, "Build in Creative", Look.NORMAL);
        sc.slots(4, 1, 8, "My settings", Look.NORMAL);
        sc.slots(5, 1, 8, "Server rules", Look.NORMAL);
        sc.lowerBar(6, 0, 8, "Let's go!", Look.ACTIVE);   // under the rows: the menu sits in the middle of the window
        return sc;
    }

    static void open(Player p) {
        ItemStack games = Menu.item(Material.DIAMOND_SWORD, "<green><bold>Play minigames",
                "<gray>Bedwars, SkyWars, Duels, The Bridge,", "<gray>Spleef, Block Party, Parkour and more.",
                "<gray>Every game has bots, so you can", "<gray>always play, even alone!", "", "<yellow>Click to pick a game");
        ItemStack survival = Menu.item(Material.OAK_SAPLING, "<aqua><bold>My own Survival world",
                "<gray>A world just for you and the", "<gray>friends you invite. You can have", "<gray>more than one!", "", "<yellow>Click to go");
        ItemStack creative = Menu.item(Material.BRICKS, "<gold><bold>Build in Creative",
                "<gray>Your own plot in the shared world,", "<gray>or your own Creative world.", "<gray>WorldEdit included.", "", "<yellow>Click to go");
        ItemStack settings = Menu.item(Material.COMPARATOR, "<white><bold>My settings",
                "<gray>Hide players, chat, game tips,", "<gray>PvP style and more.", "", "<yellow>Click to open");
        ItemStack go = Menu.item(Material.LIME_DYE, "<green><bold>Let's go!", "<gray>Close this and look around the lobby.",
                "<gray>The <white>compass</white> in your hotbar opens the games.", "<gray>Open this again with <white>/welcome</white>.");
        java.util.List<String> rl = new java.util.ArrayList<>(java.util.List.of("<gray>Please follow these:", ""));
        java.util.List<String> rules = com.jace.core.web.Site.rules();
        for (int i = 0; i < rules.size(); i++) rl.addAll(wrap("<yellow>" + (i + 1) + ". <white>", rules.get(i).replace("<", "")));
        rl.add("");
        rl.add("<yellow>Click to see them in chat <gray>(or /rules)");
        ItemStack rulesItem = Menu.item(Material.WRITABLE_BOOK, "<red><bold>Server rules", rl.toArray(String[]::new));
        Game survivalGame = plugin().game("survival"), creativeGame = plugin().game("creative");
        if (Menu.fancy(p)) {
            Menu m = new Menu(6, screen(p.getName()));
            m.area(9, Menu.rect(1, 0, 1, 8), games, c -> Menus.selector(p));
            m.area(18, Menu.rect(2, 0, 2, 8), survival, c -> play(p, survivalGame));
            m.area(27, Menu.rect(3, 0, 3, 8), creative, c -> play(p, creativeGame));
            m.area(36, Menu.rect(4, 0, 4, 8), settings, c -> com.jace.core.Settings.open(p));
            m.area(45, Menu.rect(5, 0, 5, 8), rulesItem, c -> { p.closeInventory(); com.jace.core.web.Site.sendRules(p); });
            m.lower(0, 8, c -> p.closeInventory());
            m.open(p);
        } else {
            Menu m = new Menu(3, "<dark_gray>Welcome to Jace Server!");
            m.button(10, games, c -> Menus.selector(p));
            m.button(12, survival, c -> play(p, survivalGame));
            m.button(14, creative, c -> play(p, creativeGame));
            m.button(16, settings, c -> com.jace.core.Settings.open(p));
            m.button(18, rulesItem, c -> { p.closeInventory(); com.jace.core.web.Site.sendRules(p); });
            m.button(22, go, c -> p.closeInventory());
            m.open(p);
        }
        p.playSound(p.getLocation(), Sound.BLOCK_NOTE_BLOCK_CHIME, 0.7f, 1.2f);
        markSeen(p);
    }

    /** A rule as tooltip lines of about 36 characters (the first with the number). */
    private static java.util.List<String> wrap(String first, String text) {
        java.util.List<String> out = new java.util.ArrayList<>();
        StringBuilder line = new StringBuilder();
        for (String w : text.split(" ")) {
            if (line.length() + w.length() > 36 && line.length() > 0) { out.add((out.isEmpty() ? first : "<white>   ") + line); line.setLength(0); }
            if (line.length() > 0) line.append(' ');
            line.append(w);
        }
        if (line.length() > 0) out.add((out.isEmpty() ? first : "<white>   ") + line);
        return out;
    }

    private static void play(Player p, Game g) {
        if (g == null) { Menus.selector(p); return; }
        GameFlow.open(p, g);
    }

    /** Joined and hasn't seen it yet (new or old player): wait until we know whether their game loaded the Jace pack (up to 15 seconds), then open it. */
    static void firstJoin(Player p) {
        int[] waited = {0};
        Bukkit.getScheduler().runTaskTimer(plugin(), task -> {
            waited[0]++;
            if (!p.isOnline()) { task.cancel(); return; }
            if (!com.jace.core.Pack.has(p) && waited[0] < 15) return;
            if (seen(p) || waited[0] > 120) { task.cancel(); return; }
            // Wait until they're in the lobby with no other menu open (a game or another menu may be first).
            if (!plugin().lobby().in(p) || p.getOpenInventory().getTopInventory().getHolder() != null) return;
            task.cancel();
            open(p);
        }, 60L, 20L);
    }
}
