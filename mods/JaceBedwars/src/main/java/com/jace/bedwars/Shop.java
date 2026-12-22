package com.jace.bedwars;

import com.jace.core.Msg;
import com.jace.worlds.Menu;
import java.util.function.Consumer;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;

/** The Item Shop and Team Upgrades menus. */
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
    }

    static Price iron(int n) { return new Price(Material.IRON_INGOT, n); }
    static Price gold(int n) { return new Price(Material.GOLD_INGOT, n); }
    static Price emerald(int n) { return new Price(Material.EMERALD, n); }
    static Price diamond(int n) { return new Price(Material.DIAMOND, n); }

    /** Takes the price from the player if they can pay. */
    static boolean pay(Player p, Price price) {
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

    // ---------------------------------------------------------------- Item Shop

    static void open(Arena a, Player p) {
        Team t = a.teamOf(p);
        if (t == null) return;
        Menu m = new Menu(6, "<dark_gray>Item Shop").plain();   // you pay with the iron and gold in your inventory
        // Blocks
        sell(m, 10, a, p, new ItemStack(t.wool, 16), "Wool ×16", iron(4), null);
        sell(m, 11, a, p, new ItemStack(Material.OAK_PLANKS, 16), "Wood ×16", gold(4), null);
        sell(m, 12, a, p, new ItemStack(t.glass, 4), "Blast-proof glass ×4", iron(12), "Explosions can't break it.");
        sell(m, 13, a, p, new ItemStack(Material.END_STONE, 12), "End stone ×12", iron(24), null);
        sell(m, 14, a, p, new ItemStack(Material.LADDER, 8), "Ladder ×8", iron(4), null);
        sell(m, 15, a, p, new ItemStack(Material.OBSIDIAN, 4), "Obsidian ×4", emerald(4), null);
        // Weapons
        upgradeSword(m, 19, a, p, Material.STONE_SWORD, "Stone sword", iron(10));
        upgradeSword(m, 20, a, p, Material.IRON_SWORD, "Iron sword", gold(7));
        upgradeSword(m, 21, a, p, Material.DIAMOND_SWORD, "Diamond sword", emerald(4));
        ItemStack kb = new ItemStack(Material.STICK);
        kb.addUnsafeEnchantment(Enchantment.KNOCKBACK, 1);
        sell(m, 22, a, p, kb, "Knockback stick", gold(5), null);
        sell(m, 23, a, p, new ItemStack(Material.BOW), "Bow", gold(12), null);
        sell(m, 24, a, p, new ItemStack(Material.ARROW, 6), "Arrows ×6", gold(2), null);
        // Armor and tools
        armor(m, 28, a, p, 1, Material.CHAINMAIL_BOOTS, "Chainmail armor", iron(24));
        armor(m, 29, a, p, 2, Material.IRON_BOOTS, "Iron armor", gold(12));
        armor(m, 30, a, p, 3, Material.DIAMOND_BOOTS, "Diamond armor", emerald(6));
        tool(m, 32, a, p, true);
        tool(m, 33, a, p, false);
        Arena.PlayerKit kit = a.kit(p);
        m.button(34, Menu.item(Material.SHEARS, "<white><bold>Shears", kit.shears ? "<green>You have them." : iron(20).text(), "<gray>Kept when you die."), c -> {
            if (kit.shears || !pay(p, iron(20))) return;
            kit.shears = true;
            p.getInventory().addItem(Arena.unbreakable(new ItemStack(Material.SHEARS)));
            open(a, p);
        });
        // Utility
        sell(m, 37, a, p, new ItemStack(Material.GOLDEN_APPLE), "Golden apple", gold(3), null);
        sell(m, 38, a, p, JaceBedwars.get().tag(Menu.item(Material.FIRE_CHARGE, "<gold><bold>Fireball", "<gray>Right-click to throw."), "fireball"),
                "Fireball", iron(40), "Right-click to throw.");
        sell(m, 39, a, p, new ItemStack(Material.TNT), "TNT", gold(4), "Lights itself when placed.");
        sell(m, 40, a, p, new ItemStack(Material.ENDER_PEARL), "Ender pearl", emerald(4), null);
        sell(m, 41, a, p, new ItemStack(Material.COBWEB, 2), "Cobweb ×2", iron(8), null);
        m.button(49, Menu.item(Material.DIAMOND, "<aqua><bold>Team Upgrades", "<gray>Find the upgrades shopkeeper,", "<gray>paid in diamonds."), null);
        m.open(p);
    }

    private static void sell(Menu m, int slot, Arena a, Player p, ItemStack item, String name, Price price, String note) {
        ItemStack icon = item.clone();
        icon.editMeta(meta -> {
            meta.displayName(Msg.parse("<white><bold>" + name).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            var lore = new java.util.ArrayList<net.kyori.adventure.text.Component>();
            lore.add(Msg.parse(price.text()).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            if (note != null) lore.add(Msg.parse("<gray>" + note).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false));
            meta.lore(lore);
        });
        m.button(slot, icon, c -> {
            if (!pay(p, price)) return;
            ItemStack give = item.clone();
            if (give.getType() == Material.STICK) give = Arena.unbreakable(give);
            if (give.getType() == Material.BOW) give = Arena.unbreakable(give);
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
    private static final Price[] TOOL_PRICES = {null, iron(10), iron(10), gold(3), gold(6)};

    static Material toolMaterial(boolean pick, int tier) {
        return tier <= 0 ? null : (pick ? PICKS : AXES)[Math.min(4, tier)];
    }

    private static void tool(Menu m, int slot, Arena a, Player p, boolean pick) {
        Arena.PlayerKit kit = a.kit(p);
        int now = pick ? kit.pickaxe : kit.axe;
        String what = pick ? "Pickaxe" : "Axe";
        if (now >= 4) {
            m.button(slot, Menu.item(toolMaterial(pick, 4), "<white><bold>" + what, "<green>Fully upgraded."), null);
            return;
        }
        Price price = TOOL_PRICES[now + 1];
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
