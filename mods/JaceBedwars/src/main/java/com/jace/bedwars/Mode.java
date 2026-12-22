package com.jace.bedwars;

import com.jace.worlds.GameMap;
import com.jace.worlds.PlayMode;
import java.util.Locale;
import org.bukkit.Material;

/** Ways to play Bedwars, picked first in the menu. teams 0 = every island on the map. */
enum Mode {
    ONES("1v1", 2, 1, Material.WOODEN_SWORD, "<gray>Two teams of one.\n<gray>Just you against one other."),
    TWOS("2v2", 2, 2, Material.STONE_SWORD, "<gray>Two teams of two."),
    THREES("3v3", 2, 3, Material.IRON_SWORD, "<gray>Two teams of three."),
    FOURS("4v4", 2, 4, Material.DIAMOND_SWORD, "<gray>Two teams of four."),
    SOLO("Solo", 0, 1, Material.RED_BED, "<gray>Every island, one player each.\n<gray>Everyone for themselves!"),
    DOUBLES("Doubles", 0, 2, Material.CYAN_BED, "<gray>Every island, two players each.");

    final String nice;
    final int teams, size;
    final PlayMode play;

    Mode(String nice, int teams, int size, Material icon, String about) {
        this.nice = nice;
        this.teams = teams;
        this.size = size;
        this.play = new PlayMode(name().toLowerCase(Locale.ROOT), nice, icon, about);
    }

    static Mode of(PlayMode m) {
        if (m == null) return null;
        for (Mode x : values()) if (x.play.id().equals(m.id())) return x;
        return null;
    }

    /** 1v1-4v4 only show maps with exactly 2 islands; Solo and Doubles only show maps with 3+ islands. */
    boolean fits(GameMap map) {
        int n = Setup.completeTeams(map).size();
        return teams == 2 ? n == 2 : n >= 3;
    }
}
