package com.jace.bedwars;

import java.util.Locale;
import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Material;

/** The team colors a Bedwars map can have. */
enum Team {
    RED("Red", "red", NamedTextColor.RED, Color.RED, Material.RED_WOOL, Material.RED_BED, Material.RED_STAINED_GLASS, "§c"),
    BLUE("Blue", "blue", NamedTextColor.BLUE, Color.BLUE, Material.BLUE_WOOL, Material.BLUE_BED, Material.BLUE_STAINED_GLASS, "§9"),
    GREEN("Green", "green", NamedTextColor.GREEN, Color.LIME, Material.LIME_WOOL, Material.LIME_BED, Material.LIME_STAINED_GLASS, "§a"),
    YELLOW("Yellow", "yellow", NamedTextColor.YELLOW, Color.YELLOW, Material.YELLOW_WOOL, Material.YELLOW_BED, Material.YELLOW_STAINED_GLASS, "§e"),
    AQUA("Aqua", "aqua", NamedTextColor.AQUA, Color.AQUA, Material.CYAN_WOOL, Material.CYAN_BED, Material.CYAN_STAINED_GLASS, "§b"),
    WHITE("White", "white", NamedTextColor.WHITE, Color.WHITE, Material.WHITE_WOOL, Material.WHITE_BED, Material.WHITE_STAINED_GLASS, "§f"),
    PINK("Pink", "light_purple", NamedTextColor.LIGHT_PURPLE, Color.FUCHSIA, Material.PINK_WOOL, Material.PINK_BED, Material.PINK_STAINED_GLASS, "§d"),
    GRAY("Gray", "gray", NamedTextColor.GRAY, Color.GRAY, Material.GRAY_WOOL, Material.GRAY_BED, Material.GRAY_STAINED_GLASS, "§7");

    final String display;
    /** MiniMessage color name, e.g. "red". */
    final String mm;
    final NamedTextColor color;
    final Color leather;
    final Material wool, bed, glass;
    final String legacy;

    Team(String display, String mm, NamedTextColor color, Color leather, Material wool, Material bed, Material glass, String legacy) {
        this.display = display;
        this.mm = mm;
        this.color = color;
        this.leather = leather;
        this.wool = wool;
        this.bed = bed;
        this.glass = glass;
        this.legacy = legacy;
    }

    String key() { return name().toLowerCase(Locale.ROOT); }
    String tag() { return "<" + mm + ">" + display + "</" + mm + ">"; }
    char letter() { return display.charAt(0); }

    static Team of(String key) {
        try { return valueOf(key.toUpperCase(Locale.ROOT)); } catch (IllegalArgumentException e) { return null; }
    }
}
