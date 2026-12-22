package com.jace.core;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.sun.net.httpserver.HttpExchange;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerResourcePackStatusEvent;

/**
 * The Jace resource pack (custom menu screens). It's inside the JaceCore jar, served by the web panel at
 * /pack/jace-&lt;hash&gt;.zip and offered to Java players on join. Menus only use the custom screens for players
 * whose game said the pack loaded, so Bedrock players and anyone who said no keep the normal menus.
 */
public final class Pack implements Listener {
    /** Item model that draws nothing: for the extra slots of a big button. */
    public static final NamespacedKey BLANK = new NamespacedKey("jace", "blank");
    private static final UUID PACK_ID = UUID.nameUUIDFromBytes("jace-menus".getBytes(StandardCharsets.UTF_8));

    private static byte[] zip;
    private static byte[] sha1;
    private static String hash = "";
    private static final Set<UUID> loaded = ConcurrentHashMap.newKeySet();
    /** The small pack for older game versions, by pack format (they can't read the menu fonts). */
    private static final UUID OLD_PACK_ID = UUID.nameUUIDFromBytes("jace-old".getBytes(StandardCharsets.UTF_8));
    private static final java.util.Map<Integer, byte[]> oldZips = new ConcurrentHashMap<>();

    private final JaceCore plugin;

    Pack(JaceCore plugin) {
        this.plugin = plugin;
        try (InputStream in = plugin.getResource("jace-pack.zip")) {
            zip = in == null ? null : in.readAllBytes();
            if (zip != null) {
                sha1 = MessageDigest.getInstance("SHA-1").digest(zip);
                hash = HexFormat.of().formatHex(sha1);
            }
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't load the Jace resource pack: " + e.getMessage());
        }
        plugin.getLogger().info("Resource pack: " + (zip == null ? "missing" : (zip.length / 1024) + " KB, " + (url() == null ? "web panel off, not sent" : url())));
    }

    /** True when this player's game loaded the Jace pack, so custom menu screens show correctly. */
    public static boolean has(Player p) {
        return p != null && loaded.contains(p.getUniqueId());
    }

    /**
     * A copy of an item that shows nothing (for the extra slots of a big button), keeping its name and lore.
     * The item model jace:blank hides it on 1.21.2 and newer; it's a structure void too, which the pack's copy for
     * 1.21.1 (no item models there) draws see-through.
     */
    public static org.bukkit.inventory.ItemStack blank(org.bukkit.inventory.ItemStack it) {
        org.bukkit.inventory.ItemStack b = it.withType(org.bukkit.Material.STRUCTURE_VOID);
        b.editMeta(m -> m.setItemModel(BLANK));
        return b;
    }

    /** Where players download the pack, or null when it can't be served. */
    public static String url() {
        JaceCore core = JaceCore.get();
        if (zip == null || core == null || core.webEditor() == null || !core.webEditor().running()) return null;
        return core.webEditor().address() + "/pack/jace-" + hash.substring(0, 12) + ".zip";
    }

    /** The resource pack format an older game version reads (by its protocol number). */
    static int formatFor(int protocol) {
        int[][] t = {{47, 1}, {107, 2}, {315, 3}, {393, 4}, {573, 5}, {751, 6}, {755, 7}, {757, 8}, {759, 9}, {761, 12}, {762, 13}, {763, 15},
                {764, 18}, {765, 22}, {766, 32}, {767, 34}, {768, 42}, {769, 46}, {770, 55}, {771, 63}, {772, 64}, {773, 69}, {774, 75}};
        int f = 1;
        for (int[] r : t) if (protocol >= r[0]) f = r[1];
        return f;
    }

    /** The oldest pack format that gets the menu screens: 1.21.1. Older versions get the small pack. */
    static final int OLDEST_MENUS = 34;
    private static final java.util.Map<Integer, byte[]> fullZips = new ConcurrentHashMap<>();

    /**
     * The whole pack for an older game version (1.21.1 to 26.2): the same menu fonts, with that version's pack format,
     * so it loads there. 1.21.1 also gets a see-through structure void (see {@link #blank}).
     */
    static byte[] forFormat(int format) {
        return fullZips.computeIfAbsent(format, f -> {
            try {
                var bytes = new java.io.ByteArrayOutputStream();
                try (var out = new java.util.zip.ZipOutputStream(bytes);
                     var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
                    for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                        if (e.getName().equals("pack.mcmeta")) continue;
                        out.putNextEntry(entry(e.getName()));
                        out.write(in.readAllBytes());
                        out.closeEntry();
                    }
                    // Up to 1.21.8 (format 64) a pack names one format (and a range from 1.20.2 on); from 1.21.9 (65) a range.
                    // The range reaches up to 26.x, so a version between the ones listed in formatFor still loads it.
                    String meta = f < 65
                            ? "{\"pack\":{\"pack_format\":" + f + ",\"supported_formats\":[" + f + ",64],\"description\":\"\u00a7bJace Server \u00a77menus\"}}"
                            : "{\"pack\":{\"min_format\":" + f + ",\"max_format\":120,\"description\":\"\u00a7bJace Server \u00a77menus\"}}";
                    out.putNextEntry(entry("pack.mcmeta"));
                    out.write(meta.getBytes(StandardCharsets.UTF_8));
                    out.closeEntry();
                    if (f < 42) {
                        out.putNextEntry(entry("assets/minecraft/models/item/structure_void.json"));
                        out.write("{\"parent\":\"minecraft:item/generated\",\"textures\":{\"layer0\":\"jace:item/empty\"}}".getBytes(StandardCharsets.UTF_8));
                        out.closeEntry();
                    }
                }
                return bytes.toByteArray();
            } catch (IOException e) { return null; }
        });
    }

    /** A zip entry with a fixed time, so the same pack always has the same hash (players keep it between restarts). */
    private static java.util.zip.ZipEntry entry(String name) {
        var e = new java.util.zip.ZipEntry(name);
        e.setTime(1767225600000L);
        return e;
    }

    /** A small pack a game version older than 1.21.1 can load: just the name and picture (no menu screens there). */
    static byte[] oldZip(int format) {
        return oldZips.computeIfAbsent(format, f -> {
            try {
                var bytes = new java.io.ByteArrayOutputStream();
                try (var out = new java.util.zip.ZipOutputStream(bytes)) {
                    out.putNextEntry(new java.util.zip.ZipEntry("pack.mcmeta"));
                    String meta = "{\"pack\":{\"pack_format\":" + f + (f >= 18 ? ",\"supported_formats\":[" + f + "," + f + "]" : "")
                            + (f >= 65 ? ",\"min_format\":" + f + ",\"max_format\":" + f : "") + ",\"description\":\"\u00a7bJace Server\"}}";
                    out.write(meta.getBytes(StandardCharsets.UTF_8));
                    out.closeEntry();
                    if (zip != null) try (var in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(zip))) {
                        for (var e = in.getNextEntry(); e != null; e = in.getNextEntry()) {
                            if (!e.getName().equals("pack.png")) continue;
                            out.putNextEntry(new java.util.zip.ZipEntry("pack.png"));
                            out.write(in.readAllBytes());
                            out.closeEntry();
                        }
                    }
                }
                return bytes.toByteArray();
            } catch (IOException e) { return null; }
        });
    }

    /** Web panel handler for /pack/... */
    public static void serve(HttpExchange ex) throws IOException {
        try (ex) {
            String path = ex.getRequestURI().getPath();
            if (zip != null && path.startsWith("/pack/jace-v")) {
                // /pack/jace-v<format>-<hash>.zip: the whole pack for an older version
                byte[] z = null;
                try {
                    int f = Integer.parseInt(path.substring(12, path.indexOf('-', 12)));
                    if (f >= OLDEST_MENUS) z = forFormat(f);
                } catch (Exception ignored) { }
                if (z == null) { ex.sendResponseHeaders(404, -1); return; }
                ex.getResponseHeaders().set("Content-Type", "application/zip");
                boolean head = ex.getRequestMethod().equalsIgnoreCase("HEAD");
                ex.sendResponseHeaders(200, head ? -1 : z.length);
                if (!head) try (OutputStream out = ex.getResponseBody()) { out.write(z); }
                return;
            }
            if (zip != null && path.startsWith("/pack/jace-old-")) {
                // /pack/jace-old-<format>-<hash>.zip
                byte[] z = null;
                try { z = oldZip(Integer.parseInt(path.substring(15, path.indexOf('-', 15)))); } catch (Exception ignored) { }
                if (z == null) { ex.sendResponseHeaders(404, -1); return; }
                ex.getResponseHeaders().set("Content-Type", "application/zip");
                boolean head = ex.getRequestMethod().equalsIgnoreCase("HEAD");
                ex.sendResponseHeaders(200, head ? -1 : z.length);
                if (!head) try (OutputStream out = ex.getResponseBody()) { out.write(z); }
                return;
            }
            if (zip == null || !path.startsWith("/pack/jace-")) {
                ex.sendResponseHeaders(404, -1);
                return;
            }
            ex.getResponseHeaders().set("Content-Type", "application/zip");
            ex.getResponseHeaders().set("Cache-Control", "public, max-age=86400");
            boolean head = ex.getRequestMethod().equalsIgnoreCase("HEAD");
            ex.sendResponseHeaders(200, head ? -1 : zip.length);
            if (!head) try (OutputStream out = ex.getResponseBody()) { out.write(zip); }
        }
    }

    /** Offers the pack (every join, and /resourcepack). 1.21.1 to 26.2 get a copy with their pack format; older versions a small pack. */
    static void offer(Player p) {
        String url = url();
        if (url == null || !p.isOnline()) return;
        if (Clients.bedrock(p)) return;                                 // Bedrock can't use Java packs
        int v = Clients.protocol(p);
        if (v > 0 && v < Clients.serverProtocol()) {
            int f = formatFor(v);
            if (f >= OLDEST_MENUS) {
                // 1.21.1 and newer: the whole pack, with this version's pack format, so the menu screens show here too
                byte[] z = forFormat(f);
                if (z == null) return;
                try {
                    byte[] h = MessageDigest.getInstance("SHA-1").digest(z);
                    String vUrl = url.substring(0, url.indexOf("/pack/")) + "/pack/jace-v" + f + "-" + HexFormat.of().formatHex(h).substring(0, 12) + ".zip";
                    p.setResourcePack(PACK_ID, vUrl, h, Msg.parse("<aqua>Jace Server</aqua> <gray>has its own menu screens. Load them?"), false);
                } catch (Exception ignored) { }
                return;
            }
            byte[] z = oldZip(f);
            if (z == null) return;
            try {
                byte[] h = MessageDigest.getInstance("SHA-1").digest(z);
                String oldUrl = url.substring(0, url.indexOf("/pack/")) + "/pack/jace-old-" + f + "-" + HexFormat.of().formatHex(h).substring(0, 12) + ".zip";
                p.setResourcePack(OLD_PACK_ID, oldUrl, h, Msg.parse("<aqua>Jace Server</aqua> <gray>resource pack. Load it?"), false);
            } catch (Exception ignored) { }
            return;
        }
        p.setResourcePack(PACK_ID, url, sha1, Msg.parse("<aqua>Jace Server</aqua> <gray>has its own menu screens. Load them?"), false);
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        loaded.remove(p.getUniqueId());
        Bukkit.getScheduler().runTaskLater(plugin, () -> offer(p), 30L);
    }

    @EventHandler
    public void onStatus(PlayerResourcePackStatusEvent e) {
        if (!PACK_ID.equals(e.getID())) return;
        switch (e.getStatus()) {
            case SUCCESSFULLY_LOADED -> loaded.add(e.getPlayer().getUniqueId());
            case DECLINED, FAILED_DOWNLOAD, FAILED_RELOAD, INVALID_URL, DISCARDED -> loaded.remove(e.getPlayer().getUniqueId());
            default -> { }
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        loaded.remove(e.getPlayer().getUniqueId());
    }

    /** One line for /jacecore pack. */
    static String status(Player p) {
        return "Pack " + (zip == null ? "missing" : hash.substring(0, 12)) + ", url " + url() + (p == null ? "" : ", " + p.getName() + (has(p) ? " has it loaded" : " doesn't have it loaded"));
    }
}
