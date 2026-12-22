package com.jace.worlds;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Consumer;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.TextDecoration;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;

/** A chest menu with buttons. Works for Bedrock players too (Geyser shows it as a form-like chest). */
public final class Menu implements InventoryHolder, com.jace.core.Screen.Styled {
    private Inventory inv;
    private final Map<Integer, Consumer<ClickType>> actions = new HashMap<>();
    private boolean styled;
    private final String title;   // null for hand-made custom screens
    /** Hand-made screens: how many slots everything moved down (centered, see Screen.centered). */
    private int offset;

    public Menu(int rows, String title) {
        inv = Bukkit.createInventory(this, rows * 9, com.jace.core.Msg.parse(title));
        styled = false;
        this.title = title;
    }

    /** A custom screen (see {@link com.jace.core.Screen}); only for players with the Jace pack. */
    public Menu(int rows, com.jace.core.Screen screen) {
        // Opens full height with the layout moved down to the middle of the window; slots move with it.
        offset = com.jace.core.Screen.offset(rows) * 9;
        inv = Bukkit.createInventory(this, (rows + com.jace.core.Screen.offset(rows)) * 9, screen.centered(rows).build());
        styled = true;
        this.title = null;
    }

    @Override
    public boolean styled() {
        return styled;
    }

    /** True if this player sees custom screens. */
    public static boolean fancy(Player p) {
        return com.jace.core.Pack.has(p);
    }

    /**
     * A big button over several slots: the real item shows at iconSlot (or nowhere if -1), the other slots get an
     * invisible copy, so the whole area is clickable and shows the tooltip.
     */
    public Menu area(int iconSlot, int[] slots, ItemStack item, Consumer<ClickType> action) {
        for (int s : slots) {
            inv.setItem(s + offset, s == iconSlot ? item : com.jace.core.Pack.blank(item));
            if (action != null) actions.put(s + offset, action);
        }
        if (iconSlot >= 0) button(iconSlot, item, action);
        return this;
    }

    /**
     * Clicks on the very bottom line (where the hotbar is; the player's items are put away while a Jace menu is
     * open), columns c0..c1. Draw it with {@code Screen.hotbarBar}.
     */
    public Menu hotbar(int c0, int c1, Consumer<ClickType> action) {
        int top = inv.getSize();
        for (int c = c0; c <= c1; c++) actions.put(top + 27 + c, action);
        return this;
    }

    /**
     * Clicks on the lower bar (the first line of the player's inventory, just under the chest; see
     * {@code Screen.lowerBar}), columns c0..c1.
     */
    public Menu lower(int c0, int c1, Consumer<ClickType> action) {
        return lower(0, c0, c1, action);
    }

    /** Clicks on lower bar line 0 or 1 (see {@code Screen.lowerBar}). */
    public Menu lower(int line, int c0, int c1, Consumer<ClickType> action) {
        int top = inv.getSize();
        for (int c = c0; c <= c1; c++) actions.put(top + line * 9 + c, action);
        return this;
    }

    /** Slots of a rectangle: rows r0..r1, columns c0..c1. */
    public static int[] rect(int r0, int c0, int r1, int c1) {
        int[] out = new int[(r1 - r0 + 1) * (c1 - c0 + 1)];
        int i = 0;
        for (int r = r0; r <= r1; r++) for (int c = c0; c <= c1; c++) out[i++] = r * 9 + c;
        return out;
    }

    @Override
    public Inventory getInventory() {
        return inv;
    }

    public Menu button(int slot, ItemStack item, Consumer<ClickType> action) {
        if (moved != null) {   // already tidied up: the slot moved
            Integer n = moved.get(slot);
            if (n == null) return this;
            slot = n;
        }
        slot += offset;
        inv.setItem(slot, item);
        if (action != null) actions.put(slot, action);
        return this;
    }

    private boolean plain;
    /** After the automatic tidy-up: old slot -> new slot. */
    private Map<Integer, Integer> moved;

    /** Keep the normal chest look (for menus that need the player's own items in view, like a shop). */
    public Menu plain() { plain = true; return this; }

    /** Opens it; players with the Jace pack get the automatic custom layout (button tiles behind clickable slots). */
    public void open(Player p) {
        if (!styled && !plain && title != null && fancy(p)) {
            ItemStack[] items = inv.getContents();
            com.jace.core.Screen.Plan plan = com.jace.core.Screen.plan(inv.getSize() / 9, title, actions.keySet(), items);
            Inventory fancyInv = Bukkit.createInventory(this, plan.rows() * 9, plan.screen().build());
            Map<Integer, Consumer<ClickType>> moved2 = new HashMap<>();
            for (int s = 0; s < plan.rows() * 9; s++) {
                int o = plan.oldSlot(s);
                if (o >= 0 && actions.containsKey(o)) moved2.put(s, actions.get(o));
            }
            moved = new HashMap<>();
            for (var en : plan.from().entrySet()) moved.put(en.getValue(), en.getKey());
            actions.clear();
            actions.putAll(moved2);
            fancyInv.setContents(plan.items(items));
            inv = fancyInv;
            styled = true;
        }
        p.openInventory(inv);
    }

    public static ItemStack item(Material m, String name, String... lore) {
        ItemStack it = new ItemStack(m);
        ItemMeta meta = it.getItemMeta();
        meta.displayName(com.jace.core.Msg.parse(name).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        List<Component> lines = new ArrayList<>();
        for (String l : lore) {
            for (String part : l.split("\n")) lines.add(com.jace.core.Msg.parse(part).decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE));
        }
        meta.lore(lines);
        it.setItemMeta(meta);
        return it;
    }

    /** Cancels clicks in our menus and runs the button. */
    static final class Clicks implements Listener {
        @EventHandler
        public void onClick(InventoryClickEvent e) {
            if (!(e.getInventory().getHolder() instanceof Menu menu)) return;
            e.setCancelled(true);
            // Our own slots, or the hotbar line (see hotbar) in the player's half.
            Consumer<ClickType> a = menu.actions.get(e.getRawSlot());
            if (a == null || !(e.getWhoClicked() instanceof org.bukkit.entity.Player p)) return;
            // A soft click, and no double fires from fast clicking (double-click, or clicks while a menu reopens).
            long now = System.currentTimeMillis();
            Long last = LAST.put(p.getUniqueId(), now);
            if (e.getClick() == ClickType.DOUBLE_CLICK || (last != null && now - last < 120)) return;
            if (com.jace.core.Settings.on(p, "sounds")) p.playSound(p.getLocation(), org.bukkit.Sound.UI_BUTTON_CLICK, 0.35f, 1.3f);
            a.accept(e.getClick());
        }

        private static final java.util.Map<java.util.UUID, Long> LAST = new java.util.concurrent.ConcurrentHashMap<>();

        @EventHandler
        public void onQuit(org.bukkit.event.player.PlayerQuitEvent e) { LAST.remove(e.getPlayer().getUniqueId()); }

        @EventHandler
        public void onDrag(InventoryDragEvent e) {
            if (e.getInventory().getHolder() instanceof Menu) e.setCancelled(true);
        }
    }
}
