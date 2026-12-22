package com.jace.core.web;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.data.PlayerData;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsParameters;
import com.sun.net.httpserver.HttpsServer;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.Base64;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.logging.Level;
import java.time.Duration;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.Bukkit;
import org.bukkit.OfflinePlayer;
import org.bukkit.entity.Player;

/**
 * The Jace web panel: a small website built into Jace Core, like the LuckPerms web editor but for every Jace plugin.
 * Open it with a secret link from /panel, or log in with your own panel password (set on the Account tab).
 * Single tabs can have their own password too. Nothing changes until "Save" (or a button) is pressed.
 */
public final class WebEditor {
    private static final Gson GSON = new GsonBuilder().disableHtmlEscaping().create();
    private static final int MAX_BODY = 512 * 1024;
    /** Tabs that aren't plugin pages. */
    public static final String RANKS_TAB = "ranks";
    public static final String CONSOLE_TAB = "console";
    /** The lock on the whole panel (right-click "Jace Server" in the panel). */
    public static final String PANEL_LOCK = "panel";

    /** One signed-in browser. It can do what the player it belongs to could do. */
    public record Session(String who, UUID id, int weight, boolean full, boolean ranks, long expires, Set<String> unlocked) { }

    private final JaceCore plugin;
    private final Map<String, Session> sessions = new ConcurrentHashMap<>();
    /** Extra pages other plugins add (path prefix -> handler), kept across server restarts (e.g. new HTTPS certificate). */
    private final Map<String, com.sun.net.httpserver.HttpHandler> routes = new ConcurrentHashMap<>();
    /** Logins waiting for the player to press Approve in Minecraft (id -> request). */
    private final Map<String, Approval> approvals = new ConcurrentHashMap<>();
    /** Marks a /panel link that its player still has to approve in Minecraft (panel admins only). */
    private static final String VERIFY = "!verify";
    private static final long APPROVE_MILLIS = TimeUnit.MINUTES.toMillis(2);

    /** A browser asking to log in as a player who has no panel password. The player approves it in game. */
    private static final class Approval {
        final UUID id;
        final String name, ip, code;
        final long expires;
        volatile String state = "waiting";   // waiting, approved, denied
        volatile String token;
        /** For /panel links: the link's session, which starts working once approved. Null for name logins. */
        final String session;
        Approval(UUID id, String name, String ip, String code, long expires, String session) {
            this.id = id; this.name = name; this.ip = ip; this.code = code; this.expires = expires; this.session = session;
        }
    }
    private final SecureRandom random = new SecureRandom();
    private final Map<String, PanelSection> sections = new LinkedHashMap<>();
    private final PanelAuth auth;
    private final PanelAccess access;
    private final PanelConsole console;
    private HttpServer server;
    private boolean tls;
    private Acme acme;
    private volatile boolean issuing;
    private byte[] page;

    public WebEditor(JaceCore plugin) {
        this.plugin = plugin;
        this.auth = new PanelAuth(new File(plugin.getDataFolder(), "panel.yml"));
        this.access = new PanelAccess(new File(plugin.getDataFolder(), "panel-access.yml"));
        this.console = new PanelConsole(new File("logs", "latest.log"));
    }

    /** Adds a page to the web panel. Other Jace plugins call this when they start. */
    public void register(PanelSection section) {
        sections.put(section.id(), section);
        JaceCore.addPermission(Bukkit.getPluginManager(), "jacepanel.tab." + section.id());
    }

    public void unregister(String id) {
        sections.remove(id);
    }

    /** True if the player behind this session has the permission (works when they're offline too). */
    public boolean has(Session s, String perm) {
        if (s.full) return true;
        if (s.id == null) return false;
        return has(s.id, perm);
    }

    private boolean has(UUID id, String perm) {
        Player p = Bukkit.getPlayer(id);
        if (p != null && p.hasPermission(perm)) return true;
        PlayerData d = plugin.data().find(id);
        return d != null && Hooks.ranks.has(d, perm);
    }

    // ---------------------------------------------------------------- who can use the panel, and which tabs

    /** Every tab that can be given out: Ranks (and Players), each plugin page, Console. */
    private List<String> allTabs() {
        List<String> t = new ArrayList<>();
        if (ranksPage != null) t.add(RANKS_TAB);
        t.addAll(sections.keySet());
        t.add(CONSOLE_TAB);
        return t;
    }

    private String tabTitle(String id) {
        if (id.equals(RANKS_TAB)) return "Ranks and Players";
        if (id.equals(CONSOLE_TAB)) return "Console";
        PanelSection sec = sections.get(id);
        return sec == null ? id : sec.title();
    }

    private boolean owner(UUID id) {
        PlayerData d = plugin.data().find(id);
        return d != null && Hooks.ranks.full(d) || Bukkit.getOfflinePlayer(id).isOp();
    }

    /** Panel admins: jacepanel.admin, or set up by hand by the owner. */
    private boolean isAdmin(UUID id) {
        PanelAccess.Entry e = access.get(id);
        if (e != null) return e.access();
        return has(id, "jacepanel.admin");
    }

    /** Whether this player may use the panel at all. The owner can block anyone except other owners. */
    public boolean canUse(UUID id) {
        if (id == null) return false;
        if (owner(id)) return true;
        PanelAccess.Entry e = access.get(id);
        if (e != null) return e.access();
        return has(id, "jacepanel.use") || has(id, "jacepanel.admin");
    }

    /** Whether this session may open a tab: the owner's settings for them, the admin defaults, or a jacepanel.tab.<id> permission. */
    private boolean canTab(Session s, String tab) {
        if (s.full) return true;
        if (s.id == null) return false;
        PanelAccess.Entry e = access.get(s.id);
        if (e != null && !e.access()) return false;
        if (has(s.id, "jacepanel.tab." + tab)) return true;
        if (e != null && e.tabs() != null) return e.tabs().contains(tab);
        return isAdmin(s.id) && access.defaults(allTabs()).contains(tab);
    }

    private boolean canOpen(Session s, PanelSection section) {
        return canTab(s, section.id());
    }

    private boolean canConsole(Session s) {
        return canTab(s, CONSOLE_TAB);
    }

    /** False if the tab has a password this browser hasn't typed yet. */
    private boolean unlocked(Session s, String tab) {
        return !auth.tabLocked(tab) || s.unlocked.contains(tab);
    }

    private JsonArray sectionList(Session s) {
        JsonArray list = new JsonArray();
        for (PanelSection sec : sections.values()) {
            if (!canOpen(s, sec)) continue;
            JsonObject j = new JsonObject();
            j.addProperty("id", sec.id());
            j.addProperty("title", sec.title());
            list.add(j);
        }
        return list;
    }

    public boolean running() {
        return server != null;
    }

    public void start() {
        stop();
        auth.load();
        access.load();
        if (!plugin.getConfig().getBoolean("web-editor.enabled", true)) return;
        int port = plugin.getConfig().getInt("web-editor.port", 0);
        if (port <= 0) {
            plugin.getLogger().info("Web panel is off: set web-editor.port in config.yml to a free port.");
            return;
        }
        try (InputStream in = plugin.getResource("rank-editor.html")) {
            page = in.readAllBytes();
        } catch (IOException | NullPointerException e) {
            plugin.getLogger().warning("Web panel page is missing from the jar.");
            return;
        }
        openServer(port);
    }

    /** Opens the port: HTTPS when there's a certificate (see {@link #checkHttps}), plain HTTP otherwise. */
    private void openServer(int port) {
        tls = false;
        javax.net.ssl.SSLContext ssl = null;
        if (httpsOn()) {
            try {
                ssl = acme().sslContext(httpsDomain());
            } catch (Exception e) {
                plugin.getLogger().warning("Couldn't load the HTTPS certificate: " + e.getMessage());
            }
        }
        try {
            if (ssl != null) {
                HttpsServer hs = HttpsServer.create(new InetSocketAddress(port), 16);
                hs.setHttpsConfigurator(new HttpsConfigurator(ssl) {
                    @Override
                    public void configure(HttpsParameters params) {
                        params.setSSLParameters(getSSLContext().getDefaultSSLParameters());
                    }
                });
                server = hs;
                tls = true;
            } else {
                server = HttpServer.create(new InetSocketAddress(port), 16);
            }
            server.setExecutor(Executors.newFixedThreadPool(6, r -> {
                Thread t = new Thread(r, "JaceCore-WebPanel");
                t.setDaemon(true);
                return t;
            }));
            server.createContext("/", this::handle);
            server.createContext("/pack/", com.jace.core.Pack::serve);
            for (var en : routes.entrySet()) server.createContext(en.getKey(), en.getValue());
            server.start();
            plugin.getLogger().info("Web panel is running on port " + port + (tls ? " with HTTPS (" + httpsDomain() + ")." : " (plain HTTP)."));
        } catch (IOException e) {
            server = null;
            plugin.getLogger().warning("Web panel couldn't use port " + port + ": " + e.getMessage());
        }
    }

    public void stop() {
        if (server != null) {
            server.stop(0);
            server = null;
        }
        sessions.clear();
        approvals.clear();
    }

    private String newToken() {
        byte[] bytes = new byte[24];
        random.nextBytes(bytes);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    /** Makes a new secret link for this player (or the console). Returns null if the panel is off. */
    public String newLink(String who, UUID id, int weight, boolean full, boolean ranks) {
        if (server == null) return null;
        sessions.values().removeIf(s -> s.expires < System.currentTimeMillis());
        String token = newToken();
        Set<String> unlocked = ConcurrentHashMap.newKeySet();
        // Panel admins (and owners) also approve the link in game, so a leaked link alone isn't enough.
        // Console links too: they log in with full access, so someone at the console or an owner in game approves them.
        if (id == null || has(id, "jacepanel.admin")) unlocked.add(VERIFY);
        sessions.put(token, new Session(who, id, weight, full, full || ranks, System.currentTimeMillis() + TimeUnit.MINUTES.toMillis(linkMinutes()),
                unlocked));
        return address() + "/code?" + token;
    }

    /**
     * Adds a page of another plugin under a path prefix (e.g. "/realm-import/"). The handler runs off the main
     * thread and does its own checks (there's no panel login on it).
     */
    public void route(String prefix, com.sun.net.httpserver.HttpHandler handler) {
        routes.put(prefix, handler);
        if (server != null) {
            try { server.removeContext(prefix); } catch (IllegalArgumentException ignore) { }
            server.createContext(prefix, handler);
        }
    }

    private volatile com.sun.net.httpserver.HttpHandler home;

    /** The page at "/" (the public website); the panel itself is at /panel and /code. */
    public void home(com.sun.net.httpserver.HttpHandler handler) { this.home = handler; }

    public void unroute(String prefix) {
        routes.remove(prefix);
        if (server != null) try { server.removeContext(prefix); } catch (IllegalArgumentException ignore) { }
    }

    /** The panel's address, without a link secret. */
    public String address() {
        String host = plugin.getConfig().getString("web-editor.address", "mcplay.jace.company");
        int port = server == null ? plugin.getConfig().getInt("web-editor.port", 0) : server.getAddress().getPort();
        if (tls) host = httpsDomain();
        return (tls ? "https://" : "http://") + host + ":" + port;
    }

    // ---------------------------------------------------------------- HTTPS (Let's Encrypt through Vercel DNS)

    private Acme acme() {
        if (acme == null) acme = new Acme(new java.io.File(plugin.getDataFolder(), "https"));
        return acme;
    }

    private boolean httpsOn() {
        return plugin.getConfig().getBoolean("web-editor.https.enabled", false);
    }

    private String httpsDomain() {
        return plugin.getConfig().getString("web-editor.https.domain", plugin.getConfig().getString("web-editor.address", "mcplay.jace.company")).trim();
    }

    public boolean https() {
        return tls;
    }

    /** One line about HTTPS, for /panel https and the logs. */
    public String httpsStatus() {
        if (!httpsOn()) return "HTTPS is off (web-editor.https.enabled in JaceCore's config.yml).";
        long days = acme().daysLeft(httpsDomain());
        String cert = days == Long.MIN_VALUE ? "no certificate yet" : days < 0 ? "the certificate ran out" : "certificate good for " + days + " more days";
        return (tls ? "HTTPS is on" : "HTTPS is waiting") + " for " + httpsDomain() + ": " + cert + (issuing ? " (getting a new one right now)" : "") + ".";
    }

    /**
     * Gets or renews the certificate when needed (less than 30 days left). Call it off the main thread.
     * When there's a new certificate, only the web server restarts: nobody gets logged out.
     */
    public void checkHttps(boolean force) {
        if (!httpsOn() || issuing) return;
        String domain = httpsDomain();
        long days = acme().daysLeft(domain);
        if (!force && days >= 30) {
            if (!tls && server != null) restartOnMain();   // certificate is there but we're still on HTTP
            return;
        }
        java.util.logging.Logger log = plugin.getLogger();
        if (!plugin.getConfig().getBoolean("web-editor.https.agree-to-letsencrypt-terms", false)) {
            log.warning("HTTPS: set web-editor.https.agree-to-letsencrypt-terms to true once you've read https://letsencrypt.org/repository/ "
                    + "(the panel stays on plain HTTP until then).");
            return;
        }
        String token;
        try {
            token = java.nio.file.Files.readString(acme().tokenFile().toPath()).trim();
        } catch (IOException e) {
            token = "";
        }
        if (token.isEmpty()) {
            acme().tokenFile().getParentFile().mkdirs();
            log.warning("HTTPS: put a Vercel access token in plugins/JaceCore/https/vercel-token.txt (the panel stays on plain HTTP until then).");
            return;
        }
        issuing = true;
        try {
            boolean staging = plugin.getConfig().getBoolean("web-editor.https.staging", false);
            log.info("HTTPS: getting a " + (staging ? "TEST (staging) " : "") + "certificate for " + domain + " from Let's Encrypt. This takes a minute or two...");
            acme().issue(staging ? Acme.STAGING : Acme.PRODUCTION, domain,
                    plugin.getConfig().getString("web-editor.https.vercel-domain", "jace.company").trim(), token,
                    plugin.getConfig().getString("web-editor.https.vercel-team-id", ""), m -> log.info("HTTPS: " + m));
            log.info("HTTPS: got the certificate. " + httpsStatus());
            restartOnMain();
        } catch (Exception e) {
            String msg = String.valueOf(e.getMessage());
            if (msg.contains(token)) msg = msg.replace(token, "<token>");
            log.warning("HTTPS: couldn't get a certificate: " + msg);
        } finally {
            issuing = false;
        }
    }

    private void restartOnMain() {
        org.bukkit.Bukkit.getScheduler().runTask(plugin, () -> {
            if (server == null) return;
            int port = server.getAddress().getPort();
            server.stop(0);
            server = null;
            openServer(port);
        });
    }

    public long linkMinutes() {
        return Math.max(1, plugin.getConfig().getLong("web-editor.link-minutes", 30));
    }

    // ---------------------------------------------------------------- HTTP

    private void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            String method = ex.getRequestMethod();
            ex.getResponseHeaders().add("X-Content-Type-Options", "nosniff");
            ex.getResponseHeaders().add("Referrer-Policy", "no-referrer");
            ex.getResponseHeaders().add("Cache-Control", "no-store");
            if (home != null && (method.equals("GET") || method.equals("HEAD")) && (path.equals("/") || path.equals("/status.json") || path.startsWith("/site"))) {
                home.handle(ex);   // the public website
                return;
            }
            if (method.equals("GET") && (path.equals("/panel") || path.equals("/code") || (home == null && (path.equals("/") || path.equals("/index.html"))))) {
                ex.getResponseHeaders().add("Content-Security-Policy",
                        "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'");
                send(ex, 200, "text/html; charset=utf-8", page);
                return;
            }
            if (!path.startsWith("/api/")) {
                send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8));
                return;
            }
            if (method.equals("POST")) {
                String ct = ex.getRequestHeaders().getFirst("Content-Type");
                if (ct == null || !ct.startsWith("application/json")) { json(ex, 415, error("Send JSON.")); return; }
            }
            if (path.equals("/api/bye")) {
                // The page was closed or refreshed: end that login so it can't be used again.
                if (!method.equals("POST")) { json(ex, 405, error("Use POST.")); return; }
                JsonObject body = body(ex);
                if (body == null) return;
                String token = str(body, "token");
                Session gone = token.isEmpty() ? null : sessions.remove(token);
                if (gone != null) approvals.values().removeIf(a -> token.equals(a.session));
                json(ex, 200, ok());
                return;
            }
            if (path.equals("/api/login/status")) {
                if (!method.equals("POST")) { json(ex, 405, error("Use POST.")); return; }
                JsonObject body = body(ex);
                if (body == null) return;
                json(ex, 200, approvalStatus(str(body, "request")));
                return;
            }
            if (path.equals("/api/login")) {
                if (!method.equals("POST")) { json(ex, 405, error("Use POST.")); return; }
                JsonObject body = body(ex);
                if (body == null) return;
                json(ex, 200, login(ex, body));
                return;
            }
            Session session = session(ex);
            if (session == null) {
                json(ex, 401, error("Please log in again (your link or login ran out)."));
                return;
            }
            JsonObject body = null;
            if (method.equals("POST")) {
                body = body(ex);
                if (body == null) return;
            } else if (!method.equals("GET")) {
                json(ex, 405, error("Use GET or POST."));
                return;
            }
            JsonObject result = route(ex, session, path, method, body);
            json(ex, result.has("error") ? 400 : 200, result);
        } catch (Exception e) {
            plugin.getLogger().log(Level.WARNING, "Web panel error", e);
            try {
                json(ex, 500, error("Something went wrong on the server."));
            } catch (Exception ignore) { }
        }
    }

    private JsonObject route(HttpExchange ex, Session s, String path, String method, JsonObject body) throws Exception {
        boolean post = method.equals("POST");
        if (!s.full && s.id != null && !path.equals("/api/logout") && !canUse(s.id)) {
            sessions.values().remove(s);
            return error("You can't use the panel any more. Ask the owner.");
        }
        // A /panel link that its player hasn't approved in Minecraft yet.
        if (s.unlocked.contains(VERIFY) && !path.equals("/api/logout")) {
            if (path.equals("/api/verify") && post) return onMain(() -> verifyLink(ex, s));
            if (!path.equals("/api/data")) return error("Approve this link in Minecraft first.");
            JsonObject o = new JsonObject();
            o.addProperty("server", "Jace Server");
            o.addProperty("editor", s.who);
            o.addProperty("verify", true);
            return o;
        }
        // While the whole panel is locked, this browser can only unlock it, log out, or see that it's locked.
        if (!unlocked(s, PANEL_LOCK) && !path.equals("/api/unlock") && !path.equals("/api/logout")) {
            if (!path.equals("/api/data")) return error("The panel is locked. Type its password first.");
            JsonObject o = new JsonObject();
            o.addProperty("server", "Jace Server");
            o.addProperty("editor", s.who);
            o.addProperty("panelLocked", true);
            return o;
        }
        switch (path) {
            case "/api/data":
                return onMain(() -> data(s));
            case "/api/save":
                if (!post) return error("Use POST.");
                if (!canTab(s, RANKS_TAB)) return error("You don't have permission to change ranks.");
                if (!unlocked(s, RANKS_TAB)) return error("That tab is locked. Type its password first.");
                return onMain(() -> save(s, body));
            case "/api/logout":
                sessions.values().remove(s);
                return ok();
            case "/api/password":
                if (!post) return error("Use POST.");
                return setOwnPassword(s, body);
            case "/api/unlock":
                if (!post) return error("Use POST.");
                return unlock(ex, s, body);
            case "/api/relock":
                if (!post) return error("Use POST.");
                s.unlocked.remove(str(body, "tab"));
                return ok();
            case "/api/admins":
                if (!s.full) return error("Only the owner can change who uses the panel.");
                if (post) return onMain(() -> setAdmins(s, body));
                return onMain(this::admins);
            case "/api/locks":
                if (!s.full) return error("Only the owner can lock tabs.");
                if (post) return onMain(() -> setLock(s, body));
                return onMain(() -> locks(s));
            case "/api/console":
                if (!canConsole(s)) return error("You don't have permission for the console.");
                if (!unlocked(s, CONSOLE_TAB)) return error("That tab is locked. Type its password first.");
                if (post) return onMain(() -> runCommand(s, body));
                long from;
                try {
                    String q = ex.getRequestURI().getQuery();
                    from = q != null && q.startsWith("from=") ? Long.parseLong(q.substring(5)) : -1;
                } catch (NumberFormatException e) {
                    from = -1;
                }
                return console.read(from);
            default:
                break;
        }
        if (!path.startsWith("/api/section/")) return error("Not found.");
        String rest = path.substring("/api/section/".length());
        boolean action = rest.endsWith("/action");
        String id = action ? rest.substring(0, rest.length() - "/action".length()) : rest;
        PanelSection sec = sections.get(id);
        if (sec == null) return error("That page isn't installed.");
        return onMain(() -> {
            if (!canOpen(s, sec)) return error("You don't have permission for this page.");
            if (!unlocked(s, sec.id())) return error("That tab is locked. Type its password first.");
            if (!post) return sec.describe();
            if (action) {
                String name = str(body, "action");
                String arg = str(body, "arg");
                plugin.getLogger().info(s.who + " pressed \"" + name + "\" on " + sec.title() + " in the web panel.");
                JsonObject r = sec.action(s, name, arg.length() > 500 ? arg.substring(0, 500) : arg);
                if (r == null) r = ok();
                if (!r.has("error")) r.add("form", sec.describe());
                return r;
            }
            String problem = sec.save(body);
            if (problem != null) return error(problem);
            plugin.getLogger().info(s.who + " saved " + sec.title() + " from the web panel.");
            JsonObject r = ok();
            r.add("form", sec.describe());
            return r;
        });
    }

    private JsonObject body(HttpExchange ex) throws IOException {
        try (InputStream in = ex.getRequestBody()) {
            byte[] raw = in.readNBytes(MAX_BODY + 1);
            if (raw.length > MAX_BODY) {
                json(ex, 413, error("That's too much data."));
                return null;
            }
            return JsonParser.parseString(new String(raw, StandardCharsets.UTF_8)).getAsJsonObject();
        } catch (RuntimeException e) {
            json(ex, 400, error("Couldn't read that."));
            return null;
        }
    }

    private Session session(HttpExchange ex) {
        String token = ex.getRequestHeaders().getFirst("X-Editor-Token");
        if (token == null) return null;
        Session s = sessions.get(token);
        if (s == null) return null;
        if (s.expires < System.currentTimeMillis()) {
            sessions.remove(token);
            return null;
        }
        return s;
    }

    private JsonObject onMain(java.util.concurrent.Callable<JsonObject> task) throws Exception {
        return Bukkit.getScheduler().callSyncMethod(plugin, task).get(10, TimeUnit.SECONDS);
    }

    public static JsonObject error(String message) {
        JsonObject o = new JsonObject();
        o.addProperty("error", message);
        return o;
    }

    public static JsonObject ok() {
        JsonObject o = new JsonObject();
        o.addProperty("ok", true);
        return o;
    }

    static String str(JsonObject j, String key) {
        JsonElement e = j == null ? null : j.get(key);
        return e != null && e.isJsonPrimitive() ? e.getAsString() : "";
    }

    private static void json(HttpExchange ex, int code, JsonObject body) throws IOException {
        send(ex, code, "application/json; charset=utf-8", GSON.toJson(body).getBytes(StandardCharsets.UTF_8));
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.sendResponseHeaders(code, body.length);
        try (OutputStream out = ex.getResponseBody()) {
            out.write(body);
        }
    }

    private static String ip(HttpExchange ex) {
        InetSocketAddress a = ex.getRemoteAddress();
        return a == null || a.getAddress() == null ? "?" : a.getAddress().getHostAddress();
    }

    // ---------------------------------------------------------------- logging in with a password

    private JsonObject login(HttpExchange ex, JsonObject body) throws Exception {
        String ip = ip(ex);
        String name = str(body, "name").trim();
        String password = str(body, "password");
        if (auth.blocked("ip:" + ip) || auth.blocked("name:" + name)) {
            return error("Too many wrong passwords. Wait 10 minutes and try again.");
        }
        PlayerData d = name.isEmpty() ? null : plugin.data().findByName(name);
        if (password.isEmpty()) return askApproval(ip, name, d);
        // The hash check runs even for unknown names, so wrong names and wrong passwords take the same time.
        boolean good = d != null && auth.hasPassword(d.id) ? auth.checkPlayer(d.id, password)
                : PanelAuth.matches(password, "pbkdf2$120000$AAAAAAAAAAAAAAAAAAAAAA==$AAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAAA=") && false;
        if (!good) {
            auth.failed("ip:" + ip);
            auth.failed("name:" + name);
            plugin.getLogger().info("Wrong web panel password for \"" + name + "\" from " + ip + ".");
            return error("Wrong name or password. No panel password yet? Leave the password empty and approve the login in Minecraft.");
        }
        auth.succeeded("ip:" + ip);
        auth.succeeded("name:" + name);
        return onMain(() -> startLogin(d, ip));
    }

    /** Makes a login session for a player (main thread). Returns {token} or {error}. */
    private JsonObject startLogin(PlayerData d, String ip) {
        OfflinePlayer off = Bukkit.getOfflinePlayer(d.id);
        Player online = off.getPlayer();
        boolean full = Hooks.ranks.full(d) || off.isOp();
        if (!full && !canUse(d.id)) return error("You don't have permission to use the panel.");
        boolean ranks = full;
        long hours = Math.max(1, plugin.getConfig().getLong("web-editor.login-hours", 12));
        String token = newToken();
        sessions.put(token, new Session(d.name, d.id, Hooks.ranks.weight(d), full, ranks,
                System.currentTimeMillis() + TimeUnit.HOURS.toMillis(hours), ConcurrentHashMap.newKeySet()));
        plugin.getLogger().info(d.name + " logged into the web panel from " + ip + ".");
        if (online != null) Msg.send(online, "<gray>You logged into the web panel from <white><ip></white>.", Msg.p("ip", ip));
        JsonObject r = ok();
        r.addProperty("token", token);
        return r;
    }

    // ---------------------------------------------------------------- logging in by approving it in Minecraft

    /** No password typed: players without a panel password approve the login in game instead. */
    private JsonObject askApproval(String ip, String name, PlayerData d) throws Exception {
        if (auth.blocked("ask:" + ip) || auth.blocked("askname:" + name)) {
            return error("Too many login requests. Wait 10 minutes and try again.");
        }
        auth.failed("ask:" + ip);           // counts requests: 5 per 10 minutes
        auth.failed("askname:" + name);
        if (name.isEmpty()) return error("Type your Minecraft name.");
        if (d != null && auth.hasPassword(d.id)) return error("This account has a panel password. Type it to log in.");
        approvals.values().removeIf(a -> a.expires < System.currentTimeMillis());
        return onMain(() -> {
            Player p = d == null ? null : Bukkit.getPlayer(d.id);
            if (p == null) return error("Join the server first, then press Log in again. You'll get a message in game to approve it."
                    + " (Or set a panel password so you don't need to be online.)");
            if (!canUse(d.id)) return error("You don't have permission to use the panel.");
            if (approvals.values().stream().filter(a -> a.id.equals(d.id) && a.state.equals("waiting")).count() >= 2) {
                return error("There's already a login waiting for you in game. Answer that one first.");
            }
            plugin.getLogger().info("Web panel login for " + d.name + " from " + ip + " is waiting for approval in game.");
            return askInGame(p, ip, null, "<yellow>Someone at <white><ip></white> wants to log into the web panel as you.");
        });
    }

    /** Sends the [Approve] [Deny] message to the player and returns what the browser shows (main thread). */
    private JsonObject askInGame(Player p, String ip, String session, String text) {
            String code = String.format("%04d", random.nextInt(10000));
            String request = newToken();
            Approval a = new Approval(p.getUniqueId(), p.getName(), ip, code, System.currentTimeMillis() + APPROVE_MILLIS, session);
            approvals.put(request, a);
            ClickCallback.Options once = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMillis(APPROVE_MILLIS)).build();
            Component approve = Msg.parse("<green><bold>[Approve]</bold></green>")
                    .hoverEvent(HoverEvent.showText(Msg.parse("<gray>Log this browser into the panel as you")))
                    .clickEvent(ClickEvent.callback(who -> answer(request, who, true), once));
            Component deny = Msg.parse("<red><bold>[Deny]</bold></red>")
                    .hoverEvent(HoverEvent.showText(Msg.parse("<gray>Not you? Deny it")))
                    .clickEvent(ClickEvent.callback(who -> answer(request, who, false), once));
            Msg.send(p, text, Msg.p("ip", ip));
            Msg.raw(p, "<gray>Only approve if the code on the page is <white><bold><code></bold></white>:", Msg.p("code", code));
            p.sendMessage(Component.text("  ").append(approve).append(Component.text("   ")).append(deny));
            JsonObject r = ok();
            r.addProperty("request", request);
            r.addProperty("code", code);
            r.addProperty("seconds", APPROVE_MILLIS / 1000);
            return r;
    }

    /** The browser opened a /panel link that needs approving: ask its player in game (main thread). */
    private JsonObject verifyLink(HttpExchange ex, Session s) {
        String ip = ip(ex);
        String token = ex.getRequestHeaders().getFirst("X-Editor-Token");
        approvals.values().removeIf(a -> a.expires < System.currentTimeMillis());
        // Reloading the page reuses the request that's already waiting.
        for (Map.Entry<String, Approval> e : approvals.entrySet()) {
            Approval a = e.getValue();
            if (token.equals(a.session) && a.state.equals("waiting")) {
                JsonObject r = ok();
                r.addProperty("request", e.getKey());
                r.addProperty("code", a.code);
                r.addProperty("seconds", Math.max(1, (a.expires - System.currentTimeMillis()) / 1000));
                if (a.id == null) r.addProperty("console", true);
                return r;
            }
        }
        if (auth.blocked("ask:" + ip)) return error("Too many login requests. Wait 10 minutes and try again.");
        auth.failed("ask:" + ip);
        if (s.id == null) return askConsole(ip, token);
        Player p = Bukkit.getPlayer(s.id);
        if (p == null) return error("Join the server as " + s.who + " to approve this link, then reload this page.");
        plugin.getLogger().info("Web panel link for " + s.who + " opened from " + ip + ", waiting for approval in game.");
        return askInGame(p, ip, token, "<yellow>Your web panel link was opened from <white><ip></white>.");
    }

    /**
     * A link made from the console was opened: it is approved by typing "panel approve <code>" in the console,
     * or by an owner who is online pressing [Approve] in game (main thread).
     */
    private JsonObject askConsole(String ip, String session) {
        String code = String.format("%04d", random.nextInt(10000));
        String request = newToken();
        Approval a = new Approval(null, "console", ip, code, System.currentTimeMillis() + APPROVE_MILLIS, session);
        approvals.put(request, a);
        plugin.getLogger().warning("A console web panel link was opened from " + ip + ". If that was you and the page shows code "
                + code + ", type: panel approve " + code + "   (or: panel deny " + code + ")");
        ClickCallback.Options once = ClickCallback.Options.builder().uses(1).lifetime(Duration.ofMillis(APPROVE_MILLIS)).build();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (!owner(p.getUniqueId())) continue;
            Component approve = Msg.parse("<green><bold>[Approve]</bold></green>")
                    .hoverEvent(HoverEvent.showText(Msg.parse("<gray>Let this browser into the panel with console access")))
                    .clickEvent(ClickEvent.callback(who -> answer(request, who, true), once));
            Component deny = Msg.parse("<red><bold>[Deny]</bold></red>")
                    .hoverEvent(HoverEvent.showText(Msg.parse("<gray>Not you? Deny it")))
                    .clickEvent(ClickEvent.callback(who -> answer(request, who, false), once));
            Msg.send(p, "<yellow>A web panel link made from the <white>console</white> was opened from <white><ip></white>.", Msg.p("ip", ip));
            Msg.raw(p, "<gray>Only approve if the code on the page is <white><bold><code></bold></white>:", Msg.p("code", code));
            p.sendMessage(Component.text("  ").append(approve).append(Component.text("   ")).append(deny));
        }
        JsonObject r = ok();
        r.addProperty("request", request);
        r.addProperty("code", code);
        r.addProperty("seconds", APPROVE_MILLIS / 1000);
        r.addProperty("console", true);
        return r;
    }

    /** "panel approve|deny <code>" typed in the console, for a console link. Returns what to tell the console. */
    public String answerFromConsole(String code, boolean yes) {
        approvals.values().removeIf(a -> a.expires < System.currentTimeMillis());
        for (Approval a : approvals.values()) {
            if (a.id != null || !a.code.equals(code) || !a.state.equals("waiting")) continue;
            return finishConsole(a, yes, "the console");
        }
        return "No console panel link is waiting with code " + code + ". Open the link first, then use the code it shows.";
    }

    private String finishConsole(Approval a, boolean yes, String by) {
        Session linked = a.session == null ? null : sessions.get(a.session);
        if (!yes || linked == null) {
            a.state = "denied";
            if (a.session != null) sessions.remove(a.session);
            plugin.getLogger().info(by + " denied the console web panel login from " + a.ip + ".");
            return yes ? "That link ran out. Run panel again." : "Denied the web panel login from " + a.ip + ".";
        }
        linked.unlocked().remove(VERIFY);
        a.token = a.session;
        a.state = "approved";
        plugin.getLogger().info(by + " approved the console web panel link from " + a.ip + ".");
        return "Approved. The panel is opening in the browser.";
    }

    /** The player pressed Approve or Deny (main thread). */
    private void answer(String request, net.kyori.adventure.audience.Audience who, boolean yes) {
        Approval a = approvals.get(request);
        if (!(who instanceof Player p) || a == null) return;
        if (a.id == null) {   // a console link: any owner who is online may answer
            if (!owner(p.getUniqueId())) return;
            if (!a.state.equals("waiting") || a.expires < System.currentTimeMillis()) { Msg.error(p, "That login request ran out (or was already answered)."); return; }
            String result = finishConsole(a, yes, p.getName());
            if (yes && a.state.equals("approved")) Msg.ok(p, result); else Msg.send(p, "<gray>" + result);
            return;
        }
        if (!p.getUniqueId().equals(a.id)) return;
        if (!a.state.equals("waiting") || a.expires < System.currentTimeMillis()) {
            Msg.error(p, "That login request ran out.");
            return;
        }
        if (!yes) {
            a.state = "denied";
            if (a.session != null) sessions.remove(a.session);   // a denied link stops working
            Msg.send(p, "<gray>Denied the web panel login from <white><ip></white>.", Msg.p("ip", a.ip));
            plugin.getLogger().info(p.getName() + " denied a web panel login from " + a.ip + ".");
            return;
        }
        if (a.session != null) {
            Session linked = sessions.get(a.session);
            if (linked == null) {
                a.state = "denied";
                Msg.error(p, "That link ran out. Run /panel again.");
                return;
            }
            linked.unlocked().remove(VERIFY);
            a.token = a.session;
            a.state = "approved";
            plugin.getLogger().info(p.getName() + " approved their web panel link from " + a.ip + ".");
            Msg.ok(p, "Approved. The panel is opening in your browser.");
            return;
        }
        PlayerData d = plugin.data().get(p);
        JsonObject r = startLogin(d, a.ip);
        if (r.has("error")) {
            a.state = "denied";
            Msg.error(p, str(r, "error"));
            return;
        }
        a.token = str(r, "token");
        a.state = "approved";
        Msg.ok(p, "Approved. The browser is logging in now.");
    }

    /** The browser asks if its login was approved yet. */
    private JsonObject approvalStatus(String request) {
        Approval a = request.isEmpty() ? null : approvals.get(request);
        JsonObject r = ok();
        if (a == null || (a.state.equals("waiting") && a.expires < System.currentTimeMillis())) {
            if (a != null) approvals.remove(request);
            r.addProperty("state", "expired");
            return r;
        }
        r.addProperty("state", a.state);
        if (!a.state.equals("waiting")) approvals.remove(request);   // the answer is only given once
        if (a.state.equals("approved")) r.addProperty("token", a.token);
        return r;
    }

    private JsonObject setOwnPassword(Session s, JsonObject body) {
        if (s.id == null) return error("The console doesn't have an account. Open the panel from in game to set a password.");
        boolean remove = body.has("remove") && body.get("remove").getAsBoolean();
        String password = str(body, "password");
        if (!remove) {
            String problem = PanelAuth.problem(password);
            if (problem != null) return error(problem);
        }
        auth.setPassword(s.id, remove ? null : password);
        plugin.getLogger().info(s.who + (remove ? " removed" : " set") + " their web panel password.");
        JsonObject r = ok();
        r.addProperty("hasPassword", !remove);
        return r;
    }

    private JsonObject unlock(HttpExchange ex, Session s, JsonObject body) {
        String ip = ip(ex);
        String tab = str(body, "tab");
        if (!auth.tabLocked(tab)) {
            s.unlocked.add(tab);
            return ok();
        }
        if (auth.blocked("ip:" + ip) || auth.blocked("tab:" + s.who + ":" + tab)) {
            return error("Too many wrong passwords. Wait 10 minutes and try again.");
        }
        if (!auth.checkTab(tab, str(body, "password"))) {
            auth.failed("ip:" + ip);
            auth.failed("tab:" + s.who + ":" + tab);
            plugin.getLogger().info("Wrong password for the " + tab + " tab from " + s.who + " (" + ip + ").");
            return error(tab.equals(PANEL_LOCK) ? "Wrong panel password." : "Wrong password for this tab.");
        }
        s.unlocked.add(tab);
        return ok();
    }

    /** Every tab the owner can lock, and which ones have a password. */
    private JsonObject locks(Session s) {
        JsonArray tabs = new JsonArray();
        java.util.function.BiConsumer<String, String> add = (id, title) -> {
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("title", title);
            j.addProperty("locked", auth.tabLocked(id));
            tabs.add(j);
        };
        add.accept(PANEL_LOCK, "Whole panel");
        if (ranksPage != null) add.accept(RANKS_TAB, "Ranks and Players");
        add.accept(CONSOLE_TAB, "Console");
        for (PanelSection sec : sections.values()) add.accept(sec.id(), sec.title());
        JsonObject r = new JsonObject();
        r.add("tabs", tabs);
        return r;
    }

    private JsonObject setLock(Session s, JsonObject body) {
        String tab = str(body, "tab");
        boolean known = tab.equals(PANEL_LOCK) || tab.equals(RANKS_TAB) || tab.equals(CONSOLE_TAB) || sections.containsKey(tab);
        if (!known) return error("There's no tab called " + tab + ".");
        boolean remove = body.has("remove") && body.get("remove").getAsBoolean();
        if (!remove) {
            String problem = PanelAuth.problem(str(body, "password"));
            if (problem != null) return error(problem);
        }
        auth.setTabPassword(tab, remove ? null : str(body, "password"));
        // Everyone (including whoever just set it) types the new password next time.
        for (Session other : sessions.values()) other.unlocked.remove(tab);
        if (!remove) s.unlocked.add(tab);
        plugin.getLogger().info(s.who + (remove ? " removed the password from" : " set a password on") + " the " + tab + " tab of the web panel.");
        return locks(s);
    }

    // ---------------------------------------------------------------- Admins tab (owner only)

    private JsonObject admins() {
        JsonObject r = new JsonObject();
        JsonArray tabs = new JsonArray();
        for (String id : allTabs()) {
            JsonObject j = new JsonObject();
            j.addProperty("id", id);
            j.addProperty("title", tabTitle(id));
            tabs.add(j);
        }
        r.add("tabs", tabs);
        r.add("defaults", GSON.toJsonTree(access.defaults(allTabs())));
        JsonArray list = new JsonArray();
        Map<UUID, PanelAccess.Entry> manual = access.all();
        Set<UUID> shown = new LinkedHashSet<>();
        List<PlayerData> people = new ArrayList<>();
        for (UUID id : manual.keySet()) { PlayerData d = plugin.data().find(id); if (d != null) people.add(d); }
        for (PlayerData d : plugin.data().all()) {
            if (!manual.containsKey(d.id) && d.name != null && !owner(d.id) && has(d.id, "jacepanel.admin")) people.add(d);
        }
        for (PlayerData d : people) {
            if (!shown.add(d.id)) continue;
            PanelAccess.Entry e = manual.get(d.id);
            JsonObject j = new JsonObject();
            j.addProperty("uuid", d.id.toString());
            j.addProperty("name", d.name != null ? d.name : e != null ? e.name() : "?");
            j.addProperty("fromRank", has(d.id, "jacepanel.admin"));
            j.addProperty("manual", e != null);
            j.addProperty("access", e == null || e.access());
            j.addProperty("custom", e != null && e.tabs() != null);
            j.addProperty("online", Bukkit.getPlayer(d.id) != null);
            j.addProperty("hasPassword", auth.hasPassword(d.id));
            JsonArray own = new JsonArray();
            for (String t : allTabs()) if (has(d.id, "jacepanel.tab." + t)) own.add(t);
            j.add("tabPerms", own);
            j.add("tabs", GSON.toJsonTree(e != null && e.tabs() != null ? e.tabs() : access.defaults(allTabs())));
            list.add(j);
        }
        r.add("admins", list);
        return r;
    }

    private Set<String> tabList(JsonElement el) {
        Set<String> out = new LinkedHashSet<>();
        if (el != null && el.isJsonArray()) {
            List<String> known = allTabs();
            for (JsonElement e : el.getAsJsonArray()) if (e.isJsonPrimitive() && known.contains(e.getAsString())) out.add(e.getAsString());
        }
        return out;
    }

    private JsonObject setAdmins(Session s, JsonObject body) {
        if (body.has("defaults")) {
            access.setDefaults(tabList(body.get("defaults")));
            plugin.getLogger().info(s.who + " changed which tabs panel admins can open.");
            return admins();
        }
        String who = str(body, "player").trim();
        if (who.isEmpty()) return error("Type a player name.");
        PlayerData found = null;
        try { found = plugin.data().find(UUID.fromString(who)); } catch (IllegalArgumentException ignore) { }
        if (found == null) found = plugin.data().findByName(who);
        if (found == null) return error("No player called " + who + " has joined the server.");
        PlayerData d = found;
        if (owner(d.id)) return error(d.name + " is an owner: owners can always use everything.");
        if (body.has("reset") && body.get("reset").getAsBoolean()) {
            access.set(d.id, null);
            plugin.getLogger().info(s.who + " reset " + d.name + "'s panel access to what their ranks give.");
            return admins();
        }
        boolean allowed = !body.has("access") || body.get("access").getAsBoolean();
        boolean custom = body.has("custom") && body.get("custom").getAsBoolean();
        PanelAccess.Entry old = access.get(d.id);
        Set<String> tabs = !custom ? null : body.has("tabs") ? tabList(body.get("tabs"))
                : old != null && old.tabs() != null ? old.tabs() : access.defaults(allTabs());
        access.set(d.id, new PanelAccess.Entry(d.name, allowed, tabs));
        plugin.getLogger().info(s.who + " changed " + d.name + "'s web panel access" + (allowed ? "." : " (blocked)."));
        if (!allowed) sessions.values().removeIf(x -> d.id.equals(x.id));
        return admins();
    }

    // ---------------------------------------------------------------- console

    private JsonObject runCommand(Session s, JsonObject body) {
        String cmd = str(body, "command").trim();
        if (cmd.startsWith("/")) cmd = cmd.substring(1);
        if (cmd.isEmpty()) return error("Type a command.");
        if (cmd.length() > 500) return error("That command is too long.");
        plugin.getLogger().info("[Web panel] " + s.who + " ran: " + cmd);
        boolean found = Bukkit.dispatchCommand(Bukkit.getConsoleSender(), cmd);
        if (!found) return error("Unknown command: " + cmd.split(" ")[0]);
        return ok();
    }

    // ---------------------------------------------------------------- ranks (Jace Ranks fills this in)

    /** The Ranks and Players tabs. Jace Ranks fills this in; without it those tabs are hidden. */
    public interface RanksPage {
        String defaultRank();
        /** Adds ranks, permissions and players to the page data. */
        void data(Session s, JsonObject out);
        /** Saves the Ranks and Players tabs. Returns an object with "error", or "ok". */
        JsonObject save(Session s, JsonObject body);
    }

    private volatile RanksPage ranksPage;

    public void ranksPage(RanksPage page) {
        this.ranksPage = page;
    }

    public JsonObject data(Session s) {
        JsonObject o = new JsonObject();
        o.addProperty("server", "Jace Server");
        o.addProperty("editor", s.who);
        o.addProperty("full", s.full);
        o.addProperty("weight", s.weight);
        o.addProperty("expires", s.expires);
        o.addProperty("account", s.id != null);
        o.addProperty("hasPassword", auth.hasPassword(s.id));
        o.addProperty("loginAddress", address());
        o.addProperty("canConsole", canConsole(s));
        o.add("sections", sectionList(s));
        JsonArray locked = new JsonArray();
        for (String t : auth.lockedTabs()) if (!s.unlocked.contains(t)) locked.add(t);
        o.add("locked", locked);
        JsonArray withPassword = new JsonArray();
        for (String t : auth.lockedTabs()) withPassword.add(t);
        o.add("withPassword", withPassword);
        RanksPage rp = ranksPage;
        boolean can = rp != null && canTab(s, RANKS_TAB);
        o.addProperty("canRanks", can);
        o.addProperty("defaultRank", rp == null ? "" : rp.defaultRank());
        if (!can || !unlocked(s, RANKS_TAB)) {
            o.add("ranks", new JsonArray());
            o.add("players", new JsonArray());
            o.add("permissions", new JsonArray());
            return o;
        }
        rp.data(s, o);
        return o;
    }

    private JsonObject save(Session s, JsonObject body) {
        RanksPage rp = ranksPage;
        if (rp == null) return error("Jace Ranks isn't installed.");
        JsonObject result = rp.save(s, body);
        if (!result.has("error")) result.add("data", data(s));
        return result;
    }
}
