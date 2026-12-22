package com.jace.worlds;

import com.jace.core.JaceCore;
import com.jace.core.Msg;
import java.io.File;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.SecureRandom;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.logging.Level;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;

/**
 * Exports a map as a .zip: its world (opens in singleplayer too) plus jace-map.yml with everything the game set up
 * on it (Bedwars team spawns, generators, shop prices...). Saved in plugins/JaceWorlds/exports, and when the web
 * panel is on, the player gets a download link that works for 30 minutes.
 */
final class MapExport {
    private static final SecureRandom RANDOM = new SecureRandom();

    private MapExport() {}

    static boolean mayExport(Player p, GameMap map) {
        return map.author.equals(p.getUniqueId()) || map.builders.contains(p.getUniqueId()) || p.hasPermission("jaceworlds.admin");
    }

    static void export(JaceWorlds plugin, Player p, GameMap map) {
        if (!mayExport(p, map)) { Msg.error(p, "Only the people who made " + map.name + " can export it."); return; }
        World w = Bukkit.getWorld(map.worldName);
        if (w != null) w.save();
        File folder = Maps.folder(map.worldName);
        if (!folder.isDirectory() || !folder.getName().equals(map.worldName)) { Msg.error(p, "Couldn't find that map's world."); return; }
        YamlConfiguration info = new YamlConfiguration();
        info.set("id", map.id);
        info.set("name", map.name);
        info.set("game", map.game);
        info.set("author", map.authorName);
        info.set("spawn", java.util.Arrays.stream(map.spawn).boxed().toList());
        info.set("exported", System.currentTimeMillis());
        info.set("data", map.data);
        String infoText = info.saveToString();
        String safe = map.name.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9]+", "-").replaceAll("^-|-$", "");
        File out = new File(plugin.getDataFolder(), "exports/" + (safe.isEmpty() ? map.id : safe) + "-" + map.id + ".zip");
        Msg.send(p, "<gray>Exporting <white><n></white>...", Msg.p("n", map.name));
        Bukkit.getScheduler().runTaskAsynchronously(plugin, () -> {
            try {
                zip(folder.toPath(), map.worldName, infoText, out);
            } catch (IOException e) {
                plugin.getLogger().log(Level.WARNING, "Couldn't export map " + map.id, e);
                Bukkit.getScheduler().runTask(plugin, () -> Msg.error(p, "The export didn't work: " + e.getMessage()));
                return;
            }
            Bukkit.getScheduler().runTask(plugin, () -> done(plugin, p, map, out));
        });
    }

    private static void done(JaceWorlds plugin, Player p, GameMap map, File out) {
        plugin.getLogger().info(p.getName() + " exported map " + map.id + " to " + out.getPath());
        String size = String.format(Locale.ROOT, "%.1f MB", out.length() / 1048576.0);
        var web = JaceCore.get() == null ? null : JaceCore.get().webEditor();
        if (web != null && web.running() && web.address() != null) {
            String token = HexFormat.of().formatHex(RANDOM.generateSeed(12));
            String path = "/map-export/" + token + "/" + out.getName();
            web.route(path, ex -> {
                try {
                    if (!out.isFile()) { ex.sendResponseHeaders(404, -1); return; }
                    ex.getResponseHeaders().set("Content-Type", "application/zip");
                    ex.getResponseHeaders().set("Content-Disposition", "attachment; filename=\"" + out.getName() + "\"");
                    ex.sendResponseHeaders(200, out.length());
                    try (OutputStream o = ex.getResponseBody()) { Files.copy(out.toPath(), o); }
                } finally {
                    ex.close();
                }
            });
            Bukkit.getScheduler().runTaskLater(plugin, () -> web.unroute(path), 20L * 60 * 30);
            String link = web.address().replaceAll("/+$", "") + path;
            if (p.isOnline()) Msg.send(p, "<green>Exported <white><n></white> (" + size + "). <click:open_url:'" + link + "'><hover:show_text:'<gray>Download the .zip'><aqua><u>Download it</u></aqua></hover></click> <gray>(link works for 30 minutes)",
                    Msg.p("n", map.name));
        } else if (p.isOnline()) {
            Msg.send(p, "<green>Exported <white><n></white> (" + size + "). <gray>It's saved on the server in <white>plugins/JaceWorlds/exports/" + out.getName() + "</white>.",
                    Msg.p("n", map.name));
        }
    }

    /** The world's own files (not its lock or id) plus jace-map.yml, all under one folder named after the world. */
    static void zip(Path from, String rootName, String infoText, File out) throws IOException {
        out.getParentFile().mkdirs();
        File tmp = new File(out.getPath() + ".part");
        try (ZipOutputStream z = new ZipOutputStream(Files.newOutputStream(tmp.toPath()));
             Stream<Path> files = Files.walk(from)) {
            for (Path f : (Iterable<Path>) files::iterator) {
                if (Files.isDirectory(f)) continue;
                String rel = from.relativize(f).toString().replace('\\', '/');
                if (List.of("session.lock", "uid.dat").contains(rel)) continue;
                z.putNextEntry(new ZipEntry(rootName + "/" + rel));
                try {
                    Files.copy(f, z);
                } catch (IOException busy) {
                    // A file the server is writing right now: skip it rather than fail the whole export.
                }
                z.closeEntry();
            }
            z.putNextEntry(new ZipEntry(rootName + "/jace-map.yml"));
            z.write(infoText.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            z.closeEntry();
        }
        Files.move(tmp.toPath(), out.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING);
    }
}
