package com.jace.core.web;

import com.google.gson.JsonArray;
import com.google.gson.JsonObject;
import com.jace.core.JaceCore;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpHandler;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Supplier;
import org.bukkit.Bukkit;

/**
 * The server's public website, on the same web server as the panel (/site): the address, how to join on Java and
 * Bedrock, the games, realms, the rules and how many are online right now. Text comes from the "site" part of
 * Jace Core's config.yml; the games come from Jace Worlds.
 */
public final class Site implements HttpHandler {
    public static final String PATH = "/site";

    /** A game on the website. */
    public record Game(String name, String category, String about, int playing) { }

    /** Set by Jace Worlds: the games in the game menu. */
    public static volatile Supplier<List<Game>> games;

    private final JaceCore plugin;
    private volatile byte[] status = "{}".getBytes(StandardCharsets.UTF_8);

    public Site(JaceCore plugin) {
        this.plugin = plugin;
        Bukkit.getScheduler().runTaskTimer(plugin, this::refresh, 40L, 100L);   // every 5 seconds, on the main thread
    }

    /** Main thread: what the page shows live (online count and games). */
    private void refresh() {
        JsonObject o = new JsonObject();
        o.addProperty("online", Bukkit.getOnlinePlayers().size());
        o.addProperty("max", Bukkit.getMaxPlayers());
        JsonArray g = new JsonArray();
        Supplier<List<Game>> s = games;
        if (s != null) {
            try {
                for (Game x : s.get()) {
                    JsonObject j = new JsonObject();
                    j.addProperty("name", x.name());
                    j.addProperty("category", x.category());
                    j.addProperty("about", x.about());
                    j.addProperty("playing", x.playing());
                    g.add(j);
                }
            } catch (Exception e) { plugin.getLogger().warning("Website games list: " + e); }
        }
        o.add("games", g);
        status = o.toString().getBytes(StandardCharsets.UTF_8);
    }

    @Override
    public void handle(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            if (!ex.getRequestMethod().equals("GET") && !ex.getRequestMethod().equals("HEAD")) { send(ex, 405, "text/plain", "Use GET".getBytes(StandardCharsets.UTF_8)); return; }
            if (!plugin.getConfig().getBoolean("site.enabled", true)) { send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8)); return; }
            if (path.equals("/status.json") || path.equals(PATH + "/status.json")) { send(ex, 200, "application/json; charset=utf-8", status); return; }
            if (path.equals(PATH) || path.equals(PATH + "/")) {   // the old address
                ex.getResponseHeaders().set("Location", "/");
                send(ex, 301, "text/plain", new byte[0]);
                return;
            }
            if (!path.equals("/")) { send(ex, 404, "text/plain", "Not found".getBytes(StandardCharsets.UTF_8)); return; }
            ex.getResponseHeaders().set("Content-Security-Policy",
                    "default-src 'self'; style-src 'self' 'unsafe-inline'; script-src 'self' 'unsafe-inline'; img-src 'self' data:; frame-ancestors 'none'");
            send(ex, 200, "text/html; charset=utf-8", page().getBytes(StandardCharsets.UTF_8));
        }
    }

    private static void send(HttpExchange ex, int code, String type, byte[] body) throws IOException {
        ex.getResponseHeaders().set("Content-Type", type);
        ex.getResponseHeaders().set("Cache-Control", "no-cache");
        ex.getResponseHeaders().set("X-Content-Type-Options", "nosniff");
        ex.getResponseHeaders().set("Referrer-Policy", "no-referrer");
        boolean head = ex.getRequestMethod().equals("HEAD");
        ex.sendResponseHeaders(code, head || body.length == 0 ? -1 : body.length);
        if (!head) try (OutputStream o = ex.getResponseBody()) { o.write(body); }
    }

    private static String esc(String s) {
        return s == null ? "" : s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;");
    }

    static final List<String> DEFAULT_RULES = List.of(
            "Be kind. No bullying, hate or harassment, in chat or in games.",
            "No cheats, hacked clients, x-ray or exploits. Report bugs to staff instead.",
            "No griefing or stealing. Only build and take where you're allowed.",
            "No spam, ads or links to other servers.",
            "Keep chat friendly for everyone. No swearing at people or sharing personal info.",
            "Listen to staff. If something seems unfair, talk to them calmly.");

    /** The server rules (site.rules in Jace Core's config), for the website, /rules and the welcome menu. */
    public static List<String> rules() {
        var c = JaceCore.get().getConfig();
        return c.isList("site.rules") && !c.getStringList("site.rules").isEmpty() ? c.getStringList("site.rules") : DEFAULT_RULES;
    }

    /** The website's address, e.g. https://mcplay.jace.company:8031 (null if the web server is off). */
    public static String url() {
        var web = JaceCore.get().webEditor();
        return web == null || !web.running() ? null : web.address();
    }

    /** The address without https://, for scoreboards and the tab list. */
    public static String shortUrl() {
        String u = url();
        return u == null ? null : u.replaceFirst("^https?://", "");
    }

    /** A clickable "Website: ..." line. */
    public static void sendLink(org.bukkit.command.CommandSender s) {
        String u = url();
        if (u == null) { com.jace.core.Msg.error(s, "The website is off right now."); return; }
        com.jace.core.Msg.raw(s, "<gray>Website: <aqua><underlined><click:open_url:'" + u + "'><hover:show_text:'Open the Jace Server website'>" + shortUrl() + "</hover></click></underlined>"
                + " <dark_gray>- games, how to join, rules");
    }

    /** Sends the rules in chat. */
    public static void sendRules(org.bukkit.command.CommandSender s) {
        com.jace.core.Msg.raw(s, "<gold><bold>Jace Server rules</bold>");
        List<String> r = rules();
        for (int i = 0; i < r.size(); i++) com.jace.core.Msg.raw(s, "<yellow>" + (i + 1) + ". <white>" + r.get(i).replace("<", "&lt;"));
        com.jace.core.Msg.raw(s, "<gray>Breaking them can get you muted, kicked or banned. Have fun!");
    }

    private String page() {
        var c = plugin.getConfig();
        String name = c.getString("site.name", "Jace Server");
        String address = c.getString("site.address", c.getString("web-editor.address", "mcplay.jace.company"));
        int bedrockPort = c.getInt("site.bedrock-port", 8110);
        String tagline = c.getString("site.tagline", "Minigames, PvP, your own realms and a map maker - free to play on Java and Bedrock.");
        String discord = c.getString("site.discord", "");
        List<String> rules = rules();
        StringBuilder rl = new StringBuilder();
        for (String r : rules) rl.append("<li>").append(esc(r)).append("</li>");
        return TEMPLATE
                .replace("{{NAME}}", esc(name))
                .replace("{{ADDRESS}}", esc(address))
                .replace("{{BEDROCK_PORT}}", String.valueOf(bedrockPort))
                .replace("{{TAGLINE}}", esc(tagline))
                .replace("{{DISCORD}}", discord.startsWith("https://") ? "<a class=btn href=\"" + esc(discord) + "\" rel=noopener>Join our Discord</a>" : "")
                .replace("{{RULES}}", rl.toString())
                .replace("{{VERSION}}", esc(Bukkit.getMinecraftVersion()));
    }

    private static final String TEMPLATE = """
            <!DOCTYPE html><html lang=en><head><meta charset=utf-8><meta name=viewport content="width=device-width,initial-scale=1">
            <title>{{NAME}} - Minecraft server</title>
            <meta name=description content="{{TAGLINE}}">
            <style>
            :root{--bg:#14161a;--card:#1d2026;--line:#2c3038;--text:#e9eaee;--soft:#a3a8b3;--green:#3fbf6f;--blue:#5b9cf0;--gold:#f0b43c}
            *{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--text);font:16px/1.55 system-ui,-apple-system,Segoe UI,Roboto,sans-serif}
            a{color:var(--blue)}.wrap{max-width:980px;margin:0 auto;padding:0 20px}
            header{padding:56px 0 36px;background:radial-gradient(ellipse at top,#1f3a2b 0%,var(--bg) 70%);border-bottom:1px solid var(--line)}
            h1{font-size:clamp(2.2rem,6vw,3.4rem);margin:0;letter-spacing:-.02em;background:linear-gradient(90deg,var(--green),var(--blue));-webkit-background-clip:text;background-clip:text;color:transparent}
            .tag{color:var(--soft);font-size:1.15rem;margin:.4em 0 1.4em;max-width:640px}
            .live{display:inline-flex;align-items:center;gap:.5em;background:var(--card);border:1px solid var(--line);border-radius:99px;padding:.35em .9em;font-size:.95rem}
            .dot{width:9px;height:9px;border-radius:50%;background:#666}.dot.on{background:var(--green);box-shadow:0 0 8px var(--green)}
            .addr{display:flex;flex-wrap:wrap;gap:12px;margin-top:22px}
            .ip{background:var(--card);border:1px solid var(--line);border-radius:10px;padding:10px 14px;display:flex;align-items:center;gap:12px}
            .ip small{display:block;color:var(--soft);font-size:.78rem;text-transform:uppercase;letter-spacing:.06em}.ip b{font-size:1.1rem;font-family:ui-monospace,Consolas,monospace}
            button,.btn{font:inherit;cursor:pointer;border:0;border-radius:8px;padding:.45em .9em;background:var(--green);color:#08140d;font-weight:600;text-decoration:none;display:inline-block}
            nav{position:sticky;top:0;background:rgba(20,22,26,.92);backdrop-filter:blur(6px);border-bottom:1px solid var(--line);z-index:2}
            nav .wrap{display:flex;gap:22px;overflow-x:auto;padding-top:12px;padding-bottom:12px}nav a{color:var(--soft);text-decoration:none;white-space:nowrap}nav a:hover{color:var(--text)}
            section{padding:44px 0;border-bottom:1px solid var(--line)}h2{font-size:1.6rem;margin:0 0 .8em}h3{margin:.2em 0 .4em}
            .grid{display:grid;grid-template-columns:repeat(auto-fill,minmax(260px,1fr));gap:14px}
            .card{background:var(--card);border:1px solid var(--line);border-radius:12px;padding:16px 18px}
            .card p{margin:.3em 0;color:var(--soft)}ol{padding-left:1.3em;margin:.3em 0}ol li{margin:.35em 0}
            code{background:#0e1013;border:1px solid var(--line);border-radius:5px;padding:.05em .4em;font-family:ui-monospace,Consolas,monospace}
            .cat{color:var(--gold);font-size:.8rem;text-transform:uppercase;letter-spacing:.08em}.playing{color:var(--green);font-size:.85rem}
            .rules li{margin:.5em 0}footer{padding:28px 0 50px;color:var(--soft);font-size:.9rem}
            .tabs{display:flex;gap:8px;margin-bottom:16px;flex-wrap:wrap}.tabs button{background:var(--card);color:var(--soft);border:1px solid var(--line)}.tabs button.on{background:var(--green);color:#08140d;border-color:var(--green)}
            </style></head><body>
            <header><div class=wrap>
              <h1>{{NAME}}</h1>
              <p class=tag>{{TAGLINE}}</p>
              <span class=live><span class=dot id=dot></span><span id=online>Checking who's online...</span></span>
              <div class=addr>
                <div class=ip><div><small>Java Edition</small><b>{{ADDRESS}}</b></div><button data-copy="{{ADDRESS}}">Copy</button></div>
                <div class=ip><div><small>Bedrock Edition</small><b>{{ADDRESS}}</b> <small>port {{BEDROCK_PORT}}</small></div><button data-copy="{{ADDRESS}}">Copy</button></div>
              </div>
              <p style="margin-top:18px">{{DISCORD}}</p>
            </div></header>
            <nav><div class=wrap><a href="#join">How to join</a><a href="#games">Games</a><a href="#realms">Realms</a><a href="#maps">Map Maker</a><a href="#rules">Rules</a></div></nav>
            <main class=wrap>
            <section id=join><h2>How to join</h2><div class=grid>
              <div class=card><h3>Java Edition <span class=cat>PC</span></h3><ol>
                <li>Open Minecraft <b>{{VERSION}}</b> and click <b>Multiplayer</b>.</li>
                <li>Click <b>Add Server</b>.</li>
                <li>Server address: <code>{{ADDRESS}}</code></li>
                <li>Click <b>Done</b>, then join!</li></ol>
                <p>Say <b>yes</b> to the server resource pack: it makes the menus look right.</p></div>
              <div class=card><h3>Bedrock Edition <span class=cat>Phone · Console · Win 10/11</span></h3><ol>
                <li>Open Minecraft and go to <b>Play → Servers</b>.</li>
                <li>Scroll down and tap <b>Add Server</b>.</li>
                <li>Server address: <code>{{ADDRESS}}</code></li>
                <li>Port: <code>{{BEDROCK_PORT}}</code></li>
                <li>Save, then join!</li></ol>
                <p>On consoles, adding servers may need an app like BedrockTogether.</p></div>
            </div></section>
            <section id=games><h2>Games</h2>
              <p style="color:var(--soft)">Pick any of these from the game menu once you're in. Most have a leaderboard and maps made by players.</p>
              <div class=tabs id=tabs></div><div class=grid id=gamelist><div class=card><p>Loading games...</p></div></div></section>
            <section id=realms><h2>Realms</h2><div class=grid>
              <div class=card><h3>Your own worlds</h3><p>Make your own Survival or Creative world and invite your friends. Up to 3 of each.</p></div>
              <div class=card><h3>Any world type</h3><p>Normal, Amplified, Large Biomes, every Superflat preset, a Single Biome world, or a Sky Island to survive on.</p></div>
              <div class=card><h3>Your rules</h3><p>Pick the game mode for everyone (Creative, Survival, Adventure or Spectator), who can visit, and add-ons like WorldEdit.</p></div>
              <div class=card><h3>Bring your world</h3><p>Upload a world from singleplayer as a .zip and keep playing it with friends.</p></div>
            </div></section>
            <section id=maps><h2>Map Maker</h2><div class=card>
              <p>Build your own maps for Parkour, Dropper, Bedwars and more, right in the game. Start from an empty sky or import a world you already have.
              Publish your map and other players can play it. The best ones become <b>Jace Verified</b>.</p></div></section>
            <section id=rules><h2>Rules</h2><div class=card><ol class=rules>{{RULES}}</ol>
              <p>Breaking the rules can get you muted, kicked or banned. Have fun!</p></div></section>
            </main>
            <footer><div class=wrap>{{NAME}} · {{ADDRESS}} · Not an official Minecraft product. Not approved by or associated with Mojang or Microsoft.</div></footer>
            <script>
            for(const b of document.querySelectorAll('[data-copy]'))b.onclick=()=>{navigator.clipboard.writeText(b.dataset.copy).then(()=>{b.textContent='Copied!';setTimeout(()=>b.textContent='Copy',1500)})};
            let games=[],tab='All';
            function esc(s){return String(s).replace(/[&<>"]/g,c=>({'&':'&amp;','<':'&lt;','>':'&gt;','"':'&quot;'}[c]))}
            function draw(){const cats=['All',...new Set(games.map(g=>g.category))];
              document.getElementById('tabs').innerHTML=cats.map(c=>'<button class="'+(c==tab?'on':'')+'" data-c="'+esc(c)+'">'+esc(c)+'</button>').join('');
              for(const b of document.querySelectorAll('#tabs button'))b.onclick=()=>{tab=b.dataset.c;draw()};
              const list=games.filter(g=>tab=='All'||g.category==tab);
              document.getElementById('gamelist').innerHTML=list.length?list.map(g=>'<div class=card><span class=cat>'+esc(g.category)+'</span><h3>'+esc(g.name)+'</h3><p>'+esc(g.about)+'</p>'
                +(g.playing>0?'<span class=playing>● '+g.playing+' playing now</span>':'')+'</div>').join(''):'<div class=card><p>No games right now.</p></div>'}
            function load(){fetch('/status.json').then(r=>r.json()).then(s=>{
              document.getElementById('dot').className='dot on';
              document.getElementById('online').textContent=s.online+' of '+s.max+' players online';
              if(JSON.stringify(s.games)!==JSON.stringify(games)){games=s.games||[];draw()}
            }).catch(()=>{document.getElementById('dot').className='dot';document.getElementById('online').textContent='Server offline'})}
            load();setInterval(load,15000);
            </script></body></html>
            """;
}
