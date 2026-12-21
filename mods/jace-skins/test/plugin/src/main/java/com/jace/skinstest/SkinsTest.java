package com.jace.skinstest;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.jace.core.JaceCore;
import com.jace.core.data.PlayerData;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

/**
 * Test only, never on the real server. The stand-in player joins twice. The first time it uses /skin, a stand-in
 * /nick (like a nickname plugin: it sets the Jace Core nickname and the display name), clicks Yes and types a
 * name, turns asking off, resets, tries a name that doesn't exist and picks Notch's skin. The second time it
 * checks Notch's skin is already on when it joins. Each result is a "SKINTEST PASS/FAIL" line in the server log.
 */
public final class SkinsTest extends JavaPlugin implements Listener {
    private final List<String> asks = new ArrayList<>();
    private final List<String> fails = new ArrayList<>();
    private int passes;
    private int joins;

    @Override
    public void onEnable() {
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().getPlugin("JaceSkins").getLogger().addHandler(new Handler() {
            @Override public void publish(LogRecord r) { if (r.getMessage() != null && r.getMessage().startsWith("Asked")) asks.add(r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
    }

    /** Stand-in /nick: /nick <name>, /nick off, and /nick fail (does nothing, like a /nick that was refused). */
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        if (!(s instanceof Player p) || a.length == 0) return true;
        if (a[0].equals("fail")) { p.sendMessage("You can't use that nickname."); return true; }
        PlayerData d = JaceCore.get().data().get(p);
        if (a[0].equals("off")) { d.nick = null; p.displayName(null); }
        else { d.nick = a[0]; p.displayName(Component.text(a[0])); }
        d.changed();
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        joins++;
        if (joins == 1) first(p);
        else second(p);
    }

    private void first(Player p) {
        at(40, () -> say(p, "/skin Notch"));
        at(200, () -> {
            check(wearing(p, "Notch"), "/skin Notch puts Notch's skin on (" + who(p) + ")");
            check(signed(p), "the skin is signed by Mojang, so games show it");
            check(saved(p), "the skin is saved in skins.yml");
        });
        at(220, () -> say(p, "/nick CoolGuy"));
        at(260, () -> check(asks.size() == 1 && asks.get(0).contains(p.getName()), "/nick CoolGuy asks about a new skin (" + asks + ")"));
        at(280, () -> say(p, "/nick fail"));
        at(320, () -> check(asks.size() == 1, "a /nick that didn't change anything doesn't ask (" + asks.size() + " asks)"));
        at(340, () -> say(p, "/nick off"));
        at(380, () -> check(asks.size() == 1, "/nick off doesn't ask (" + asks.size() + " asks)"));
        at(400, () -> say(p, "/nick jeb_"));
        at(440, () -> check(asks.size() == 2 && asks.get(1).contains("offered jeb_"), "/nick jeb_ asks and offers jeb_'s skin (" + (asks.size() > 1 ? asks.get(1) : "no ask") + ")"));
        // Clicking [Yes] runs /skin choose; then the next chat message is the name.
        at(450, () -> say(p, "/skin choose"));
        at(460, () -> say(p, "jeb_"));
        at(600, () -> check(wearing(p, "jeb_"), "Yes, then typing jeb_ in chat puts jeb_'s skin on (" + who(p) + ")"));
        at(620, () -> say(p, "/skin never"));
        at(640, () -> say(p, "/nick Another"));
        at(680, () -> check(asks.size() == 2, "after Don't ask again, /nick doesn't ask (" + asks.size() + " asks)"));
        at(700, () -> say(p, "/skin ask on"));
        at(720, () -> say(p, "/skin reset"));
        at(740, () -> {
            check(who(p).equals("own skin"), "/skin reset puts their own skin back (" + who(p) + ")");
            check(!saved(p), "/skin reset takes it out of skins.yml");
        });
        at(760, () -> say(p, "/skin zzqxnotarealname"));
        at(900, () -> check(who(p).equals("own skin") && p.isOnline(), "a name nobody has changes nothing (" + who(p) + ")"));
        at(920, () -> say(p, "/skin Notch"));
        at(1060, () -> {
            check(wearing(p, "Notch"), "Notch's skin again before leaving (" + who(p) + ")");
            getLogger().info("SKINTEST FIRST JOIN DONE");
        });
    }

    private void second(Player p) {
        check(wearing(p, "Notch"), "joining again: Notch's skin is already on when they join (" + who(p) + ")");
        at(60, () -> {
            check(wearing(p, "Notch") && p.isOnline(), "joining again: still Notch's skin a few seconds later (" + who(p) + ")");
            getLogger().info("SKINTEST DONE " + passes + " passed, " + fails.size() + " failed" + (fails.isEmpty() ? "" : ": " + fails));
        });
    }

    private void say(Player p, String text) {
        if (!p.isOnline()) { check(false, "still online to say " + text); return; }
        getLogger().info("SKINTEST says: " + text);
        p.chat(text);
    }

    private static String texture(Player p) {
        for (ProfileProperty pr : p.getPlayerProfile().getProperties()) if (pr.getName().equals("textures")) return pr.getValue();
        return null;
    }

    private static String who(Player p) {
        String v = texture(p);
        if (v == null) return "own skin";
        String json = new String(Base64.getDecoder().decode(v), StandardCharsets.UTF_8);
        var m = Pattern.compile("\"profileName\"\\s*:\\s*\"([^\"]+)\"").matcher(json);
        return m.find() ? m.group(1) : "unknown skin";
    }

    private static boolean wearing(Player p, String name) { return name.equals(who(p)); }

    private static boolean signed(Player p) {
        for (ProfileProperty pr : p.getPlayerProfile().getProperties())
            if (pr.getName().equals("textures")) return pr.getSignature() != null && !pr.getSignature().isEmpty();
        return false;
    }

    private boolean saved(Player p) {
        try {
            File f = new File(Bukkit.getPluginManager().getPlugin("JaceSkins").getDataFolder(), "skins.yml");
            return f.exists() && Files.readString(f.toPath()).contains(p.getUniqueId().toString());
        } catch (Exception e) {
            return false;
        }
    }

    private void at(long ticks, Runnable r) { Bukkit.getScheduler().runTaskLater(this, r, ticks); }

    private void check(boolean ok, String what) {
        if (ok) passes++; else fails.add(what);
        getLogger().info("SKINTEST " + (ok ? "PASS " : "FAIL ") + what);
    }
}
