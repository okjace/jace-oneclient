package com.jace.games;

import net.kyori.adventure.text.format.NamedTextColor;
import org.bukkit.Color;
import org.bukkit.Material;

/** Team colors for team games (team 0 = Red, 1 = Blue, ...). */
public enum TeamColor {
    RED("Red", "red", NamedTextColor.RED, Color.RED, Material.RED_WOOL, Material.RED_CONCRETE, Material.RED_BANNER),
    BLUE("Blue", "blue", NamedTextColor.BLUE, Color.BLUE, Material.BLUE_WOOL, Material.BLUE_CONCRETE, Material.BLUE_BANNER),
    GREEN("Green", "green", NamedTextColor.GREEN, Color.LIME, Material.LIME_WOOL, Material.LIME_CONCRETE, Material.LIME_BANNER),
    YELLOW("Yellow", "yellow", NamedTextColor.YELLOW, Color.YELLOW, Material.YELLOW_WOOL, Material.YELLOW_CONCRETE, Material.YELLOW_BANNER);

    public final String display, mm;
    public final NamedTextColor color;
    public final Color leather;
    public final Material wool, concrete, banner;

    TeamColor(String display, String mm, NamedTextColor color, Color leather, Material wool, Material concrete, Material banner) {
        this.display = display;
        this.mm = mm;
        this.color = color;
        this.leather = leather;
        this.wool = wool;
        this.concrete = concrete;
        this.banner = banner;
    }

    public static TeamColor of(int i) {
        return values()[Math.floorMod(i, values().length)];
    }

    public String tag() {
        return "<" + mm + ">" + display + "</" + mm + ">";
    }
}
