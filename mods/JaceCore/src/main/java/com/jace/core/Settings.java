package com.jace.core;

import com.jace.core.data.PlayerData;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;

/**
 * Player settings (/settings). Every Jace plugin reads them with {@link #on}, {@link #get} or
 * {@link #allows}; the menu lets each player change their own. Values are saved in their player data.
 */
public final class Settings implements Listener {

    /** One setting. The first value is the default. perm = who can see it (null = everyone). */
    public record Option(String id, String group, Material icon, String name, String about, List<String> values, String perm) {
        public String def() { return values.get(0); }
    }

    private static final Map<String, Option> ALL = new LinkedHashMap<>();
    private static final List<BiConsumer<Player, Option>> WATCHERS = new ArrayList<>();
    public static final List<String> GROUPS = List.of("General", "Lobby", "Chat", "Privacy", "Games", "Staff");

    static {
        // General
        add("tips", "General", Material.OAK_SIGN, "Tips in chat", "Helpful tips now and then", "on", "off");
        add("welcome", "General", Material.NAME_TAG, "Welcome title", "The big title when you join", "on", "off");
        add("sounds", "General", Material.NOTE_BLOCK, "Menu sounds", "Clicks and dings in menus", "on", "off");
        // Lobby
        add("lobby_players", "Lobby", Material.PLAYER_HEAD, "Players in the lobby", "Who you can see in the lobby", "everyone", "friends", "nobody");
        add("double_jump", "Lobby", Material.FEATHER, "Double jump", "Jump again in the air in the lobby", "on", "off");
        add("lobby_speed", "Lobby", Material.SUGAR, "Speed in the lobby", "Run faster in the lobby", "off", "on");
        add("lobby_time", "Lobby", Material.CLOCK, "Lobby time", "The time of day you see in the lobby", "day", "sunset", "night");
        add("lobby_items", "Lobby", Material.COMPASS, "Lobby hotbar", "The Games, Quick Play and other lobby items", "on", "off");
        // Chat
        add("chat", "Chat", Material.WRITABLE_BOOK, "Player chat", "See what other players say", "on", "off");
        add("join_messages", "Chat", Material.OAK_DOOR, "Join and leave messages", "\"X joined the server\"", "on", "off");
        add("mention_sound", "Chat", Material.BELL, "Mention ping", "A ding when someone says your name", "on", "off");
        add("game_messages", "Chat", Material.FIREWORK_ROCKET, "Game wins in chat", "\"X won Bedwars!\" from other games", "on", "off");
        // Privacy: who can reach you
        add("friend_requests", "Privacy", Material.POPPY, "Friend requests", "Who can send you friend requests", "everyone", "nobody");
        add("party_invites", "Privacy", Material.CAKE, "Party invites", "Who can invite you to a party", "everyone", "friends", "nobody");
        add("realm_invites", "Privacy", Material.OAK_SAPLING, "Realm invites", "Who can invite you to build in their realm", "everyone", "friends", "nobody");
        add("private_messages", "Privacy", Material.PAPER, "Private messages", "Who can /msg you", "everyone", "friends", "nobody");
        add("tpa_requests", "Privacy", Material.ENDER_PEARL, "Teleport requests", "Who can send you /tpa requests", "everyone", "friends", "nobody");
        add("show_activity", "Privacy", Material.SPYGLASS, "Show what I'm playing", "Friends see which game or world you're in", "on", "off");
        add("friend_notices", "Privacy", Material.EMERALD, "Friend join alerts", "Tell me when friends join or leave", "on", "off");
        // Games
        add("game_tips", "Games", Material.BOOK, "Game hints", "How-to-play hints when a game starts", "on", "off");
        add("countdown_titles", "Games", Material.REPEATER, "Countdown titles", "The big 3, 2, 1 on screen", "on", "off");
        add("auto_requeue", "Games", Material.RECOVERY_COMPASS, "Play again automatically", "Join the next game after one ends", "off", "on");
        add("spectate_after_death", "Games", Material.ENDER_EYE, "Watch after you're out", "Stay and watch, or go back to the lobby", "on", "off");
        // Staff
        add("staff_alerts", "Staff", Material.REDSTONE_TORCH, "Staff alerts", "Anti-cheat and report alerts", "on", "off").perm("jacecore.staff");
    }

    Settings() {}

    // ---------------------------------------------------------------- registering

    /** Builder-ish helper so a setting can be limited to a permission. */
    public static final class Adder {
        private final String id;
        private Adder(String id) { this.id = id; }
        public void perm(String perm) {
            Option o = ALL.get(id);
            ALL.put(id, new Option(o.id(), o.group(), o.icon(), o.name(), o.about(), o.values(), perm));
        }
    }

    /** Adds a setting (other Jace plugins can add their own too). */
    public static Adder add(String id, String group, Material icon, String name, String about, String... values) {
        ALL.put(id, new Option(id, group, icon, name, about, List.of(values), null));
        return new Adder(id);
    }

    /** Runs when someone changes a setting, so plugins can apply it right away. */
    public static void watch(BiConsumer<Player, Option> watcher) { WATCHERS.add(watcher); }

    public static Option option(String id) { return ALL.get(id); }

    // ---------------------------------------------------------------- reading

    public static String get(UUID player, String id) {
        Option o = ALL.get(id);
        String def = o == null ? "on" : o.def();
        PlayerData d = JaceCore.get().data().find(player);
        if (d == null) return def;
        String v = d.settings.get(id);
        return v == null || (o != null && !o.values().contains(v)) ? def : v;
    }

    public static String get(Player p, String id) { return get(p.getUniqueId(), id); }

    /** True unless the setting is "off" (or "nobody"). */
    public static boolean on(Player p, String id) {
        String v = get(p, id);
        return !v.equals("off") && !v.equals("nobody");
    }

    public static boolean on(UUID p, String id) {
        String v = get(p, id);
        return !v.equals("off") && !v.equals("nobody");
    }

    /** For everyone/friends/nobody settings: may {@code from} do this to {@code target}? Staff always may. */
    public static boolean allows(UUID target, String id, UUID from) {
        if (from != null) {
            Player fp = Bukkit.getPlayer(from);
            if (fp != null && fp.hasPermission("jacecore.staff")) return true;
        }
        return switch (get(target, id)) {
            case "nobody" -> false;
            case "friends" -> from != null && Hooks.friends.friends(target, from);
            default -> true;
        };
    }

    public static void set(Player p, String id, String value) {
        PlayerData d = JaceCore.get().data().get(p);
        Option o = ALL.get(id);
        if (o == null || !o.values().contains(value)) return;
        if (value.equals(o.def())) d.settings.remove(id); else d.settings.put(id, value);
        d.changed();
        for (BiConsumer<Player, Option> w : WATCHERS) {
            try { w.accept(p, o); } catch (Throwable t) { JaceCore.get().getLogger().warning("Setting watcher failed: " + t); }
        }
    }

    // ---------------------------------------------------------------- the menu

    private static final class Holder implements InventoryHolder, Screen.Styled {
        final String group;
        final int page;
        boolean styled;
        final Map<Integer, String> slots = new LinkedHashMap<>();
        Inventory inv;
        Holder(String group, int page) { this.group = group; this.page = page; }
        @Override public Inventory getInventory() { return inv; }
        @Override public boolean styled() { return styled; }
    }

    public static void open(Player p) { open(p, "General"); }

    public static void open(Player p, String group) { open(p, group, 0); }

    /** Draws the settings layout (no items): tabs, "Name: Value" buttons, Reset and the page button. */
    public static Screen screen(List<String> groups, int active, List<String[]> rows, int page, int pages) {
        int size = Math.max(5, groups.size());   // 6 when there are 6 tabs (staff)
        Screen sc = Screen.of(size).header("Settings - " + groups.get(active));
        for (int i = 0; i < groups.size(); i++) sc.slots(i, 0, 2, groups.get(i), i == active ? Screen.Look.ACTIVE : Screen.Look.NORMAL);
        // Each setting: its icon, the name, and under it the value in color.
        int tx = Screen.x(4) + 1;
        for (int r = 0; r < rows.size(); r++) {
            sc.text(tx, Screen.y(r) - 1, 166 - tx, rows.get(r)[0], Screen.LABEL);
            sc.text(tx, Screen.y(r) + 8, 166 - tx, nice(rows.get(r)[1]), valueColor(rows.get(r)[1]));
        }
        // Under the rows, so the menu sits in the middle of the window (see Screen.lowerBar).
        sc.lowerBar(size, 3, 5, "Reset", Screen.Look.NORMAL);
        if (pages > 1) sc.lowerBar(size, 6, 8, "Page " + (page + 1) + "/" + pages, Screen.Look.NORMAL);
        return sc.centered(size);
    }

    /** Value colors that read well on the game's gray window. */
    private static net.kyori.adventure.text.format.TextColor valueColor(String v) {
        return net.kyori.adventure.text.format.TextColor.color(switch (v) {
            case "off", "nobody" -> 0xA61B1B;
            case "friends", "sunset" -> 0xA65F00;
            case "night" -> 0x2F4BB3;
            default -> 0x1E7A2E;
        });
    }

    /** The custom layout: category buttons down the left, this category's settings as "Name: Value" buttons on the right. */
    private static boolean openScreen(Player p, String group, int page) {
        List<String> groups = new ArrayList<>();
        for (String g : GROUPS) if (!visible(p, g).isEmpty()) groups.add(g);
        int active = groups.indexOf(group);
        if (active < 0 || groups.size() > 6) return false;
        List<Option> opts = visible(p, group);
        int pages = Math.max(1, (opts.size() + 4) / 5);
        page = Math.max(0, Math.min(page, pages - 1));
        Holder h = new Holder(group, page);
        h.styled = true;
        List<String[]> labels = new ArrayList<>();
        for (int r = 0; r < 5 && page * 5 + r < opts.size(); r++) {
            Option o = opts.get(page * 5 + r);
            labels.add(new String[] {o.name(), get(p, o.id())});
        }
        Screen sc = screen(groups, active, labels, page, pages);
        ItemStack[] items = new ItemStack[54];
        for (int i = 0; i < groups.size(); i++) {
            String g = groups.get(i);
            boolean here = i == active;
            ItemStack tab = item(groupIcon(g), (here ? "<green><bold>" : "<yellow>") + g, List.of(here ? "<gray>You're here" : "<gray>Click to open"));
            for (int c = 0; c < 3; c++) { items[i * 9 + c] = Pack.blank(tab); h.slots.put(i * 9 + c, "tab:" + g); }
        }
        for (int r = 0; r < 5; r++) {
            int idx = page * 5 + r;
            if (idx >= opts.size()) break;
            Option o = opts.get(idx);
            String v = get(p, o.id());
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + o.about());
            lore.add("");
            for (String val : o.values()) lore.add((val.equals(v) ? "<green>> " : "<dark_gray>  ") + nice(val));
            lore.add("");
            lore.add("<yellow>Click to change <gray>(right-click: back)");
            ItemStack it = item(o.icon(), "<white><bold>" + o.name(), lore);
            items[r * 9 + 3] = it;
            for (int c = 4; c < 9; c++) items[r * 9 + c] = Pack.blank(it);
            for (int c = 3; c < 9; c++) h.slots.put(r * 9 + c, o.id());
        }
        ItemStack reset = item(Material.TNT, "<red>Reset this page", List.of("<gray>Back to the default settings"));
        for (int c = 3; c < 6; c++) h.slots.put(Math.max(5, groups.size()) * 9 + c, "reset");   // the lower bar: first line of the player's inventory
        if (pages > 1) {
            ItemStack next = item(Material.ARROW, "<gray>Next page", List.of());
            for (int c = 6; c < 9; c++) h.slots.put(Math.max(5, groups.size()) * 9 + c, "page:" + ((page + 1) % pages));
        }
        int size = Math.max(5, groups.size());
        Inventory inv = Bukkit.createInventory(h, size * 9, sc.build());
        h.inv = inv;
        inv.setContents(java.util.Arrays.copyOf(items, size * 9));
        p.openInventory(inv);
        return true;
    }

    public static void open(Player p, String group, int page) {
        if (Pack.has(p) && openScreen(p, group, page)) return;
        Holder h = new Holder(group, 0);
        Inventory inv = Bukkit.createInventory(h, 54, Msg.parse("<dark_gray>Settings - " + group));
        h.inv = inv;
        ItemStack pane = item(Material.GRAY_STAINED_GLASS_PANE, " ", List.of());
        for (int i = 0; i < 9; i++) inv.setItem(i, pane);
        for (int i = 45; i < 54; i++) inv.setItem(i, pane);
        // Tabs along the top.
        int tab = 0;
        for (String g : GROUPS) {
            if (visible(p, g).isEmpty()) continue;
            boolean here = g.equals(group);
            inv.setItem(tab, item(here ? Material.LIME_STAINED_GLASS_PANE : groupIcon(g),
                    (here ? "<green><bold>" : "<yellow>") + g, List.of(here ? "<gray>You're here" : "<gray>Click to open")));
            h.slots.put(tab, "tab:" + g);
            tab++;
        }
        // Settings: icon in one row, its value right under it.
        int col = 0, row = 1;
        for (Option o : visible(p, group)) {
            int slot = row * 9 + 1 + col;
            String v = get(p, o.id());
            List<String> lore = new ArrayList<>();
            lore.add("<gray>" + o.about());
            lore.add("");
            for (String val : o.values()) lore.add((val.equals(v) ? "<green>> " : "<dark_gray>  ") + nice(val));
            lore.add("");
            lore.add("<yellow>Click to change");
            inv.setItem(slot, item(o.icon(), "<white><bold>" + o.name(), lore));
            inv.setItem(slot + 9, item(valueIcon(v), color(v) + nice(v), List.of("<yellow>Click to change")));
            h.slots.put(slot, o.id());
            h.slots.put(slot + 9, o.id());
            if (++col == 7) { col = 0; row += 2; }
            if (row > 3) break;
        }
        inv.setItem(49, item(Material.BARRIER, "<red>Close", List.of()));
        h.slots.put(49, "close");
        inv.setItem(53, item(Material.TNT, "<red>Reset this page", List.of("<gray>Back to the default settings")));
        h.slots.put(53, "reset");
        p.openInventory(inv);
    }

    private static List<Option> visible(Player p, String group) {
        List<Option> out = new ArrayList<>();
        for (Option o : ALL.values()) if (o.group().equals(group) && (o.perm() == null || p.hasPermission(o.perm()))) out.add(o);
        return out;
    }

    private static Material groupIcon(String g) {
        return switch (g) {
            case "Lobby" -> Material.GRASS_BLOCK;
            case "Chat" -> Material.WRITABLE_BOOK;
            case "Privacy" -> Material.IRON_DOOR;
            case "Games" -> Material.DIAMOND_SWORD;
            case "Staff" -> Material.SHIELD;
            default -> Material.COMPARATOR;
        };
    }

    private static Material valueIcon(String v) {
        return switch (v) {
            case "off", "nobody" -> Material.RED_DYE;
            case "friends", "sunset" -> Material.ORANGE_DYE;
            case "night" -> Material.BLUE_DYE;
            default -> Material.LIME_DYE;
        };
    }

    private static String color(String v) {
        return switch (v) {
            case "off", "nobody" -> "<red>";
            case "friends", "sunset" -> "<gold>";
            case "night" -> "<blue>";
            default -> "<green>";
        };
    }

    public static String nice(String v) {
        return switch (v) {
            case "on" -> "On";
            case "off" -> "Off";
            case "everyone" -> "Everyone";
            case "friends" -> "Friends only";
            case "nobody" -> "Nobody";
            default -> Character.toUpperCase(v.charAt(0)) + v.substring(1);
        };
    }

    private static ItemStack item(Material m, String name, List<String> lore) {
        ItemStack it = new ItemStack(m);
        it.editMeta(meta -> {
            meta.displayName(Msg.parse("<!italic>" + name));
            List<net.kyori.adventure.text.Component> l = new ArrayList<>();
            for (String s : lore) l.add(Msg.parse("<!italic>" + s));
            meta.lore(l);
            meta.addItemFlags(ItemFlag.values());
        });
        return it;
    }

    @EventHandler
    public void onClick(InventoryClickEvent e) {
        if (!(e.getInventory().getHolder() instanceof Holder h)) return;
        e.setCancelled(true);
        if (!(e.getWhoClicked() instanceof Player p)) return;
        String what = h.slots.get(e.getRawSlot());   // raw: the lower bar is in the player's half
        if (what == null) return;
        if (what.equals("close")) { p.closeInventory(); return; }
        if (what.equals("reset")) {
            for (Option o : visible(p, h.group)) set(p, o.id(), o.def());
            click(p);
            open(p, h.group, h.page);
            return;
        }
        if (what.startsWith("tab:")) { click(p); open(p, what.substring(4)); return; }
        if (what.startsWith("page:")) { click(p); open(p, h.group, Integer.parseInt(what.substring(5))); return; }
        Option o = ALL.get(what);
        if (o == null) return;
        List<String> vals = o.values();
        int i = vals.indexOf(get(p, o.id()));
        int next = e.isRightClick() ? (i - 1 + vals.size()) % vals.size() : (i + 1) % vals.size();
        set(p, o.id(), vals.get(next));
        click(p);
        open(p, h.group, h.page);
    }

    @EventHandler
    public void onDrag(InventoryDragEvent e) {
        if (e.getInventory().getHolder() instanceof Holder) e.setCancelled(true);
    }

    private static void click(Player p) {
        if (on(p, "sounds")) p.playSound(p.getLocation(), Sound.UI_BUTTON_CLICK, 0.6f, 1.2f);
    }
}
