package com.jace.justice;

import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.commands.JCmd;
import com.jace.core.data.PlayerData;
import com.jace.core.web.Site;
import com.jace.core.web.WebEditor;
import com.destroystokyo.paper.profile.PlayerProfile;
import com.sun.net.httpserver.HttpExchange;
import io.papermc.paper.ban.BanListType;
import io.papermc.paper.event.connection.PlayerConnectionValidateLoginEvent;
import io.papermc.paper.connection.PlayerLoginConnection;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.Bukkit;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerPreLoginEvent;

import java.io.IOException;
import java.io.InputStream;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

/** Appeals for jails, warns, mutes and bans. Players send them, staff accept or deny them. */
final class Appeals implements Listener {

    static final String PATH = "/appeal";
    private static final String CODE_CHARS = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
    private final JaceJustice plugin;
    private final SecureRandom random = new SecureRandom();
    private final Map<String, List<Long>> webTries = new HashMap<>();
    private boolean routed;

    Appeals(JaceJustice plugin) {
        this.plugin = plugin;
    }

    private Store store() { return plugin.store(); }

    // ---- making an appeal ---------------------------------------------------------------------

    /** Files an appeal, or says why it can't be. Returns the appeal or null. */
    Store.Appeal file(CommandSender to, UUID id, String name, String type, int ref, String message) {
        Store.Appeal last = store().latest(id, type, ref);
        if (last != null && last.status.equals("open")) {
            if (to != null) Msg.error(to, "You already appealed that. Staff will look at it soon.");
            return null;
        }
        long wait = TimeUnit.HOURS.toMillis(plugin.getConfig().getLong("appeals.wait-after-deny-hours", 24));
        if (last != null && last.status.equals("denied") && System.currentTimeMillis() - last.decided < wait) {
            if (to != null) Msg.error(to, "That appeal was denied. You can appeal it again in "
                    + Msg.formatDuration(wait - (System.currentTimeMillis() - last.decided)) + ".");
            return null;
        }
        Store.Appeal a = new Store.Appeal();
        a.number = store().nextAppeal++;
        a.id = id; a.name = name; a.type = type; a.ref = ref; a.message = message; a.at = System.currentTimeMillis();
        store().appeals.add(a);
        store().save();
        plugin.toStaff("jacejustice.appeals", "<yellow>New appeal #" + a.number + "</yellow> from <white><n></white> about their " + a.what()
                + ": <gray><m></gray> <click:run_command:'/appeals view " + a.number + "'><aqua>[Look]</aqua></click>",
                Msg.p("n", name), Msg.p("m", message));
        return a;
    }

    JCmd appealCommand() {
        return JCmd.of("appeal", "Appeal a jail, warn, mute or ban").usage("/appeal [jail|mute|warn <number>] <why>").perm(null).players()
                .run((s, a) -> appeal((Player) s, a))
                .complete((s, a) -> a.length == 1 ? JCmd.filter(List.of("jail", "mute", "warn"), a[0]) : List.of());
    }

    private void appeal(Player p, String[] a) {
        UUID id = JusticeApi.identity(p);
        Store.Jail j = store().jails.get(id);
        List<Store.Warn> warns = store().warnsOf(id);
        PlayerData d = JaceCore.get().data().get(p);
        boolean muted = d != null && d.isMuted();
        if (a.length == 0) {
            if (j == null && warns.isEmpty() && !muted) {
                Msg.send(p, "<green>You have nothing to appeal.");
                return;
            }
            Msg.send(p, "<gold>What you can appeal:");
            if (j != null) Msg.raw(p, " <click:suggest_command:'/appeal jail '><white>Jail</white> <gray>(mine " + Math.max(0, j.needed - j.mined)
                    + " more coal)</gray> <aqua>[Appeal]</aqua></click>");
            if (muted) Msg.raw(p, " <click:suggest_command:'/appeal mute '><white>Mute</white> <gray>(<r>)</gray> <aqua>[Appeal]</aqua></click>",
                    Msg.p("r", d.muteReason == null ? "no reason given" : d.muteReason));
            for (Store.Warn w : warns) Msg.raw(p, " <click:suggest_command:'/appeal warn " + w.number + " '><white>Warn #" + w.number
                    + "</white> <gray>(<r>)</gray> <aqua>[Appeal]</aqua></click>", Msg.p("r", w.reason));
            Msg.send(p, "<gray>Click one, then say why it should be lifted.");
            return;
        }
        String type = a[0].toLowerCase(Locale.ROOT);
        int ref = 0, from = 1;
        switch (type) {
            case "jail" -> {
                if (j == null) { Msg.error(p, "You're not in jail."); return; }
            }
            case "mute" -> {
                if (!muted) { Msg.error(p, "You're not muted."); return; }
            }
            case "warn", "warning" -> {
                type = "warn";
                if (a.length < 2) { Msg.error(p, "Which warn? /appeal warn <number> <why> (see /warns)"); return; }
                try { ref = Integer.parseInt(a[1].replace("#", "")); } catch (NumberFormatException e) { ref = -1; }
                Store.Warn w = store().warn(ref);
                if (w == null || !w.id.equals(id)) { Msg.error(p, "You don't have warn " + a[1] + ". See /warns."); return; }
                from = 2;
            }
            case "ban" -> { Msg.error(p, "You're not banned."); return; }
            default -> { Msg.error(p, "Appeal what? /appeal jail, /appeal mute or /appeal warn <number>, then why."); return; }
        }
        String message = JaceJustice.join(a, from);
        if (message.length() < 5) { Msg.error(p, "Say why it should be lifted: /appeal " + type + (ref > 0 ? " " + ref : "") + " <why>"); return; }
        if (message.length() > 500) message = message.substring(0, 500);
        Store.Appeal ap = file(p, id, p.getName(), type, ref, message);
        if (ap != null) Msg.ok(p, "Appeal #" + ap.number + " sent. Staff will accept or deny it, and you'll hear back here.");
    }

    // ---- staff --------------------------------------------------------------------------------

    JCmd appealsCommand() {
        return JCmd.of("appeals", "See, accept and deny appeals").usage("/appeals [view|accept|deny <number> [note]] | /appeals all")
                .perm("jacejustice.appeals")
                .run(this::appeals)
                .complete((s, a) -> {
                    if (a.length == 1) return JCmd.filter(List.of("view", "accept", "deny", "all"), a[0]);
                    if (a.length == 2) {
                        List<String> l = new ArrayList<>();
                        for (Store.Appeal ap : store().open()) l.add(String.valueOf(ap.number));
                        return JCmd.filter(l, a[1]);
                    }
                    return List.of();
                });
    }

    private void appeals(CommandSender s, String[] a) {
        if (a.length == 0 || a[0].equalsIgnoreCase("all")) {
            List<Store.Appeal> list = a.length == 0 ? store().open() : store().appeals;
            if (list.isEmpty()) { Msg.send(s, "<green>No open appeals."); return; }
            Msg.send(s, "<gold>" + (a.length == 0 ? "Open appeals" : "All appeals") + " (" + list.size() + "):");
            int from = Math.max(0, list.size() - 15);
            for (Store.Appeal ap : list.subList(from, list.size())) line(s, ap);
            return;
        }
        if (a.length < 2) { Msg.error(s, "Usage: /appeals view|accept|deny <number> [note]"); return; }
        Store.Appeal ap;
        try { ap = store().appeal(Integer.parseInt(a[1].replace("#", ""))); } catch (NumberFormatException e) { ap = null; }
        if (ap == null) { Msg.error(s, "There's no appeal " + a[1] + "."); return; }
        String note = JaceJustice.join(a, 2);
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "view" -> view(s, ap);
            case "accept" -> decide(s, ap, true, note);
            case "deny" -> decide(s, ap, false, note);
            default -> Msg.error(s, "Usage: /appeals view|accept|deny <number> [note]");
        }
    }

    private void line(CommandSender s, Store.Appeal ap) {
        Msg.raw(s, " <click:run_command:'/appeals view " + ap.number + "'><gray>#" + ap.number + "</gray> <white><n></white> <gray>" + ap.what()
                + " · " + ap.status + " · " + JaceJustice.ago(ap.at) + " ago</gray></click>", Msg.p("n", ap.name));
    }

    private void view(CommandSender s, Store.Appeal ap) {
        Msg.send(s, "<gold>Appeal #" + ap.number + "</gold> <gray>from</gray> <white><n></white> <gray>about their " + ap.what() + ", " + JaceJustice.ago(ap.at) + " ago",
                Msg.p("n", ap.name));
        Msg.raw(s, " <gray>They say:</gray> <white><m>", Msg.p("m", ap.message));
        Msg.raw(s, " <gray>What it's about:</gray> <white><w>", Msg.p("w", about(ap)));
        if (ap.status.equals("open")) {
            Msg.raw(s, " <click:run_command:'/appeals accept " + ap.number + "'><green>[Accept and lift it]</green></click>  "
                    + "<click:suggest_command:'/appeals deny " + ap.number + " '><red>[Deny]</red></click>");
        } else {
            Msg.raw(s, " <gray>" + ap.status + " by <r>" + (ap.note == null || ap.note.isEmpty() ? "" : ": <n>"),
                    Msg.p("r", ap.reviewer == null ? "?" : ap.reviewer), Msg.p("n", ap.note == null ? "" : ap.note));
        }
    }

    private String about(Store.Appeal ap) {
        return switch (ap.type) {
            case "jail" -> {
                Store.Jail j = store().jails.get(ap.id);
                yield j == null ? "no longer in jail" : "jailed by " + j.by + (j.reason.isEmpty() ? "" : " for " + j.reason) + ", mined " + j.mined + "/" + j.needed;
            }
            case "warn" -> {
                Store.Warn w = store().warn(ap.ref);
                yield w == null ? "that warn was already taken back" : "warned by " + w.by + ": " + w.reason;
            }
            case "mute" -> {
                PlayerData d = JaceCore.get().data().find(ap.id);
                yield d == null || !d.isMuted() ? "no longer muted" : "muted" + (d.muteReason == null ? "" : " for " + d.muteReason);
            }
            case "ban" -> {
                Store.BanCode c = null;
                for (Store.BanCode b : store().codes.values()) if (b.id.equals(ap.id)) c = b;
                yield c == null || c.reason == null || c.reason.isEmpty() ? "banned" : c.reason;
            }
            default -> ap.type;
        };
    }

    void decide(CommandSender s, Store.Appeal ap, boolean accept, String note) {
        if (!ap.status.equals("open")) { Msg.error(s, "Appeal #" + ap.number + " was already " + ap.status + "."); return; }
        ap.status = accept ? "accepted" : "denied";
        ap.reviewer = JaceJustice.by(s);
        ap.note = note;
        ap.decided = System.currentTimeMillis();
        String done = accept ? lift(ap) : "";
        store().save();
        plugin.toStaff("jacejustice.appeals", "Appeal #" + ap.number + " from <white><n></white> was " + (accept ? "<green>accepted" : "<red>denied")
                + "</green></red> by <white><by></white>." + (done.isEmpty() ? "" : " <gray><d>"),
                Msg.p("n", ap.name), Msg.p("by", ap.reviewer), Msg.p("d", done));
        Player p = plugin.online(ap.id);
        if (p != null) tellDecision(p, ap);
    }

    /** Lifts what the appeal was about. Returns a short note on what was lifted. */
    private String lift(Store.Appeal ap) {
        String done;
        switch (ap.type) {
            case "jail" -> done = plugin.jail().release(ap.id, "your appeal was accepted") ? "Let out of jail." : "They were already out of jail.";
            case "warn" -> {
                Store.Warn w = store().warn(ap.ref);
                if (w != null) store().warns.remove(w);
                done = w != null ? "Warn #" + ap.ref + " taken back." : "That warn was already gone.";
            }
            case "mute" -> {
                PlayerData d = JaceCore.get().data().find(ap.id);
                if (d != null && d.muteUntil != 0) {
                    d.muteUntil = 0;
                    d.muteReason = null;
                    d.changed();
                    JaceCore.get().data().save(d);
                }
                done = "Unmuted.";
            }
            case "ban" -> {
                done = unban(ap.id, ap.name) ? "Unbanned." : "Not in the server's ban list (check your ban plugin).";
                store().codes.values().removeIf(c -> c.id.equals(ap.id));
            }
            default -> done = "";
        }
        for (String cmd : plugin.getConfig().getStringList("appeals.accept-commands." + ap.type)) {
            if (cmd.isBlank()) continue;
            Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd.replace("{player}", ap.name));
        }
        return done;
    }

    private boolean unban(UUID id, String name) {
        boolean was = false;
        try {
            ProfileBanList list = Bukkit.getBanList(BanListType.PROFILE);
            PlayerProfile profile = Bukkit.createProfile(id, name);
            if (list.isBanned(profile)) {
                list.pardon(profile);
                was = true;
            }
        } catch (RuntimeException e) {
            plugin.getLogger().warning("Couldn't unban " + name + ": " + e);
        }
        return was;
    }

    private void tellDecision(Player p, Store.Appeal ap) {
        if (ap.status.equals("accepted")) {
            Msg.send(p, "<green>Your appeal about your " + ap.what() + " was accepted" + (ap.note == null || ap.note.isEmpty() ? "." : ": <white><n>"),
                    Msg.p("n", ap.note == null ? "" : ap.note));
        } else {
            Msg.send(p, "<red>Your appeal about your " + ap.what() + " was denied" + (ap.note == null || ap.note.isEmpty() ? "." : ": <white><n>"),
                    Msg.p("n", ap.note == null ? "" : ap.note));
        }
        ap.told = true;
        store().save();
    }

    void joined(Player p) {
        UUID id = JusticeApi.identity(p);
        for (Store.Appeal ap : new ArrayList<>(store().appeals)) {
            if (!ap.told && !ap.status.equals("open") && (ap.id.equals(id) || ap.id.equals(p.getUniqueId()))) tellDecision(p, ap);
        }
        if (p.hasPermission("jacejustice.appeals")) {
            int open = store().open().size();
            if (open > 0) Msg.send(p, "<yellow>" + open + " appeal" + (open == 1 ? " is" : "s are") + " waiting. <click:run_command:'/appeals'><aqua>[See them]</aqua></click>");
        }
    }

    // ---- banned players: a code on the kick screen, typed on the website ------------------------

    private String codeFor(UUID id, String name, String reason) {
        for (Store.BanCode c : store().codes.values()) {
            if (c.id.equals(id)) {
                c.name = name;
                if (reason != null && !reason.isEmpty()) c.reason = reason;
                return c.code;
            }
        }
        StringBuilder b = new StringBuilder();
        for (int i = 0; i < 8; i++) b.append(CODE_CHARS.charAt(random.nextInt(CODE_CHARS.length())));
        Store.BanCode c = new Store.BanCode();
        c.code = b.toString(); c.id = id; c.name = name; c.reason = reason == null ? "" : reason;
        store().codes.put(c.code, c);
        store().save();
        return c.code;
    }

    private Component appealLines(UUID id, String name, String reason) {
        String code;
        try {
            code = Bukkit.isPrimaryThread() ? codeFor(id, name, reason)
                    : Bukkit.getScheduler().callSyncMethod(plugin, () -> codeFor(id, name, reason)).get(5, TimeUnit.SECONDS);
        } catch (Exception e) {
            return Component.empty();
        }
        WebEditor web = JaceCore.get().webEditor();
        String text = web != null && web.running()
                ? "\n\n<gray>To appeal, go to <white><u>" + Site.shortUrl() + PATH + "</u></white> and type this code:</gray>\n<yellow><b>" + code
                : "\n\n<gray>" + plugin.getConfig().getString("appeals.no-website-text", "To appeal, ask a staff member and give them this code.")
                + "</gray>\n<yellow><b>" + code;
        return Msg.MM.deserialize(text);
    }

    private static boolean looksBanned(Component message) {
        return PlainTextComponentSerializer.plainText().serialize(message).toLowerCase(Locale.ROOT).contains("banned");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPreLogin(AsyncPlayerPreLoginEvent e) {
        if (e.getLoginResult() == AsyncPlayerPreLoginEvent.Result.ALLOWED) return;
        if (e.getLoginResult() != AsyncPlayerPreLoginEvent.Result.KICK_BANNED && !looksBanned(e.kickMessage())) return;
        e.kickMessage(e.kickMessage().append(appealLines(e.getUniqueId(), e.getName(), PlainTextComponentSerializer.plainText().serialize(e.kickMessage()))));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onValidate(PlayerConnectionValidateLoginEvent e) {
        if (e.isAllowed() || e.getKickMessage() == null || !looksBanned(e.getKickMessage())) return;
        if (!(e.getConnection() instanceof PlayerLoginConnection c)) return;
        PlayerProfile profile = c.getAuthenticatedProfile();
        if (profile == null) profile = c.getUnsafeProfile();
        if (profile == null || profile.getId() == null) return;
        Component lines = appealLines(profile.getId(), profile.getName(), PlainTextComponentSerializer.plainText().serialize(e.getKickMessage()));
        e.kickMessage(e.getKickMessage().append(lines));
    }

    // ---- the website page -----------------------------------------------------------------------

    void startWebsite() {
        WebEditor web = JaceCore.get().webEditor();
        if (web == null) return;
        web.route(PATH, this::handle);
        routed = true;
    }

    void stopWebsite() {
        WebEditor web = JaceCore.get().webEditor();
        if (web != null && routed) web.unroute(PATH);
    }

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            ex.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().add("Cache-Control", "no-store");
            ex.getResponseHeaders().add("Content-Security-Policy", "default-src 'none'; style-src 'unsafe-inline'; form-action 'self'; frame-ancestors 'none'");
            String method = ex.getRequestMethod();
            if (method.equals("GET") || method.equals("HEAD")) {
                page(ex, 200, form("", ""));
                return;
            }
            if (!method.equals("POST")) {
                page(ex, 405, "<p>Not allowed.</p>");
                return;
            }
            String ip = ex.getRemoteAddress().getAddress().getHostAddress();
            synchronized (webTries) {
                List<Long> tries = webTries.computeIfAbsent(ip, k -> new ArrayList<>());
                long now = System.currentTimeMillis();
                tries.removeIf(t -> now - t > TimeUnit.MINUTES.toMillis(10));
                if (tries.size() >= 8) {
                    page(ex, 429, "<p>Too many tries. Wait a few minutes and try again.</p>");
                    return;
                }
                tries.add(now);
            }
            Map<String, String> form = new HashMap<>();
            try (InputStream in = ex.getRequestBody()) {
                byte[] body = in.readNBytes(8192);
                for (String pair : new String(body, StandardCharsets.UTF_8).split("&")) {
                    int eq = pair.indexOf('=');
                    if (eq <= 0) continue;
                    form.put(URLDecoder.decode(pair.substring(0, eq), StandardCharsets.UTF_8), URLDecoder.decode(pair.substring(eq + 1), StandardCharsets.UTF_8));
                }
            } catch (IllegalArgumentException bad) {
                page(ex, 400, form("", "That didn't send right. Try again."));
                return;
            }
            String code = form.getOrDefault("code", "").trim().toUpperCase(Locale.ROOT).replace("-", "").replace(" ", "");
            String message = form.getOrDefault("message", "").trim();
            if (message.length() > 1000) message = message.substring(0, 1000);
            if (message.length() < 5) {
                page(ex, 400, form(code, "Say why your ban should be lifted."));
                return;
            }
            String finalMessage = message;
            String result;
            try {
                result = Bukkit.getScheduler().callSyncMethod(plugin, () -> {
                    Store.BanCode c = store().codes.get(code);
                    if (c == null) return "nocode";
                    return plugin.appeals().file(null, c.id, c.name, "ban", 0, finalMessage) != null ? "ok" : "already";
                }).get(5, TimeUnit.SECONDS);
            } catch (Exception e) {
                result = "error";
            }
            switch (result) {
                case "ok" -> page(ex, 200, "<h2>Appeal sent</h2><p>Staff will read it and accept or deny it. Try joining again later to see if you're unbanned.</p>");
                case "already" -> page(ex, 200, "<h2>Already sent</h2><p>You already have an appeal waiting, or one was denied recently. Staff will look at it.</p>");
                case "nocode" -> page(ex, 400, form("", "That code isn't right. It's on the screen you see when you try to join."));
                default -> page(ex, 500, form(code, "Something went wrong. Try again in a minute."));
            }
        }
    }

    private static String form(String code, String error) {
        return "<h2>Appeal a ban</h2>"
                + (error.isEmpty() ? "" : "<p class=e>" + esc(error) + "</p>")
                + "<p>Type the code from the screen you see when you try to join, and say why your ban should be lifted.</p>"
                + "<form method=post action='" + PATH + "'><label>Code<br><input name=code maxlength=12 required value='" + esc(code) + "'></label>"
                + "<label>Why should it be lifted?<br><textarea name=message maxlength=1000 rows=6 required></textarea></label>"
                + "<button>Send appeal</button></form>";
    }

    private static void page(HttpExchange ex, int status, String body) throws IOException {
        String html = "<!doctype html><html><head><meta charset=utf-8><meta name=viewport content='width=device-width,initial-scale=1'><title>Appeal</title>"
                + "<style>body{font-family:system-ui,sans-serif;background:#14171c;color:#e8e8e8;max-width:520px;margin:40px auto;padding:0 16px}"
                + "input,textarea{width:100%;box-sizing:border-box;margin:6px 0 14px;padding:10px;border-radius:8px;border:1px solid #444;background:#1e232a;color:#fff;font:inherit}"
                + "button{padding:10px 18px;border:0;border-radius:8px;background:#3fbf6f;color:#06120a;font-weight:600;font-size:16px}.e{color:#ff8a8a}</style></head><body>"
                + body + "</body></html>";
        byte[] bytes = html.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().set("Content-Type", "text/html; charset=utf-8");
        ex.sendResponseHeaders(status, ex.getRequestMethod().equals("HEAD") ? -1 : bytes.length);
        if (!ex.getRequestMethod().equals("HEAD")) ex.getResponseBody().write(bytes);
    }

    private static String esc(String s) {
        return s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("'", "&#39;").replace("\"", "&quot;");
    }
}
