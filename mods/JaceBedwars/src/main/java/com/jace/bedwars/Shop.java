package com.jace.bedwars;

import com.jace.core.Msg;
import com.jace.worlds.GameMap;
import com.jace.worlds.Menu;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Consumer;
import java.util.function.Function;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * The Item Shop and Team Upgrades menus. Everything the Item Shop sells is in {@link #CATALOG}; a map can turn
 * items off and change prices (map data "shop.off" and "shop.price.&lt;id&gt;", set with the shop editor while building).
 */
final class Shop {
    private Shop() { }

    record Price(Material currency, int amount) {
        String text() {
            String name = switch (currency) {
                case IRON_INGOT -> "<white>" + amount + " Iron";
                case GOLD_INGOT -> "<gold>" + amount + " Gold";
                case DIAMOND -> "<aqua>" + amount + " Diamond" + (amount == 1 ? "" : "s");
                default -> "<green>" + amount + " Emerald" + (amount == 1 ? "" : "s");
            };
            return "<gray>Cost: " + name;
        }

        String save() { return currencyName(currency) + ":" + amount; }

        static Price parse(String s, Price fallback) {
            if (s == null) return fallback;
            String[] p = s.split(":");
            try {
                Material m = switch (p[0].toLowerCase(Locale.ROOT)) {
                    case "iron" -> Material.IRON_INGOT;
                    case "gold" -> Material.GOLD_INGOT;
                    case "diamond" -> Material.DIAMOND;
                    case "emerald" -> Material.EMERALD;
                    default -> null;
                };
                int n = Integer.parseInt(p[1]);
                return m == null || n < 0 ? fallback : new Price(m, Math.min(64, n));
            } catch (RuntimeException e) {
                return fallback;
            }
        }
    }

    static String currencyName(Material m) {
        return switch (m) { case IRON_INGOT -> "iron"; case GOLD_INGOT -> "gold"; case DIAMOND -> "diamond"; default -> "emerald"; };
    }

    static Price iron(int n) { return new Price(Material.IRON_INGOT, n); }
    static Price gold(int n) { return new Price(Material.GOLD_INGOT, n); }
    static Price emerald(int n) { return new Price(Material.EMERALD, n); }
    static Price diamond(int n) { return new Price(Material.DIAMOND, n); }

    /** Takes the price from the player if they can pay. */
    static boolean pay(Player p, Price price) {
        if (price.amount() <= 0) return true;
        PlayerInventory inv = p.getInventory();
        if (!inv.containsAtLeast(new ItemStack(price.currency()), price.amount())) {
            Msg.error(p, "You need " + price.text().replace("<gray>Cost: ", "") + "<red>.");
            p.playSound(p.getLocation(), Sound.ENTITY_VILLAGER_NO, 1f, 1f);
            return false;
        }
        inv.removeItem(new ItemStack(price.currency(), price.amount()));
        p.playSound(p.getLocation(), Sound.ENTITY_EXPERIENCE_ORB_PICKUP, 1f, 1.5f);
        return true;
    }

    // ---------------------------------------------------------------- the catalog

    enum Kind { ITEM, SWORD, ARMOR, TOOL, SHEARS }

    /**
     * One thing the Item Shop sells. {@code stack} makes the item for a team (wool and glass are team colored);
     * {@code tier} is the sword/armor/tool level for the other kinds.
     */
    record Entry(String id, int slot, Kind kind, String name, Price price, String note, Function<Team, ItemStack> stack, int tier) {
        ItemStack icon(Team t) {
            return switch (kind) {
                case ITEM -> stack.apply(t);
                case SWORD -> new ItemStack(SWORDS[tier]);
                case ARMOR -> new ItemStack(tier == 1 ? Material.CHAINMAIL_BOOTS : tier == 2 ? Material.IRON_BOOTS : Material.DIAMOND_BOOTS);
                case TOOL -> new ItemStack(tier == 1 ? Material.IRON_PICKAXE : Material.IRON_AXE);
                case SHEARS -> new ItemStack(Material.SHEARS);
            };
        }
    }

    private static final Material[] SWORDS = {Material.WOODEN_SWORD, Material.STONE_SWORD, Material.IRON_SWORD, Material.DIAMOND_SWORD};

    private static Entry item(String id, int slot, String name, Price price, String note, Function<Team, ItemStack> stack) {
        return new Entry(id, slot, Kind.ITEM, name, price, note, stack, 0);
    }

    private static ItemStack special(Material m, String id, String name, String... lore) {
        return JaceBedwars.get().tag(Menu.item(m, name, lore), id);
    }

    static ItemStack potion(PotionEffectType type, int seconds, int amp, String name, Color color) {
        ItemStack it = new ItemStack(Material.POTION);
        it.editMeta(PotionMeta.class, m -> {
            m.addCustomEffect(new PotionEffect(type, seconds * 20, amp), true);
            m.setColor(color);
            m.displayName(Msg.parse("<white>" + name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
        });
        return it;
    }

    static ItemStack bridgeEgg() {
        return special(Material.EGG, "bridgeegg", "<yellow><bold>Bridge Egg", "<gray>Throw it: it builds a bridge", "<gray>of your wool behind it.");
    }

    static ItemStack luckyChest() {
        return special(Material.CHEST, "luckychest", "<gold><bold>Lucky Chest", "<gray>Place it and see what's inside!", "<gray>Usually good... usually.");
    }

    static final List<Entry> CATALOG = List.of(
            // Blocks
            item("wool", 10, "Wool ×16", iron(4), null, t -> new ItemStack(t.wool, 16)),
            item("wood", 11, "Wood ×16", gold(4), null, t -> new ItemStack(Material.OAK_PLANKS, 16)),
            item("glass", 12, "Blast-proof glass ×4", iron(12), "Explosions can't break it.", t -> new ItemStack(t.glass, 4)),
            item("endstone", 13, "End stone ×12", iron(24), "Explosions can't break it.", t -> new ItemStack(Material.END_STONE, 12)),
            item("ladder", 14, "Ladder ×8", iron(4), null, t -> new ItemStack(Material.LADDER, 8)),
            item("obsidian", 15, "Obsidian ×4", emerald(4), "The strongest block.", t -> new ItemStack(Material.OBSIDIAN, 4)),
            item("sponge", 16, "Sponge ×4", gold(3), "Soaks up water.", t -> new ItemStack(Material.SPONGE, 4)),
            // Weapons
            new Entry("stonesword", 19, Kind.SWORD, "Stone sword", iron(10), "Replaces your weaker sword.", null, 1),
            new Entry("ironsword", 20, Kind.SWORD, "Iron sword", gold(7), "Replaces your weaker sword.", null, 2),
            new Entry("diamondsword", 21, Kind.SWORD, "Diamond sword", emerald(4), "Replaces your weaker sword.", null, 3),
            item("kbstick", 22, "Knockback stick", gold(5), null, t -> {
                ItemStack kb = new ItemStack(Material.STICK);
                kb.addUnsafeEnchantment(Enchantment.KNOCKBACK, 1);
                return kb;
            }),
            item("bow", 23, "Bow", gold(12), null, t -> new ItemStack(Material.BOW)),
            item("powerbow", 24, "Bow (Power I)", gold(24), null, t -> {
                ItemStack b = new ItemStack(Material.BOW);
                b.addUnsafeEnchantment(Enchantment.POWER, 1);
                return b;
            }),
            item("arrows", 25, "Arrows ×6", gold(2), null, t -> new ItemStack(Material.ARROW, 6)),
            // Armor and tools
            new Entry("chainarmor", 28, Kind.ARMOR, "Chainmail armor", iron(24), "Boots and leggings. Kept when you die.", null, 1),
            new Entry("ironarmor", 29, Kind.ARMOR, "Iron armor", gold(12), "Boots and leggings. Kept when you die.", null, 2),
            new Entry("diamondarmor", 30, Kind.ARMOR, "Diamond armor", emerald(6), "Boots and leggings. Kept when you die.", null, 3),
            new Entry("pickaxe", 32, Kind.TOOL, "Pickaxe", iron(10), "Goes down one level when you die.", null, 1),
            new Entry("axe", 33, Kind.TOOL, "Axe", iron(10), "Goes down one level when you die.", null, 0),
            new Entry("shears", 34, Kind.SHEARS, "Shears", iron(20), "Kept when you die.", null, 0),
            // Utility
            item("gapple", 37, "Golden apple", gold(3), null, t -> new ItemStack(Material.GOLDEN_APPLE)),
            item("fireball", 38, "Fireball", iron(40), "Right-click to throw. Breaks blocks players placed.",
                    t -> special(Material.FIRE_CHARGE, "fireball", "<gold><bold>Fireball", "<gray>Right-click to throw.")),
            item("tnt", 39, "TNT", gold(4), "Lights itself when placed.", t -> new ItemStack(Material.TNT)),
            item("pearl", 40, "Ender pearl", emerald(4), null, t -> new ItemStack(Material.ENDER_PEARL)),
            item("cobweb", 41, "Cobweb ×2", iron(8), null, t -> new ItemStack(Material.COBWEB, 2)),
            item("bridgeegg", 42, "Bridge Egg", emerald(1), "Throw it: builds a bridge of your wool.", t -> bridgeEgg()),
            item("water", 43, "Water bucket", gold(3), "Stops a fall, pushes people off.", t -> new ItemStack(Material.WATER_BUCKET)),
            // Specials
            item("luckychest", 46, "Lucky Chest", gold(5), "Place it: something good... usually.", t -> luckyChest()),
            item("snowgolem", 47, "Snow Golem", iron(40), "Throws snowballs at enemies for 2 minutes.",
                    t -> special(Material.SNOW_GOLEM_SPAWN_EGG, "snowgolem", "<white><bold>Snow Golem", "<gray>Right-click a block to place.",
                            "<gray>It fights for your team.")),
            item("irongolem", 48, "Dream Defender", iron(120), "An iron golem guards your base for 4 minutes.",
                    t -> special(Material.IRON_GOLEM_SPAWN_EGG, "irongolem", "<white><bold>Dream Defender", "<gray>Right-click a block to place.",
                            "<gray>It fights for your team.")),
            item("tower", 49, "Pop-up Tower", iron(24), "Right-click a block: a small tower of your wool.",
                    t -> special(Material.CHEST, "tower", "<aqua><bold>Pop-up Tower", "<gray>Right-click a block to build", "<gray>a tower of your wool.")),
            item("speed", 50, "Speed II potion", emerald(1), "45 seconds.", t -> potion(PotionEffectType.SPEED, 45, 1, "Speed II Potion", Color.AQUA)),
            item("jump", 51, "Jump V potion", emerald(1), "45 seconds.", t -> potion(PotionEffectType.JUMP_BOOST, 45, 4, "Jump V Potion", Color.LIME)),
            item("invis", 52, "Invisibility potion", emerald(2), "30 seconds. Your armor still shows.",
                    t -> potion(PotionEffectType.INVISIBILITY, 30, 0, "Invisibility Potion", Color.GRAY))
    );

    static Entry entry(String id) {
        for (Entry e : CATALOG) if (e.id.equals(id)) return e;
        return null;
    }

    /** Whether this map sells it (the map maker can turn items off). */
    static boolean on(GameMap map, Entry e) {
        return !map.data().getStringList("shop.off").contains(e.id);
    }

    /** The price on this map (the map maker can change prices). */
    static Price price(GameMap map, Entry e) {
        return Price.parse(map.data().getString("shop.price." + e.id), e.price);
    }

    // ---------------------------------------------------------------- Item Shop

    static void open(Arena a, Player p) {
        Team t = a.teamOf(p);
        if (t == null) return;
        Menu m = new Menu(6, "<dark_gray>Item Shop").plain();   // you pay with the iron and gold in your inventory
        for (Entry e : CATALOG) {
            if (!on(a.map, e)) continue;
            Price price = price(a.map, e);
            switch (e.kind) {
                case ITEM -> sell(m, e.slot, a, p, e.stack.apply(t), e.name, price, e.note);
                case SWORD -> upgradeSword(m, e.slot, a, p, SWORDS[e.tier], e.name, price);
                case ARMOR -> armor(m, e.slot, a, p, e.tier, e.icon(t).getType(), e.name, price);
                case TOOL -> tool(m, e.slot, a, p, e.tier == 1, price);
                case SHEARS -> {
                    Arena.PlayerKit kit = a.kit(p);
                    m.button(e.slot, Menu.item(Material.SHEARS, "<white><bold>Shears", kit.shears ? "<green>You have them." : price.text(), "<gray>Kept when you die."), c -> {
                        if (kit.shears || !pay(p, price)) return;
                        kit.shears = true;
                        p.getInventory().addItem(Arena.unbreakable(new ItemStack(Material.SHEARS)));
                        open(a, p);
                    });
                }
            }
        }
        m.button(4, Menu.item(Material.DIAMOND, "<aqua><bold>Team Upgrades", "<gray>Find the upgrades shopkeeper,", "<gray>paid in diamonds."), null);
        m.open(p);
    }

    private static void sell(Menu m, int slot, Arena a, Player p, ItemStack item, String name, Price price, String note) {
        ItemStack icon = item.clone();
        icon.editMeta(meta -> {
            meta.displayName(Msg.parse("<white><bold>" + name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            var lore = new ArrayList<net.kyori.adventure.text.Component>();
            lore.add(Msg.parse(price.text()).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            if (note != null) lore.add(Msg.parse("<gray>" + note).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            meta.lore(lore);
        });
        m.button(slot, icon, c -> {
            if (!pay(p, price)) return;
            ItemStack give = item.clone();
            if (give.getType() == Material.STICK || give.getType() == Material.BOW) give = Arena.unbreakable(give);
            p.getInventory().addItem(give).values().forEach(left -> p.getWorld().dropItem(p.getLocation(), left));
        });
    }

    private static void upgradeSword(Menu m, int slot, Arena a, Player p, Material sword, String name, Price price) {
        m.button(slot, Menu.item(sword, "<white><bold>" + name, price.text(), "<gray>Replaces your weaker sword."), c -> {
            int tier = swordTier(sword);
            PlayerInventory inv = p.getInventory();
            for (ItemStack it : inv.getContents()) {
                if (it != null && swordTier(it.getType()) >= tier) {
                    Msg.error(p, "You already have that sword or a better one.");
                    return;
                }
            }
            if (!pay(p, price)) return;
            for (int i = 0; i < inv.getSize(); i++) {
                ItemStack it = inv.getItem(i);
                if (it != null && swordTier(it.getType()) >= 0) inv.setItem(i, null);
            }
            inv.addItem(a.sword(p, sword));
        });
    }

    /** 0 wooden ... 3 diamond, -1 = not a sword. */
    static int swordTier(Material m) {
        return switch (m) {
            case WOODEN_SWORD -> 0;
            case STONE_SWORD -> 1;
            case IRON_SWORD -> 2;
            case DIAMOND_SWORD -> 3;
            default -> -1;
        };
    }

    private static void armor(Menu m, int slot, Arena a, Player p, int tier, Material icon, String name, Price price) {
        Arena.PlayerKit kit = a.kit(p);
        boolean has = kit.armor >= tier;
        m.button(slot, Menu.item(icon, "<white><bold>" + name, has ? "<green>You have it (or better)." : price.text(), "<gray>Boots and leggings. Kept when you die."), c -> {
            if (kit.armor >= tier || !pay(p, price)) return;
            kit.armor = tier;
            a.giveArmor(p);
            open(a, p);
        });
    }

    private static final Material[] PICKS = {null, Material.WOODEN_PICKAXE, Material.IRON_PICKAXE, Material.GOLDEN_PICKAXE, Material.DIAMOND_PICKAXE};
    private static final Material[] AXES = {null, Material.WOODEN_AXE, Material.STONE_AXE, Material.IRON_AXE, Material.DIAMOND_AXE};
    /** Level 1 costs what the map says; the next levels go up from the normal prices. */
    private static final Price[] TOOL_PRICES = {null, iron(10), iron(10), gold(3), gold(6)};

    static Material toolMaterial(boolean pick, int tier) {
        return tier <= 0 ? null : (pick ? PICKS : AXES)[Math.min(4, tier)];
    }

    private static void tool(Menu m, int slot, Arena a, Player p, boolean pick, Price first) {
        Arena.PlayerKit kit = a.kit(p);
        int now = pick ? kit.pickaxe : kit.axe;
        String what = pick ? "Pickaxe" : "Axe";
        if (now >= 4) {
            m.button(slot, Menu.item(toolMaterial(pick, 4), "<white><bold>" + what, "<green>Fully upgraded."), null);
            return;
        }
        Price price = now == 0 ? first : TOOL_PRICES[now + 1];
        m.button(slot, Menu.item(toolMaterial(pick, now + 1), "<white><bold>" + what + " " + roman(now + 1), price.text(),
                "<gray>Goes down one level when you die."), c -> {
            if (!pay(p, price)) return;
            if (pick) kit.pickaxe++; else kit.axe++;
            a.giveTools(p);
            open(a, p);
        });
    }

    static String roman(int n) {
        return switch (n) { case 1 -> "I"; case 2 -> "II"; case 3 -> "III"; case 4 -> "IV"; default -> String.valueOf(n); };
    }

    // ---------------------------------------------------------------- the shop editor (map makers)

    private static final Material[] CURRENCIES = {Material.IRON_INGOT, Material.GOLD_INGOT, Material.DIAMOND, Material.EMERALD};

    /** Lets a map maker pick what this map's Item Shop sells and for how much. */
    static void editor(Player p, GameMap map) {
        Menu m = new Menu(6, "<dark_gray>Item Shop for this map").plain();
        ConfigurationSection d = map.data();
        for (Entry e : CATALOG) {
            boolean on = on(map, e);
            Price price = price(map, e);
            ItemStack icon = e.icon(Team.RED);
            if (!on) icon = new ItemStack(Material.GRAY_STAINED_GLASS_PANE);
            icon.editMeta(meta -> {
                meta.displayName(Msg.parse((on ? "<white><bold>" : "<dark_gray><st>") + e.name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
                List<net.kyori.adventure.text.Component> lore = new ArrayList<>();
                for (String l : new String[] {on ? "<green>Sold on this map" : "<red>Not sold on this map", price.text()
                        + (price.equals(e.price) ? "" : " <dark_gray>(normally " + e.price.text().replace("<gray>Cost: ", "") + "<dark_gray>)"),
                        "", "<yellow>Left-click: <gray>sell it or not", "<yellow>Right-click: <gray>price +1", "<yellow>Shift + right-click: <gray>price -1",
                        "<yellow>Shift + left-click: <gray>pay with something else"}) {
                    lore.add(Msg.parse(l).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
                }
                meta.lore(lore);
            });
            m.button(e.slot, icon, c -> {
                if (!map.canEdit(p)) return;
                if (c == ClickType.LEFT) {
                    List<String> off = new ArrayList<>(d.getStringList("shop.off"));
                    if (!off.remove(e.id)) off.add(e.id);
                    d.set("shop.off", off.isEmpty() ? null : off);
                } else {
                    Price now = price(map, e);
                    Price next = switch (c) {
                        case RIGHT -> new Price(now.currency(), Math.min(64, now.amount() + 1));
                        case SHIFT_RIGHT -> new Price(now.currency(), Math.max(0, now.amount() - 1));
                        case SHIFT_LEFT -> {
                            int i = 0;
                            while (CURRENCIES[i] != now.currency()) i++;
                            yield new Price(CURRENCIES[(i + 1) % CURRENCIES.length], now.amount());
                        }
                        default -> now;
                    };
                    d.set("shop.price." + e.id, next.equals(e.price) ? null : next.save());
                }
                map.save();
                editor(p, map);
            });
        }
        m.button(4, Menu.item(Material.WRITABLE_BOOK, "<gold><bold>This map's Item Shop", "<gray>Turn items on or off and set prices.",
                "<gray>Players see these changes when", "<gray>they play this map."), null);
        m.button(53, Menu.item(Material.BARRIER, "<red><bold>Back to normal", "<gray>Sell everything at normal prices."), c -> {
            if (!map.canEdit(p)) return;
            d.set("shop", null);
            map.save();
            editor(p, map);
        });
        m.open(p);
    }

    // ---------------------------------------------------------------- Team Upgrades

    static void upgrades(Arena a, Player p) {
        Team t = a.teamOf(p);
        if (t == null) return;
        Arena.TeamState s = a.state(t);
        Menu m = new Menu(3, "<dark_gray>Team Upgrades").plain();
        level(m, 10, p, Material.IRON_SWORD, "Sharpened Swords", "Sharpness I on your team's swords.", s.sharpness, 1, new int[] {4},
                () -> { s.sharpness++; a.refreshTeam(t); }, a);
        level(m, 11, p, Material.IRON_CHESTPLATE, "Reinforced Armor", "Protection on your team's armor.", s.protection, 3, new int[] {2, 4, 8},
                () -> { s.protection++; a.refreshTeam(t); }, a);
        level(m, 12, p, Material.GOLDEN_PICKAXE, "Maniac Miner", "Haste for your team.", s.haste, 2, new int[] {2, 4},
                () -> s.haste++, a);
        level(m, 14, p, Material.FURNACE, "Forge", "Your generator drops faster.\nLevel 3 adds emeralds.", s.forge, 3, new int[] {2, 4, 6},
                () -> s.forge++, a);
        level(m, 15, p, Material.BEACON, "Heal Pool", "Regeneration near your base.", s.healPool ? 1 : 0, 1, new int[] {1},
                () -> s.healPool = true, a);
        m.open(p);
    }

    private static void level(Menu m, int slot, Player p, Material icon, String name, String what, int now, int max, int[] costs, Runnable buy, Arena a) {
        String status = now >= max ? "<green>Maxed out." : new Price(Material.DIAMOND, costs[now]).text() + " <gray>(level " + roman(now + 1) + ")";
        Consumer<org.bukkit.event.inventory.ClickType> click = now >= max ? null : c -> {
            if (!pay(p, diamond(costs[now]))) return;
            buy.run();
            a.teamMessage(a.teamOf(p), "<green>" + p.getName() + " bought <white>" + name + " " + roman(now + 1) + "</white>!");
            upgrades(a, p);
        };
        m.button(slot, Menu.item(icon, "<aqua><bold>" + name, "<gray>" + what, status), click);
    }
}
