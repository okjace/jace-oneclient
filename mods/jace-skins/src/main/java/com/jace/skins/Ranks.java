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
        Hooks.Ranks r = real();
        if (r == null) return false;
        String id = find(r, rank);
        if (id == null) {
            if (warned.add(rank)) log.warning("There's no rank called " + rank + " (ranks: " + r.names() + "). Fix it in config.yml; until then only the permissions work.");
            return false;
        }
        try {
            PlayerData d = JaceCore.get().data().get(p);
            return d != null && r.weight(d) >= weightOf(r, id);
        } catch (Exception e) {
            return false;
        }
    }

    /** Any rank but the lowest (default) one. */
    static boolean aboveDefault(Player p) {
        Hooks.Ranks r = real();
        if (r == null) return false;
        try {
            int min = Integer.MAX_VALUE;
            for (String n : r.names()) min = Math.min(min, weightOf(r, n));
            PlayerData d = JaceCore.get().data().get(p);
            return d != null && r.weight(d) > min;
        } catch (Exception e) {
            return false;
        }
    }

    /** The ranks lower than this player's real rank (to show instead of it while nicked). */
    static java.util.List<String> lowerThan(PlayerData d) {
        Hooks.Ranks r = real();
        java.util.List<String> l = new java.util.ArrayList<>();
        if (r == null || d == null) return l;
        int mine = r.weight(d);
        for (String n : r.names()) if (weightOf(r, n) < mine) l.add(n);
        return l;
    }

    /** The rank's own name, from the name typed (any case, - _ + or "plus"), or null. */
    static String find(String rank) {
        Hooks.Ranks r = real();
        return r == null ? null : find(r, rank);
    }

    static int weightOf(Hooks.Ranks r, String rank) {
        PlayerData probe = new PlayerData(new UUID(0, 0));
        probe.rank = rank;
        return r.weight(probe);
    }

    /** The server's ranks, without the nickname mask on top. */
    static Hooks.Ranks real() {
        Hooks.Ranks r = Hooks.ranks;
        if (r instanceof RankMask m) r = m.inner();
        return r == null || r == Hooks.NO_RANKS ? null : r;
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
