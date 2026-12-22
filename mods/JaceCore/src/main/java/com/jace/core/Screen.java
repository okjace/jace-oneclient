package com.jace.core;

import java.util.ArrayList;
import java.util.List;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextColor;

/**
 * Builds a custom menu layout as the menu title (see tools/make_pack.py). Everything is drawn with the game's own
 * GUI pieces (plain parts of the chest window, buttons, font), so it takes the colors of whatever resource pack the player uses.
 * x/y are pixels on the menu (0,0 = top left); a slot's item sits at {@link #x(int)}, {@link #y(int)}.
 * Only for players who have the Jace pack ({@link Pack#has}).
 */
public final class Screen {
    /** Inventory holders that show a custom layout. While one is open, the player's own items are put away. */
    public interface Styled {
        boolean styled();
    }

    public enum Look { NORMAL, ACTIVE, OFF }

    /** The game's label gray and the button text colors. */
    public static final TextColor LABEL = TextColor.color(0x404040);
    public static final TextColor SOFT = TextColor.color(0x707070);
    public static final TextColor BUTTON = NamedTextColor.WHITE;
    public static final TextColor BUTTON_ACTIVE = TextColor.color(0xFFFFA0);
    public static final TextColor BUTTON_OFF = TextColor.color(0xA0A0A0);

    private static final Key MENU = Key.key("jace", "menu");
    public static final int WIDTH = 176;

    private final List<Component> parts = new ArrayList<>();
    private int cursor = 8;   // the title starts 8 pixels in

    private Screen() { }

    /**
     * The only pixel rows that have fonts (each font loads the game's textures again, so there are as few as possible;
     * keep these in step with tools/make_pack.py). Anything else is moved to the nearest one.
     */
    static final int[] FILL_YS = {16, 48, 80, 93, 111, 112, 129, 144, 147, 165, 176, 183};
    static final int[] BUTTON_YS = {18, 36, 50, 54, 68, 72, 86, 90, 104, 108, 122, 140, 158, 198};   // the 6 rows, lower bars (see lowerBar), the hotbar line
    static final int[] TILE_YS = {18, 36, 54, 72, 90, 108};
    static final int[] TEXT_YS = textYs();

    private static int[] textYs() {
        java.util.TreeSet<Integer> t = new java.util.TreeSet<>(List.of(6, 37, 40, 47, 57, 58));
        for (int r = 0; r <= 6; r++) { t.add(17 + r * 18); t.add(22 + r * 18); t.add(26 + r * 18); }
        t.add(202);   // text on a hotbar bar (see hotbarBar)
        for (int r = 1; r <= 7; r++) t.add(36 + r * 18);   // text on a lower bar (see lowerBar)
        for (int r = 1; r <= 6; r++) t.add(20 + r * 18);   // footers: the line of the game's own "Inventory" label
        return t.stream().mapToInt(Integer::intValue).toArray();
    }

    static int snap(int[] ys, int y) {
        int best = ys[0];
        for (int v : ys) if (Math.abs(v - y) < Math.abs(best - y)) best = v;
        return best;
    }

    /**
     * A new layout. The game's own chest window is underneath (its border stays), and everything inside it (slots,
     * dividers) is painted over with the window's plain fill, so it's one plain window.
     */
    public static Screen of(int rows) {
        Screen s = new Screen();
        int bottom = 114 + rows * 18 - 7;
        for (int y : steps(16, bottom, 32)) for (int x : steps(8, 168, 32)) s.piece(x, snap(FILL_YS, y), "f", (char) 0xE821, 32);
        return s;
    }

    public static int x(int col) { return 8 + col * 18; }
    public static int y(int row) { return 18 + row * 18; }

    // ---------------------------------------------------------------- pieces

    /** Moves the pen to pixel x. */
    private void move(int x) {
        int d = x - cursor;
        StringBuilder sb = new StringBuilder();
        while (d != 0) {
            int abs = Math.abs(d), k = 31 - Integer.numberOfLeadingZeros(Math.min(abs, 256));
            sb.append((char) ((d < 0 ? 0xE010 : 0xE020) + k));
            d += d < 0 ? (1 << k) : -(1 << k);
        }
        if (!sb.isEmpty()) parts.add(Component.text(sb.toString()).font(MENU));
        cursor = x;
    }

    /** One piece glyph from font jace:&lt;kind&gt;&lt;y&gt; with its top left at (x, y); w = its drawn width. */
    private void piece(int x, int y, String kind, char c, int w) {
        move(x);
        parts.add(Component.text(String.valueOf(c)).font(Key.key("jace", kind + y)).color(NamedTextColor.WHITE));
        cursor += w + 1;
    }

    /** Start positions of size-wide tiles covering [a, b); the last one is pulled back so it ends at b. */
    private static List<Integer> steps(int a, int b, int size) {
        List<Integer> out = new ArrayList<>();
        for (int p = a; p < b; p += size) out.add(Math.max(a, Math.min(p, b - size)));
        return out;
    }

    /**
     * A game button with a centered label. x0, y0, w describe the old 20-tall box around slots (x(c0) - 1, y(r) - 2,
     * columns * 18); it's drawn slot-sized inside that (16 tall, 2 pixels narrower), so neighbouring buttons have a
     * 2 pixel gap between them.
     */
    public Screen button(int x0, int y0, int w, String label, Look look) {
        return box(x0 + 1, y0 + 2, w - 2, label, look);
    }

    /**
     * A button at its real spot: top left (x0, y0), w wide, 16 tall. It's the game's own button picture cut in two:
     * the top 6 rows and the bottom 10 rows (the plain middle is left out), so it stays sharp at every GUI scale.
     */
    Screen box(int x0, int y0, int w, String label, Look look) {
        w = Math.max(20, w);
        y0 = snap(BUTTON_YS, y0);
        int base = switch (look) { case ACTIVE -> 0xE310; case OFF -> 0xE320; default -> 0xE300; };
        for (int x = x0 + 20; x < x0 + w - 20; x += 20) cell(Math.max(x0, Math.min(x, x0 + w - 40)), y0, base + 4);
        cell(x0, y0, base);
        cell(x0 + w - 20, y0, base + 9);
        if (label != null && !label.isEmpty())
            center(x0 + 1, x0 + w - 1, y0 + 4, label, look == Look.OFF ? BUTTON_OFF : look == Look.ACTIVE ? BUTTON_ACTIVE : BUTTON);
        return this;
    }

    /** One 20-wide button cell: its top half, then its bottom half 6 pixels lower (font b&lt;y&gt; has both). */
    private void cell(int x, int y, int ch) {
        piece(x, y, "b", (char) ch, 20);
        piece(x, y, "b", (char) (ch + 0x50), 20);
    }

    /**
     * A slot frame behind one slot, slot-sized (16x16): the game's own slot picture in four quarters, with the
     * plain middle left out, so tiles next to each other have a gap (look is kept for later use).
     */
    public Screen tile(int row, int col, Look look) {
        int x = x(col), y = snap(TILE_YS, y(row));
        piece(x, y, "s", (char) 0xE341, 9);
        piece(x + 7, y, "s", (char) 0xE342, 9);
        piece(x, y, "s", (char) 0xE343, 9);
        piece(x + 7, y, "s", (char) 0xE344, 9);
        return this;
    }

    /**
     * The automatic layout for menus without a hand-made one: the plain window, the menu's name, and a button tile
     * behind every slot you can click.
     */
    public static Screen auto(int rows, String title, java.util.Collection<Integer> clickable) {
        return auto(rows, title, clickable, null);
    }

    /**
     * The smarter automatic layout: like {@link #auto(int, String, java.util.Collection)}, but a clickable item with
     * at least 3 empty slots to its right becomes a wide button with its name written next to the icon (a labeled
     * list row). Use {@link #spans} to make those empty slots click the same button, and {@link #filler} to hide
     * decoration glass. items may be null (then it's tiles only).
     */
    public static Screen auto(int rows, String title, java.util.Collection<Integer> clickable, org.bukkit.inventory.ItemStack[] items) {
        Screen s = of(rows).header(title);
        java.util.Map<Integer, Integer> span = spans(rows, clickable, items);
        java.util.Map<Integer, Integer> width = new java.util.HashMap<>();
        for (int extra : span.keySet()) width.merge(span.get(extra), 1, Integer::sum);
        for (int slot : new java.util.TreeSet<>(clickable)) {
            if (slot < 0 || slot >= rows * 9) continue;
            int r = slot / 9, c = slot % 9, k = width.getOrDefault(slot, 0);
            if (k == 0) { s.tile(r, c, Look.NORMAL); continue; }
            s.button(x(c) - 1, y(r) - 2, (k + 1) * 18, null, Look.NORMAL);
            s.text(x(c) + 19, y(r) + 4, k * 18 - 4, name(items[slot]), BUTTON);
        }
        return s;
    }

    /**
     * A tidied-up menu (see {@link #plan}): how many rows, what to draw, and where each item went.
     * from: new slot -> the old slot whose item (and click) it shows. extra: new slot -> new slot of the wide button
     * it belongs to (fill it with an invisible copy that clicks the same).
     */
    public record Plan(int rows, Screen screen, java.util.Map<Integer, Integer> from, java.util.Map<Integer, Integer> extra) {
        /** The old slot a click on this new slot means (or -1). */
        public int oldSlot(int slot) {
            Integer main = extra.getOrDefault(slot, slot);
            return from.getOrDefault(main, -1);
        }

        /** The same layout in a full-height window, moved down so it sits in the middle (see {@link Screen#centered}). */
        public Plan centered() {
            int off = offset(rows) * 9;
            if (off == 0) return this;
            java.util.Map<Integer, Integer> f = new java.util.HashMap<>(), e = new java.util.HashMap<>();
            for (var en : from.entrySet()) f.put(en.getKey() + off, en.getValue());
            for (var en : extra.entrySet()) e.put(en.getKey() + off, en.getValue() + off);
            return new Plan(6, screen.centered(rows), f, e);
        }

        /** The items in their new places (invisible copies on the extra slots). */
        public org.bukkit.inventory.ItemStack[] items(org.bukkit.inventory.ItemStack[] old) {
            org.bukkit.inventory.ItemStack[] out = new org.bukkit.inventory.ItemStack[rows * 9];
            for (var en : from.entrySet()) if (en.getValue() < old.length) out[en.getKey()] = old[en.getValue()];
            for (var en : extra.entrySet()) if (out[en.getValue()] != null) out[en.getKey()] = Pack.blank(out[en.getValue()]);
            return out;
        }
    }

    /**
     * Tidies up a menu that has no hand-made layout. A few things (up to 5) become a clean list: one wide row each with
     * its name written on it. More become an even grid of slots, 7 across, centered. Things in the bottom row (Back,
     * page buttons...) become a bar along the bottom. Menus too big for that keep their places (with slots and labels).
     * Decoration glass is left out.
     */
    public static Plan plan(int rows, String title, java.util.Collection<Integer> clickable, org.bukkit.inventory.ItemStack[] items) {
        return layout(rows, title, clickable, items).centered();
    }

    private static Plan layout(int rows, String title, java.util.Collection<Integer> clickable, org.bukkit.inventory.ItemStack[] items) {
        java.util.Set<Integer> click = new java.util.HashSet<>(clickable);
        List<Integer> body = new ArrayList<>(), nav = new ArrayList<>();
        int size = Math.min(rows * 9, items.length);
        boolean above = false;
        for (int i = 0; i < size; i++) if (i < (rows - 1) * 9 && !empty(items[i]) && !(filler(items[i]) && !click.contains(i))) above = true;
        for (int i = 0; i < size; i++) {
            if (empty(items[i]) || (filler(items[i]) && !click.contains(i))) continue;
            if (rows >= 3 && above && i >= (rows - 1) * 9) nav.add(i); else body.add(i);
        }
        java.util.Map<Integer, Integer> from = new java.util.HashMap<>(), extra = new java.util.HashMap<>();
        // A short list whose bottom bar is too crowded for labeled bars: every bottom button becomes a labeled row too.
        boolean merged = false;
        if (!body.isEmpty() && body.size() <= 5 && !nav.isEmpty() && body.size() + nav.size() <= 6) {
            int backs = 0;
            for (int old : nav) if (items[old].getType() == org.bukkit.Material.ARROW && old % 9 == 0) backs = 1;
            int rest = nav.size() - backs;
            if (rest > 0 && (9 - backs) / rest < 3) { body.addAll(nav); nav.clear(); merged = true; }
        }
        boolean list = !body.isEmpty() && body.size() <= (merged ? 6 : 5);
        int gridRows = (body.size() + 6) / 7;
        int newRows = list ? body.size() + (nav.isEmpty() ? 0 : 1) : Math.max(1, gridRows) + (nav.isEmpty() ? 0 : 1);
        if (body.isEmpty() || newRows > 6 || (!list && gridRows > 5)) {
            // Too much to move around: keep the places, with slot frames and labels.
            Screen sc = auto(rows, title, clickable, items);
            for (int i = 0; i < size; i++) if (!empty(items[i]) && !(filler(items[i]) && !click.contains(i))) from.put(i, i);
            for (var en : spans(rows, clickable, items).entrySet()) { extra.put(en.getKey(), en.getValue()); }
            return new Plan(rows, sc, from, extra);
        }
        Screen sc = of(newRows).header(title);
        if (list) {
            for (int r = 0; r < body.size(); r++) {
                int old = body.get(r);
                String label = label(items[old]);
                sc.row(r, 0, 8, label, null, click.contains(old) ? Look.NORMAL : Look.OFF);
                from.put(r * 9, old);
                for (int c = 1; c < 9; c++) extra.put(r * 9 + c, r * 9);
            }
        } else {
            for (int k = 0; k < body.size(); k++) {
                int r = k / 7, inRow = Math.min(7, body.size() - r * 7), c = 1 + (7 - inRow) / 2 + k % 7;
                int old = body.get(k);
                if (click.contains(old)) sc.tile(r, c, Look.NORMAL);
                from.put(r * 9 + c, old);
            }
        }
        if (!nav.isEmpty()) {
            int last = newRows - 1;
            Integer back = null;
            List<Integer> others = new ArrayList<>();
            for (int old : nav) {
                if (back == null && items[old].getType() == org.bukkit.Material.ARROW && old % 9 == 0) back = old; else others.add(old);
            }
            int c0 = back == null ? 0 : 1, cols = 9 - c0;
            if (back != null && others.isEmpty()) {   // only Back down there: a full-width bar
                sc.row(last, 0, 8, label(items[back]), null, Look.NORMAL);
                from.put(last * 9, back);
                for (int c = 1; c < 9; c++) extra.put(last * 9 + c, last * 9);
            } else if (back != null) { sc.tile(last, 0, Look.NORMAL); from.put(last * 9, back); }
            if (!others.isEmpty() && cols / others.size() >= 3) {
                for (int i = 0; i < others.size(); i++) {
                    int a = c0 + cols * i / others.size(), b = c0 + cols * (i + 1) / others.size() - 1, old = others.get(i);
                    sc.row(last, a, b, label(items[old]), null, click.contains(old) ? Look.NORMAL : Look.OFF);
                    from.put(last * 9 + a, old);
                    for (int c = a + 1; c <= b; c++) extra.put(last * 9 + c, last * 9 + a);
                }
            } else {
                for (int old : others) {
                    int c = old % 9;
                    if (back != null && c == 0) c = 1;
                    if (from.containsKey(last * 9 + c)) continue;
                    if (click.contains(old)) sc.tile(last, c, Look.NORMAL);
                    from.put(last * 9 + c, old);
                }
            }
        }
        return new Plan(newRows, sc, from, extra);
    }

    /** An item's name for a label: its display name, or its material name. */
    static String label(org.bukkit.inventory.ItemStack it) {
        String n = name(it);
        if (!n.isEmpty()) return n;
        String m = it.getType().name().toLowerCase(java.util.Locale.ROOT).replace('_', ' ');
        return Character.toUpperCase(m.charAt(0)) + m.substring(1);
    }

    /** Empty slot -> the clickable slot whose wide labeled button covers it (see {@link #auto(int, String, java.util.Collection, org.bukkit.inventory.ItemStack[])}). */
    public static java.util.Map<Integer, Integer> spans(int rows, java.util.Collection<Integer> clickable, org.bukkit.inventory.ItemStack[] items) {
        java.util.Map<Integer, Integer> out = new java.util.HashMap<>();
        if (items == null) return out;
        java.util.Set<Integer> click = new java.util.HashSet<>(clickable);
        for (int slot : new java.util.TreeSet<>(clickable)) {
            if (slot < 0 || slot >= rows * 9 || slot >= items.length || empty(items[slot]) || name(items[slot]).isEmpty()) continue;
            int r = slot / 9, c = slot % 9, k = 0;
            while (c + k + 1 < 9) {
                int next = r * 9 + c + k + 1;
                if (click.contains(next) || out.containsKey(next) || (next < items.length && !empty(items[next]) && !filler(items[next]))) break;
                k++;
            }
            if (k < 3) continue;
            for (int i = 1; i <= k; i++) out.put(r * 9 + c + i, slot);
        }
        return out;
    }

    private static boolean empty(org.bukkit.inventory.ItemStack it) {
        return it == null || it.getType().isAir();
    }

    /** Decoration: glass panes with no name. Hidden in custom layouts (the layout is the decoration). */
    public static boolean filler(org.bukkit.inventory.ItemStack it) {
        if (empty(it) || !it.getType().name().endsWith("GLASS_PANE")) return false;
        return name(it).isEmpty();
    }

    /** An item's name as plain text (its display name, or nothing). */
    static String name(org.bukkit.inventory.ItemStack it) {
        if (empty(it) || !it.hasItemMeta() || !it.getItemMeta().hasDisplayName()) return "";
        return clean(net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText().serialize(it.getItemMeta().displayName()));
    }

    /**
     * A list row: a wide button over row r, columns c0..c1, with room for the item icon at c0 and the label written
     * after it. note (may be null) is written small on the right.
     */
    /**
     * A button just under the last row of a menu with this many rows, on the first line of the player's own
     * inventory (their items are put away while a Jace menu is open, see Stash). It has no icon, so the rows above
     * can move down a row and the whole menu sits in the middle of the window. Clicks there: {@code Menu.lower}.
     */
    public Screen lowerBar(int rows, int c0, int c1, String label, Look look) {
        return lowerBar(rows, 0, c0, c1, label, look);
    }

    /** A lower bar on line 0 (first line of the player's inventory) or line 1 (the one under it). */
    public Screen lowerBar(int rows, int line, int c0, int c1, String label, Look look) {
        return box(x(c0), y(rows) + 14 + 18 * line, (c1 - c0 + 1) * 18 - 2, label, look);
    }

    /**
     * A button on the very bottom line of a 6-row menu, where the hotbar would be (the player's items are put away
     * while a Jace menu is open, see Stash). Clicks there: {@code Menu.hotbar}.
     */
    public Screen hotbarBar(int c0, int c1, String label, Look look) {
        return box(x(c0), 198, (c1 - c0 + 1) * 18 - 2, label, look);
    }

    public Screen row(int r, int c0, int c1, String label, String note, Look look) {
        int x0 = x(c0) - 1, w = (c1 - c0 + 1) * 18;
        button(x0, y(r) - 2, w, null, look);
        int tx = x(c0) + 19, room = x0 + w - 4 - tx;
        int noteW = note == null ? 0 : Math.min(room / 2, width(clean(note)));
        if (noteW > 0) text(x0 + w - 4 - noteW, y(r) + 4, noteW, note, BUTTON_OFF);
        text(tx, y(r) + 4, room - noteW - (noteW > 0 ? 6 : 0), label, look == Look.ACTIVE ? BUTTON_ACTIVE : look == Look.OFF ? BUTTON_OFF : BUTTON);
        return this;
    }

    /** A button over slots: row, columns c0..c1. */
    public Screen slots(int row, int c0, int c1, String label, Look look) {
        return button(x(c0) - 1, y(row) - 2, (c1 - c0 + 1) * 18, label, look);
    }

    // ---------------------------------------------------------------- text

    public Screen text(int x, int y, String s, TextColor color) { return put(x, y, clean(s), color); }

    /** Left-aligned text cut short to max pixels. */
    public Screen text(int x, int y, int max, String s, TextColor color) { return put(x, y, fit(clean(s), max), color); }

    /** Text centered between x0 and x1 (cut short with ".." if it doesn't fit). */
    public Screen center(int x0, int x1, int y, String s, TextColor color) {
        s = fit(clean(s), x1 - x0);
        return put(x0 + (x1 - x0 - width(s)) / 2, y, s, color);
    }

    /** The menu name, where a normal menu has its title. */
    public Screen header(String s) {
        return text(8, 6, 160, s, LABEL);
    }

    /** A small note at the bottom of the window. */
    public Screen footer(int rows, String s) {
        // On the line where the game's "Inventory" label was (the Jace pack hides it), centered: the player's own
        // items further down would cover anything lower.
        return center(8, WIDTH - 8, rows * 18 + 20, s, SOFT);
    }

    private Screen put(int x, int y, String s, TextColor color) {
        if (s.isEmpty()) return this;
        y = snap(TEXT_YS, y);
        move(x);
        parts.add(Component.text(s).font(Key.key("jace", "t" + y)).color(color == null ? LABEL : color));
        cursor += width(s);
        return this;
    }

    /**
     * How many rows a menu with this many rows moves down when it's centered: it opens 6 rows tall and sits at the
     * bottom of the chest part, so with the empty space below (the player's items are put away) it's in the middle
     * of the window.
     */
    public static int offset(int rows) { return 0; }   // centering is off: menus open at their own height

    /**
     * This layout (made for a menu with this many rows) moved down by {@link #offset} rows, in a 6-row window:
     * every piece but the window fill moves down (fonts of other rows), the fill covers the whole window.
     */
    public Screen centered(int rows) {
        int dy = offset(rows) * 18;
        if (dy == 0) return this;
        Screen out = of(6);
        out.move(8);
        for (Component c : parts) {
            Key f = c.font();
            String v = f == null ? "" : f.value();
            int i = 0;
            while (i < v.length() && !Character.isDigit(v.charAt(i))) i++;
            if (f != null && f.namespace().equals("jace") && i > 0 && i < v.length() && !v.startsWith("f")) {
                out.parts.add(c.font(Key.key("jace", v.substring(0, i) + (Integer.parseInt(v.substring(i)) + dy))));
            } else out.parts.add(c);
        }
        out.cursor = cursor;
        return out;
    }

    public Component build() {
        move(8);
        return Component.empty().children(parts);
    }

    /** Only plain ASCII is in the shifted fonts. */
    public static String clean(String s) {
        if (s == null) return "";
        s = s.replaceAll("<[^>]*>", "").replace('·', '-').replace("✔", "").replace("•", "-");
        StringBuilder b = new StringBuilder();
        for (char c : s.toCharArray()) if (c >= 32 && c < 127) b.append(c);
        return b.toString().trim();
    }

    public static String fit(String s, int max) {
        if (width(s) <= max) return s;
        while (!s.isEmpty() && width(s + "..") > max) s = s.substring(0, s.length() - 1).stripTrailing();
        return s + "..";
    }

    /** Pixel width of text in the game's font. */
    public static int width(String s) {
        int w = 0;
        for (char c : s.toCharArray()) {
            if (c == ' ') { w += 4; continue; }
            int px = switch (c) {
                case '!', '\'', ',', '.', ':', ';', 'i', '|' -> 1;
                case '`', 'l' -> 2;
                case '"', '(', ')', '*', 'I', '[', ']', 't', '{', '}' -> 3;
                case '<', '>', 'f', 'k' -> 4;
                case '@', '~' -> 6;
                default -> 5;
            };
            w += px + 1;
        }
        return w;
    }
}
