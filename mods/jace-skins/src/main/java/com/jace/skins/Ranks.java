package com.jace.skins;

import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.data.PlayerData;
import org.bukkit.entity.Player;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.UUID;
import java.util.logging.Logger;

/** "This rank or higher", using the server's ranks (Jace Ranks) through Jace Core. */
final class Ranks {
    private static final Set<String> warned = new HashSet<>();

    private Ranks() { }

    /** True if the player's rank is {@code rank} or higher. False if ranks aren't there or there's no such rank. */
    static boolean atLeast(Player p, String rank, Logger log) {
        if (rank == null || rank.isBlank()) return false;
        Hooks.Ranks r = Hooks.ranks;
        if (r == null || r == Hooks.NO_RANKS) return false;
        String id = find(r, rank);
        if (id == null) {
            if (warned.add(rank)) log.warning("There's no rank called " + rank + " (ranks: " + r.names() + "). Fix it in config.yml; until then only the permissions work.");
            return false;
        }
        try {
            PlayerData probe = new PlayerData(new UUID(0, 0));
            probe.rank = id;
            PlayerData d = JaceCore.get().data().get(p);
            return d != null && r.weight(d) >= r.weight(probe);
        } catch (Exception e) {
            return false;
        }
    }

    private static String find(Hooks.Ranks r, String rank) {
        String want = norm(rank);
        for (String n : r.names()) if (norm(n).equals(want)) return n;
        return null;
    }

    /** "MVP-Jace+", "mvp_jace_plus" and "MVP Jace+" are the same rank. */
    static String norm(String s) {
        return s.toLowerCase(Locale.ROOT).replace("plus", "+").replaceAll("[^a-z0-9+]", "");
    }
}
