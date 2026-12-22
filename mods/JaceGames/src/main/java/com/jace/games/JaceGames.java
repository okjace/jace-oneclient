package com.jace.games;

import com.jace.core.JaceCore;
import com.jace.core.commands.JCmd;
import com.jace.games.games.Duels;
import com.jace.games.games.Koth;
import com.jace.games.games.SkyWars;
import com.jace.games.games.Spleef;
import com.jace.games.games.BlockParty;
import com.jace.games.games.Paintball;
import com.jace.games.games.Bridge;
import com.jace.worlds.JaceWorlds;
import java.io.File;
import java.util.ArrayList;
import java.util.List;
import org.bukkit.Bukkit;
import org.bukkit.NamespacedKey;
import org.bukkit.plugin.java.JavaPlugin;

/** Jace Games: minigames for Jace Worlds. Every game has its own command and uses the shared game menu. */
public final class JaceGames extends JavaPlugin {
    private static JaceGames instance;
    private NamespacedKey key;
    private Stats stats;
    private final List<MiniGame> games = new ArrayList<>();

    public static JaceGames get() { return instance; }
    public NamespacedKey key() { return key; }
    public Stats stats() { return stats; }

    @Override
    public void onEnable() {
        instance = this;
        saveDefaultConfig();
        key = new NamespacedKey(this, "g");
        stats = new Stats(new File(getDataFolder(), "stats.yml"));
        games.add(new SkyWars(this));
        games.add(new Spleef(this));
        games.add(new Duels(this));
        games.add(new Koth(this));
        games.add(new BlockParty(this));
        games.add(new Paintball(this));
        games.add(new Bridge(this));
        List<JCmd> cmds = new ArrayList<>();
        for (MiniGame g : games) {
            JaceWorlds.get().register(g);
            Bukkit.getPluginManager().registerEvents(g, this);
            cmds.add(JCmd.of(g.command(), g.name() + ": play, leave, stats, top").aliases(g.aliases().toArray(String[]::new)).perm(null)
                    .usage("/" + g.command() + " [play|leave|stats|top]").run(g::command).complete(g::complete));
        }
        JaceCore.get().registerCommands(this, cmds);
        Bukkit.getScheduler().runTaskTimer(this, () -> { for (MiniGame g : games) g.syncBots(); }, 1L, 1L);
        Bukkit.getScheduler().runTaskTimer(this, stats::save, 20L * 60, 20L * 60);
        getLogger().info("Jace Games is ready: " + String.join(", ", games.stream().map(MiniGame::name).toList()) + ".");
    }

    @Override
    public void onDisable() {
        for (MiniGame g : games) {
            g.closeAll();
            JaceWorlds w = JaceWorlds.get();
            if (w != null) w.unregister(g.id());
        }
        if (stats != null) stats.save();
    }
}
