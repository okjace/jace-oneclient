package com.jace.core;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer;
import org.bukkit.scoreboard.Objective;
import org.bukkit.scoreboard.Score;

/**
 * Sidebar lines that work on every game version. Each line's own entry name is its text (with old-style color
 * codes), so old clients (1.8 - 1.20.2, through ViaVersion) show the text too; newer clients get the exact colors
 * from the line's display name. Lines that are gone are taken off.
 */
public final class Sidebar {
    private Sidebar() { }

    /** Old clients can't show longer entries (1.8 caps them at 40). */
    private static final int MAX = 40;

    /**
     * A sidebar title: a color fade from one color to the other, or plain (first color) when someone watching is on a
     * game version before 1.13 (those cut titles at 32 letters, and a fade needs a color code for every letter).
     */
    public static Component title(String text, String from, String to, java.util.Collection<? extends org.bukkit.entity.Player> viewers) {
        for (org.bukkit.entity.Player p : viewers) {
            int v = Clients.protocol(p);
            if (v > 0 && v < 393) return Msg.parse("<color:" + from + "><bold>" + text);
        }
        return Msg.parse("<gradient:" + from + ":" + to + "><bold>" + text + "</bold></gradient>");
    }

    public static void set(Objective o, List<String> miniMessageLines) {
        Set<String> used = new HashSet<>();
        int n = miniMessageLines.size();
        for (int i = 0; i < n; i++) {
            Component c = Msg.parse(miniMessageLines.get(i));
            String entry = LegacyComponentSerializer.legacySection().serialize(c);
            if (entry.length() > MAX) entry = entry.substring(0, entry.charAt(MAX - 1) == '§' ? MAX - 1 : MAX);
            if (entry.isEmpty()) entry = " ";
            while (used.contains(entry)) entry = entry.length() + 2 <= MAX ? entry + "§r" : entry.substring(0, entry.length() - 2) + "§" + (char) ('0' + used.size() % 10);
            used.add(entry);
            Score s = o.getScore(entry);
            s.setScore(n - i);
            s.customName(c);
        }
        var board = o.getScoreboard();
        if (board == null) return;
        for (String e : List.copyOf(board.getEntries())) {
            if (used.contains(e)) continue;
            Score s = o.getScore(e);
            if (s.isScoreSet()) s.resetScore();
        }
    }
}
