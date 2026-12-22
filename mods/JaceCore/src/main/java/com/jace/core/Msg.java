package com.jace.core;

import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.minimessage.tag.resolver.Placeholder;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;

/** Small helpers for sending styled messages. */
public final class Msg {
    public static final MiniMessage MM = MiniMessage.miniMessage();
    public static final String PREFIX = "<dark_gray>[<gradient:#3fbf6f:#5b9cf0>Jace</gradient>]</dark_gray> ";

    private Msg() {}

    /** A placeholder whose value is shown as plain text (safe for player names and messages). */
    public static TagResolver p(String key, Object value) {
        return Placeholder.unparsed(key, String.valueOf(value));
    }

    /** A placeholder whose value is an already-built component. */
    public static TagResolver c(String key, Component value) {
        return Placeholder.component(key, value);
    }

    public static Component parse(String text, TagResolver... tags) {
        return MM.deserialize(text, tags);
    }

    public static void send(CommandSender to, String text, TagResolver... tags) {
        to.sendMessage(MM.deserialize(PREFIX + text, tags));
    }

    public static void raw(CommandSender to, String text, TagResolver... tags) {
        to.sendMessage(MM.deserialize(text, tags));
    }

    public static void broadcast(String text, TagResolver... tags) {
        Bukkit.getServer().sendMessage(MM.deserialize(text, tags));
    }

    public static void error(CommandSender to, String text, TagResolver... tags) {
        send(to, "<red>" + text, tags);
    }

    public static void ok(CommandSender to, String text, TagResolver... tags) {
        send(to, "<green>" + text, tags);
    }

    /** Turns "1d2h30m" / "45m" / "2w" into milliseconds, or -1 if it can't be read. */
    public static long parseDuration(String input) {
        long total = 0;
        StringBuilder num = new StringBuilder();
        for (char ch : input.toLowerCase().toCharArray()) {
            if (Character.isDigit(ch)) {
                num.append(ch);
                continue;
            }
            if (num.isEmpty()) return -1;
            long n = Long.parseLong(num.toString());
            num.setLength(0);
            switch (ch) {
                case 's' -> total += n * 1000L;
                case 'm' -> total += n * 60_000L;
                case 'h' -> total += n * 3_600_000L;
                case 'd' -> total += n * 86_400_000L;
                case 'w' -> total += n * 604_800_000L;
                default -> { return -1; }
            }
        }
        if (!num.isEmpty()) return -1;
        return total > 0 ? total : -1;
    }

    /** Turns milliseconds into "2d 3h", "5m 10s" etc. */
    public static String formatDuration(long ms) {
        long s = Math.max(1, ms / 1000);
        long d = s / 86400; s %= 86400;
        long h = s / 3600; s %= 3600;
        long m = s / 60; s %= 60;
        StringBuilder out = new StringBuilder();
        if (d > 0) out.append(d).append("d ");
        if (h > 0) out.append(h).append("h ");
        if (m > 0 && d == 0) out.append(m).append("m ");
        if (s > 0 && d == 0 && h == 0) out.append(s).append("s");
        return out.toString().trim();
    }
}
