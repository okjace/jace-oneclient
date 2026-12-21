package com.jace.justicetest;

import com.destroystokyo.paper.profile.PlayerProfile;
import com.jace.core.JaceCore;
import com.jace.core.data.PlayerData;
import com.jace.justice.JusticeApi;
import com.jace.worlds.Game;
import com.jace.worlds.GameMap;
import com.jace.worlds.JaceWorlds;
import io.papermc.paper.ban.BanListType;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.ban.ProfileBanList;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Field;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.UUID;

/** Drives Jace Justice the way staff and a player would, and prints JUSTEST lines. */
public final class JusticeTest extends JavaPlugin implements Listener {

    int passed, failed, joins;
    String stage = "start";
    GameMap map;
    final TestGame game = new TestGame();
    UUID fake = UUID.randomUUID();
    final Deque<Object[]> steps = new ArrayDeque<>();

    static final class TestGame implements Game {
        int plays, leaves;
        public String id() { return "testgame"; }
        public String name() { return "Test Game"; }
        public Material icon() { return Material.STONE; }
        public String description() { return "A game for the test"; }
        public boolean usesMaps() { return true; }
        public void play(Player p, GameMap m) { plays++; }
        public void leave(Player p) { leaves++; }
    }

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        JaceWorlds.get().register(game);
        Bukkit.getScheduler().runTaskTimer(this, this::poll, 20L, 20L);
    }

    void check(String name, boolean ok) {
        if (ok) passed++; else failed++;
        getLogger().info("JUSTEST " + (ok ? "PASS " : "FAIL ") + name);
    }

    void stage(String s) {
        stage = s;
        getLogger().info("JUSTEST STAGE " + s);
    }

    void cmd(String c) {
        getLogger().info("JUSTEST console: " + c);
        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), c);
    }

    YamlConfiguration data() {
        return YamlConfiguration.loadConfiguration(new File(getDataFolder().getParentFile(), "JaceJustice/data.yml"));
    }

    String appealStatus(int n) {
        return data().getString("appeals." + n + ".status", "none");
    }

    String appealType(int n) {
        return data().getString("appeals." + n + ".type", "none");
    }

    static String where(Player p) {
        return p.getWorld().getName();
    }

    boolean inLobby(Player p) {
        return JaceWorlds.get().place(p.getWorld()).equals("lobby");
    }

    /** Runs the steps one after another, each after its wait in seconds. */
    void run(Player p) {
        if (steps.isEmpty()) return;
        Object[] s = steps.poll();
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (!p.isOnline()) { getLogger().info("JUSTEST player left before a step"); return; }
            try {
                ((Runnable) s[1]).run();
            } catch (Throwable t) {
                check("step threw " + t, false);
                t.printStackTrace();
            }
            run(p);
        }, (long) ((double) s[0] * 20));
    }

    void step(double seconds, Runnable r) {
        steps.add(new Object[]{seconds, r});
    }

    @EventHandler
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        joins++;
        steps.clear();
        if (joins == 1) first(p);
        else if (stage.equals("unbanned")) third(p);
        run(p);
    }

    void first(Player p) {
        UUID id = p.getUniqueId();
        step(5, () -> {
            check("joins in the lobby (" + where(p) + ")", inLobby(p));
            p.setOp(true);
            p.chat("/restart");
        });
        step(2, () -> {
            check("/restart in the lobby keeps them in the lobby", inLobby(p));
            map = JaceWorlds.get().maps().create(game, "Test Map", id, p.getName());
            JaceWorlds.get().playMap(p, map);
        });
        step(4, () -> {
            check("playing the test map (" + where(p) + ", plays " + game.plays + ")", where(p).startsWith("jmap_") && game.plays == 1);
            p.chat("/restart");
        });
        step(4, () -> {
            check("/restart starts the game over (plays " + game.plays + ", leaves " + game.leaves + ")", game.plays == 2 && game.leaves >= 1 && where(p).startsWith("jmap_"));
            p.chat("/stop");
        });
        step(3, () -> {
            check("/stop goes to the lobby (" + where(p) + ")", inLobby(p));
            check("the server is still running after a player's /stop", Bukkit.getServer().isStopping() == false);
            JaceWorlds.get().playMap(p, map);
        });
        step(4, () -> {
            check("back in the game", where(p).startsWith("jmap_"));
            p.chat("/spawn");
        });
        step(3, () -> {
            check("/spawn goes to the lobby (" + where(p) + ")", inLobby(p));
            cmd("warn JaceTester Spamming chat");
            check("warn is saved (" + JusticeApi.warns(id) + ")", JusticeApi.warns(id) == 1);
            cmd("jail JaceTester 3 Griefing");
        });
        step(4, () -> {
            check("jailed player is in the jail world (" + where(p) + ")", where(p).equals("jace_jail"));
            check("jailed player is in survival (" + p.getGameMode() + ")", p.getGameMode() == GameMode.SURVIVAL);
            check("jailed player holds the jail pickaxe (" + p.getInventory().getItemInMainHand().getType() + ")",
                    p.getInventory().getItemInMainHand().getType() == Material.STONE_PICKAXE);
            check("jail has coal ore", countCoal(p.getWorld()) > 10);
            p.chat("/spawn");
            p.chat("/lobby");
            p.chat("/stop");
        });
        step(3, () -> {
            check("/spawn, /lobby and /stop don't get out of jail (" + where(p) + ")", where(p).equals("jace_jail"));
            World w = p.getWorld();
            for (int i = 0; i < 3; i++) w.getBlockAt(i, 65, -5).setType(Material.COAL_ORE);
            p.breakBlock(w.getBlockAt(0, 65, -5));
            p.breakBlock(w.getBlockAt(1, 65, -5));
            check("2 coal mined, 1 left (" + JusticeApi.coalLeft(id) + ")", JusticeApi.coalLeft(id) == 1);
            check("mined coal drops nothing", w.getNearbyEntities(w.getBlockAt(0, 65, -5).getLocation(), 3, 3, 3, en -> en instanceof org.bukkit.entity.Item).isEmpty());
            check("a block outside the mine can't be broken", !p.breakBlock(w.getBlockAt(10, 64, 10)) && w.getBlockAt(10, 64, 10).getType() != Material.AIR);
            p.breakBlock(w.getBlockAt(2, 65, -5));
        });
        step(4, () -> {
            check("mining all the coal lets them out (" + where(p) + ")", !JusticeApi.jailed(id) && inLobby(p));
            check("the jail pickaxe is gone", !p.getInventory().contains(Material.STONE_PICKAXE));
            p.chat("/appeal warn 1 I was not spamming at all");
        });
        step(2, () -> {
            check("warn appeal filed (" + appealType(1) + " " + appealStatus(1) + ")", appealType(1).equals("warn") && appealStatus(1).equals("open"));
            cmd("appeals accept 1 ok");
        });
        step(2, () -> {
            check("accepted warn appeal takes the warn back (" + JusticeApi.warns(id) + ")", JusticeApi.warns(id) == 0 && appealStatus(1).equals("accepted"));
            cmd("jail JaceTester 50 Testing");
        });
        step(4, () -> {
            check("jailed again", where(p).equals("jace_jail"));
            p.chat("/appeal jail I am sorry please let me out");
        });
        step(2, () -> {
            check("jail appeal filed", appealType(2).equals("jail"));
            cmd("appeals accept 2");
        });
        step(4, () -> {
            check("accepted jail appeal lets them out (" + where(p) + ")", !JusticeApi.jailed(id) && inLobby(p));
            PlayerData d = JaceCore.get().data().get(p);
            d.muteUntil = System.currentTimeMillis() + 3_600_000L;
            d.muteReason = "Test mute";
            d.changed();
            p.chat("/appeal mute Please unmute me now");
        });
        step(2, () -> {
            check("mute appeal filed", appealType(3).equals("mute"));
            cmd("appeals deny 3 No");
        });
        step(2, () -> {
            check("denied mute appeal keeps the mute", JaceCore.get().data().get(p).isMuted() && appealStatus(3).equals("denied"));
            p.chat("/appeal mute Please unmute me again");
        });
        step(2, () -> {
            check("can't appeal again right after a deny", appealType(4).equals("none"));
            JusticeApi.setIdentity(pl -> pl.getUniqueId().equals(id) ? fake : null);
            JusticeApi.jail(fake, "Nicky", 10, "nick test", "Test");
        });
        step(4, () -> {
            check("a jail on the nick's own id sends them to jail (" + where(p) + ")", where(p).equals("jace_jail"));
            check("the real account isn't jailed", !JusticeApi.jailed(id));
            JusticeApi.setIdentity(null);
            JusticeApi.refresh(p);
        });
        step(4, () -> {
            check("turning the nick off takes them out of jail (" + where(p) + ")", inLobby(p));
            check("the nick is still jailed for next time", JusticeApi.jailed(fake));
            JusticeApi.release(fake, "test over");
            JaceCore.get().data().get(p).muteUntil = 0;
            stage("banned");
            ProfileBanList bans = Bukkit.getBanList(BanListType.PROFILE);
            bans.addBan((org.bukkit.profile.PlayerProfile) p.getPlayerProfile(), "Hacking", (java.util.Date) null, "Test");
            p.kick(Component.text("You are banned from this server."));
        });
    }

    void third(Player p) {
        step(3, () -> {
            check("unbanned player can join again", true);
            check("a jail given while offline sends them to jail on join (" + where(p) + ")", where(p).equals("jace_jail"));
            cmd("unjail JaceTester");
        });
        step(3, () -> {
            check("/unjail lets them out (" + where(p) + ")", inLobby(p));
            p.chat("/dangerstop");
        });
        step(3, () -> {
            check("/dangerstop without confirm leaves the server running", !Bukkit.getServer().isStopping());
            getLogger().info("JUSTEST DONE " + passed + " passed, " + failed + " failed");
            p.chat("/dangerstop confirm");
        });
    }

    int countCoal(World w) {
        int n = 0;
        for (int x = -5; x <= 5; x++) for (int z = -5; z <= 5; z++) for (int y = 65; y <= 68; y++)
            if (w.getBlockAt(x, y, z).getType() == Material.COAL_ORE) n++;
        return n;
    }

    /** While banned: accept the ban appeal sent from the website, and jail them while they're offline. */
    void poll() {
        if (!stage.equals("banned")) return;
        ConfigurationSection s = data().getConfigurationSection("appeals");
        if (s == null) return;
        for (String k : s.getKeys(false)) {
            if (s.getString(k + ".type", "").equals("ban") && s.getString(k + ".status", "").equals("open")) {
                check("ban appeal from the website (" + s.getString(k + ".message") + ")", s.getString(k + ".message", "").contains("not hacking"));
                cmd("appeals accept " + k + " Welcome back");
                ProfileBanList bans = Bukkit.getBanList(BanListType.PROFILE);
                UUID id = UUID.fromString(s.getString(k + ".id"));
                PlayerProfile prof = Bukkit.createProfile(id, "JaceTester");
                check("accepting the ban appeal unbans them", !bans.isBanned((org.bukkit.profile.PlayerProfile) prof));
                cmd("jail JaceTester 2 Offline jail");
                stage("unbanned");
                return;
            }
        }
    }
}
