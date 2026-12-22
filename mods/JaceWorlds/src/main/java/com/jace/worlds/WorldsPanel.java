package com.jace.worlds;

import com.google.gson.JsonObject;
import com.jace.core.web.PanelForm;
import com.jace.core.web.PanelSection;
import com.jace.core.web.WebEditor;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.World;
import org.bukkit.entity.Player;

/** The "Maps" page of the web panel: verify maps, the lobby settings, and the worlds. */
final class WorldsPanel implements PanelSection {
    private final JaceWorlds plugin;

    WorldsPanel(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    @Override public String id() { return "maps"; }
    @Override public String title() { return "Maps"; }
    @Override public String permission() { return "jaceworlds.admin"; }

    private JsonObject mapRow(GameMap m) {
        Game g = plugin.game(m.game);
        return PanelForm.row(m.name + "  ·  " + (g == null ? m.game : g.name()),
                "By " + m.authorName + " · played " + m.plays + " times · id " + m.id
                        + (m.verified ? " · ✔ Jace Verified" : m.published ? " · published" : " · not published yet"));
    }

    @Override
    public JsonObject describe() {
        PanelForm f = new PanelForm("Maps", "Jace Worlds: the lobby, games and player-made maps. Published maps show under Community maps; "
                + "Jace Verified maps show in each game's main map menu. You can also verify in game: right-click a map in the menu, or /map verify <id>.");
        List<GameMap> all = plugin.maps().all();

        f.group("Waiting for Jace Verified", "Published maps that aren't verified yet. Try them first: /map play <id>.");
        List<JsonObject> waiting = new ArrayList<>();
        for (GameMap m : all) if (m.published && !m.verified) {
            JsonObject r = mapRow(m);
            PanelForm.button(r, "verify", m.id, "✔ Verify", "primary", null);
            PanelForm.button(r, "unpublish", m.id, "Unpublish", null, "Hide " + m.name + " from Community maps?");
            waiting.add(r);
        }
        f.actions("Community maps", null, waiting, "Nothing waiting.");

        List<JsonObject> verified = new ArrayList<>();
        for (GameMap m : all) if (m.verified) verified.add(PanelForm.button(mapRow(m), "unverify", m.id, "Remove ✔", null, "Take Jace Verified off " + m.name + "?"));
        f.actions("Jace Verified maps", null, verified, "No Jace Verified maps yet.");

        List<JsonObject> building = new ArrayList<>();
        for (GameMap m : all) if (!m.published) building.add(PanelForm.button(mapRow(m), "delete", m.id, "Delete", "danger",
                "Delete " + m.name + "? Its world is moved to plugins/JaceWorlds/deleted-maps, not thrown away."));
        f.actions("Being built (" + building.size() + ")", null, building, "Nobody is building a map right now.");

        f.group("Lobby and Survival", null);
        f.bool("lobby.send-on-join", "Send players to the lobby when they join", "Off = they join where they left.",
                plugin.getConfig().getBoolean("lobby.send-on-join", true));
        f.number("maps.max-per-player", "Maps each player can make", "jaceworlds.maps.unlimited ignores this.",
                plugin.getConfig().getInt("maps.max-per-player", 3), 0, 100);
        f.list("survival.worlds", "Survival worlds", "These share the Survival inventory.", plugin.survivalWorlds());

        List<JsonObject> worlds = new ArrayList<>();
        for (World w : Bukkit.getWorlds()) worlds.add(PanelForm.row(w.getName(), "Group " + plugin.group(w) + " · " + w.getPlayers().size() + " players"));
        f.actions("Loaded worlds", "Make more in game with /jw create <name> [normal|flat|void].", worlds, null);
        return f.build();
    }

    @Override
    public String save(JsonObject v) {
        List<String> survival = PanelForm.list(v, "survival.worlds", 20);
        if (survival.isEmpty()) return "Keep at least one Survival world.";
        plugin.getConfig().set("lobby.send-on-join", PanelForm.bool(v, "lobby.send-on-join", true));
        plugin.getConfig().set("maps.max-per-player", (int) PanelForm.num(v, "maps.max-per-player", 3, 0, 100));
        plugin.getConfig().set("survival.worlds", survival);
        plugin.saveConfig();
        return null;
    }

    @Override
    public JsonObject action(WebEditor.Session s, String action, String arg) {
        GameMap m = plugin.maps().get(arg);
        if (m == null) return WebEditor.error("That map isn't there any more.");
        switch (action) {
            case "verify", "unverify" -> {
                if (action.equals("verify") && !m.published) return WebEditor.error("Only published maps can be verified.");
                m.verified = action.equals("verify");
                m.save();
                plugin.getLogger().info(s.who() + (m.verified ? " verified " : " unverified ") + "map " + m.name + " from the web panel.");
                Player author = Bukkit.getPlayer(m.author);
                if (m.verified && author != null) com.jace.core.Msg.send(author,
                        "<aqua><bold>Your map <white><n></white> is now Jace Verified!</bold> <gray>It shows in the main map menu.", com.jace.core.Msg.p("n", m.name));
            }
            case "unpublish" -> {
                m.published = false;
                m.verified = false;
                m.save();
            }
            case "delete" -> {
                if (!plugin.maps().delete(m)) return WebEditor.error("Couldn't delete it right now (someone may be in it).");
            }
            default -> {
                return WebEditor.error("Unknown button.");
            }
        }
        return null;
    }
}
