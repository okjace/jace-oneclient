package com.jace.justice;

import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.web.Site;
import com.jace.core.web.WebEditor;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.NamedTextColor;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.tag.resolver.TagResolver;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.FileConfiguration;

import java.time.Instant;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.Supplier;

/**
 * The punishment messages, laid out like Jace's template:
 * <pre>
 * Jace Server -- Banned
 * Hello Steve, your join request has been denied because you are banned.
 * You can appeal at ... with the code ...
 * Your reason is: ...
 * This will expire ... (or never)
 * </pre>
 * Every line can be changed in config.yml under messages.
 */
final class Notices {

    private final JaceJustice plugin;

    Notices(JaceJustice plugin) {
        this.plugin = plugin;
    }

    private FileConfiguration cfg() { return plugin.getConfig(); }

    private String line(String key, String def) {
        return cfg().getString("messages." + key, def);
    }

    /** "{player}" in a config line becomes a safe placeholder, so names and reasons can't add colors or clicks. */
    private static String tags(String line) {
        return line.replaceAll("\\{([a-z]+)}", "<$1>");
    }

    String reasonText(String reason) {
        return reason == null || reason.isBlank() ? line("no-reason", "no reason given") : reason;
    }

    String expires(long until) {
        if (until <= 0) return line("never", "never");
        ZoneId zone;
        try {
            zone = ZoneId.of(cfg().getString("messages.time-zone", "America/New_York"));
        } catch (RuntimeException bad) {
            zone = ZoneId.systemDefault();
        }
        String when = DateTimeFormatter.ofPattern("MMM d, yyyy 'at' h:mm a z", Locale.US).format(Instant.ofEpochMilli(until).atZone(zone));
        long left = until - System.currentTimeMillis();
        return "on " + when + (left > 0 ? " (in " + Msg.formatDuration(Math.max(1000, left)) + ")" : "");
    }

    /**
     * Builds the message. kind is ban, mute, jail, warn, unban or unmute. hello is the key under messages.hello.
     * Leave appeal or expires null to skip that line.
     */
    Component build(String kind, String hello, String player, String reason, String expires, Component appeal, TagResolver... extra) {
        List<TagResolver> tags = new ArrayList<>(List.of(extra));
        tags.add(Msg.p("player", player == null ? "" : player));
        tags.add(Msg.p("punishment", line("names." + kind, defaultName(kind))));
        tags.add(Msg.p("reason", reasonText(reason)));
        if (expires != null) tags.add(Msg.p("expires", expires));
        if (appeal != null) tags.add(Msg.c("appeal", appeal));
        TagResolver all = TagResolver.resolver(tags);
        List<String> lines = new ArrayList<>();
        lines.add(line("title", "<red><b>Jace Server -- {punishment}</b></red>"));
        lines.add(line("hello." + hello, defaultHello(hello)));
        if (appeal != null) lines.add(line("appeal", "<gray>{appeal}</gray>"));
        boolean lifted = kind.startsWith("un");
        lines.add(lifted ? line("reason-lifted", "<gray>The reason is: <white>{reason}</white></gray>")
                : line("reason", "<gray>Your reason is: <white>{reason}</white></gray>"));
        if (expires != null) lines.add(line("expires", "<gray>This will expire <white>{expires}</white></gray>"));
        Component out = Component.empty();
        for (int i = 0; i < lines.size(); i++) {
            if (i > 0) out = out.append(Component.newline());
            out = out.append(Msg.MM.deserialize(tags(lines.get(i)), all));
        }
        return out;
    }

    private static String defaultName(String kind) {
        return switch (kind) {
            case "ban" -> "Banned";
            case "mute" -> "Muted";
            case "jail" -> "Jailed";
            case "warn" -> "Warning";
            case "unban" -> "Unbanned";
            case "unmute" -> "Unmuted";
            case "unjail" -> "Unjailed";
            case "unwarn" -> "Warn Removed";
            default -> kind;
        };
    }

    private static String defaultHello(String key) {
        return switch (key) {
            case "ban-join" -> "<gray>Hello <white>{player}</white>, your join request has been denied because you are <red>banned</red>.</gray>";
            case "ban-kick" -> "<gray>Hello <white>{player}</white>, you have been removed from the server because you are <red>banned</red>.</gray>";
            case "mute" -> "<gray>Hello <white>{player}</white>, you can't chat because you are <red>muted</red>.</gray>";
            case "jail" -> "<gray>Hello <white>{player}</white>, you have been sent to <red>jail</red>. Mine <white>{coal}</white> coal to get out.</gray>";
            case "warn" -> "<gray>Hello <white>{player}</white>, you have been <gold>warned</gold> by <white>{by}</white>.</gray>";
            case "unban" -> "<gray>Welcome back <white>{player}</white>, you have been <green>unbanned</green> by <white>{by}</white>.</gray>";
            case "unmute" -> "<gray>Hello <white>{player}</white>, you have been <green>unmuted</green> by <white>{by}</white>.</gray>";
            case "unjail" -> "<gray>Hello <white>{player}</white>, you have been <green>let out of jail</green> by <white>{by}</white>. Your rank and permissions are back.</gray>";
            case "unwarn" -> "<gray>Hello <white>{player}</white>, a warn was <green>taken back</green> by <white>{by}</white>.</gray>";
            default -> "<gray>Hello <white>{player}</white>.</gray>";
        };
    }

    // ---- the appeal line ------------------------------------------------------------------------

    /** For a ban: the website and the code, or the code for staff when the website is off. Main thread. */
    Component banAppeal(UUID id, String name, String reason) {
        String code = plugin.appeals().codeFor(id, name, reason);
        WebEditor web = JaceCore.get().webEditor();
        if (web != null && web.running()) {
            String shown = Site.shortUrl() + Appeals.PATH;
            return Msg.MM.deserialize(tags(line("appeal-web", "You can appeal at <white><u>{link}</u></white> with the code <yellow><b>{code}</b></yellow>")),
                    Msg.p("link", shown), Msg.p("code", code));
        }
        return Msg.MM.deserialize(tags(line("appeal-no-web", "You can appeal by giving a staff member this code: <yellow><b>{code}</b></yellow>")),
                Msg.p("code", code));
    }

    /** For a punishment they see in game: a /appeal command they can click. */
    Component gameAppeal(String command) {
        Component cmd = Component.text(command, NamedTextColor.WHITE, TextDecoration.UNDERLINED)
                .clickEvent(ClickEvent.suggestCommand(command + " "));
        return Msg.MM.deserialize(tags(line("appeal-game", "You can appeal at {command}")), Msg.c("command", cmd));
    }

    /** Runs on the main thread and waits, for login events. */
    Component sync(Supplier<Component> make) {
        if (Bukkit.isPrimaryThread()) return make.get();
        try {
            return Bukkit.getScheduler().callSyncMethod(plugin, make::get).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return Component.text("You are banned from this server.");
        }
    }

    // ---- each kind ------------------------------------------------------------------------------

    Component ban(UUID id, String player, String reason, long until, boolean joining) {
        return build("ban", joining ? "ban-join" : "ban-kick", player, reason, expires(until), banAppeal(id, player, reason));
    }

    Component mute(String player, String reason, long until) {
        return build("mute", "mute", player, reason, expires(until), gameAppeal("/appeal mute"));
    }

    Component jail(Store.Jail j, String player) {
        String exp = j.until > 0 ? expires(j.until) + ", or when you mine your coal" : "when you mine " + Coal.text(j.left()) + " more coal";
        Component appeal = plugin.jail() != null && plugin.jail().canAppeal() ? gameAppeal("/appeal jail") : null;
        return build("jail", "jail", player, j.reason, exp, appeal, Msg.p("coal", Coal.text(j.left())), Msg.p("by", j.by));
    }

    Component warn(Store.Warn w, String player) {
        return build("warn", "warn", player, w.reason, expires(w.until), gameAppeal("/appeal warn " + w.number), Msg.p("by", w.by));
    }

    Component lifted(String kind, String player, String by, String reason) {
        return build(kind, kind, player, reason, null, null, Msg.p("by", by));
    }
}
