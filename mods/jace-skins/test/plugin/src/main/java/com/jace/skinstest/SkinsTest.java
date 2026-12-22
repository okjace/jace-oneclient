package com.jace.skinstest;

import com.destroystokyo.paper.profile.ProfileProperty;
import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.data.PlayerData;
import io.papermc.paper.ban.BanListType;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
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
import java.util.Date;
import java.util.List;
import java.util.UUID;
import java.util.logging.Handler;
import java.util.logging.LogRecord;
import java.util.regex.Pattern;

/**
 * Test only, never on the real server. The stand-in player joins twice. The first time it uses /skin and /nick,
 * clicks Yes and types a name, turns asking off, gets a mute and a ban while nicked and takes the nickname off,
 * resets, tries a name that doesn't exist, and leaves with Notch's skin and the nickname Rejoiner. The second
 * time it checks both are back when it joins. Each result is a "SKINTEST PASS/FAIL" line in the server log.
 */
public final class SkinsTest extends JavaPlugin implements Listener {
    private final List<String> asks = new ArrayList<>();
    private final List<String> fails = new ArrayList<>();
    private int passes;
    private int joins;

    /** Stand-in ranks (the real server has Jace Ranks): default < MVP-Jace+ < Mod < Admin. */
    static final List<String> RANKS = List.of("default", "MVP-Jace+", "Mod", "Admin");

    @Override
    public void onEnable() {
        Hooks.ranks = new Hooks.Ranks() {
            String r(PlayerData d) { return d == null || d.rank == null || !RANKS.contains(d.rank) ? "default" : d.rank; }
            @Override public Component prefix(PlayerData d) { return Component.text("[" + r(d) + "] "); }
            @Override public String nameColor(PlayerData d) { return "<white>"; }
            @Override public String rankName(PlayerData d) { return r(d); }
            @Override public int weight(PlayerData d) { return RANKS.indexOf(r(d)) * 10; }
            @Override public boolean full(PlayerData d) { return false; }
            @Override public int maxHomes(PlayerData d) { return 1; }
            @Override public List<String> names() { return RANKS; }
        };
        getServer().getPluginManager().registerEvents(this, this);
        Bukkit.getPluginManager().getPlugin("JaceSkins").getLogger().addHandler(new Handler() {
            @Override public void publish(LogRecord r) { if (r.getMessage() != null && r.getMessage().startsWith("Asked")) asks.add(r.getMessage()); }
            @Override public void flush() { }
            @Override public void close() { }
        });
    }

    private boolean decoyRan;
    private final List<String> removed = new ArrayList<>();

    /** Another plugin's /nick: it must never run, because Jace Skins takes /nick over. */
    @Override
    public boolean onCommand(CommandSender s, Command c, String label, String[] a) {
        decoyRan = true;
        getLogger().info("SKINTEST the other plugin's /nick ran");
        return true;
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onTyped(org.bukkit.event.player.PlayerCommandPreprocessEvent e) {
        getLogger().info("SKINTEST the server got the command " + e.getMessage());
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onChat(io.papermc.paper.event.player.AsyncChatEvent e) {
        getLogger().info("SKINTEST chat event (" + (e.isCancelled() ? "kept out of chat" : "shown in chat") + ")");
    }

    @EventHandler
    public void onNickRemoved(com.jace.skins.NickRemovedEvent e) {
        removed.add(e.getNick() + (e.isSecondAccount() ? " (second account)" : ""));
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        joins++;
        if (joins == 1) first(p);
        else second(p);
    }

    private void diagnose(Player p) {
        for (String name : List.of("skin", "nick", "me", "version", "jaceskins:skin")) {
            Command c = Bukkit.getCommandMap().getKnownCommands().get(name);
            getLogger().info("SKINTEST diag map " + name + " = " + (c == null ? "none" : c.getClass().getName() + " perm=" + c.getPermission() + " ok=" + c.testPermissionSilent(p)));
        }
        try {
            Object ms = Bukkit.getServer().getClass().getMethod("getServer").invoke(Bukkit.getServer());
            Object cmds = null;
            for (var m : ms.getClass().getMethods()) if (m.getParameterCount() == 0 && m.getReturnType().getSimpleName().equals("Commands")) { cmds = m.invoke(ms); break; }
            Object disp = cmds.getClass().getMethod("getDispatcher").invoke(cmds);
            Object root = disp.getClass().getMethod("getRoot").invoke(disp);
            java.util.Collection<?> kids = (java.util.Collection<?>) root.getClass().getMethod("getChildren").invoke(root);
            List<String> names = new ArrayList<>();
            for (Object k : kids) names.add((String) k.getClass().getMethod("getName").invoke(k));
            getLogger().info("SKINTEST diag dispatcher has " + names.size() + " commands; skin=" + names.contains("skin") + " nick=" + names.contains("nick") + " me=" + names.contains("me") + " version=" + names.contains("version"));
        } catch (Throwable t) { getLogger().info("SKINTEST diag dispatcher failed: " + t); }
    }

    private static boolean justice() { return Bukkit.getPluginManager().isPluginEnabled("JaceJustice"); }

    private static UUID justiceId(Player p) {
        try {
            Class<?> api = Class.forName("com.jace.justice.JusticeApi", true, Bukkit.getPluginManager().getPlugin("JaceJustice").getClass().getClassLoader());
            return (UUID) api.getMethod("identity", Player.class).invoke(null, p);
        } catch (Throwable e) {
            return new UUID(0, 0);
        }
    }

    private PlayerData data(Player p) { return JaceCore.get().data().get(p); }

    private void first(Player p) {
        // Not an op: everything comes from the rank, like on the real server.
        data(p).rank = "Admin";
        at(20, () -> diagnose(p));
        at(25, () -> { say(p, "/me hello"); say(p, "/version"); });
        at(30, () -> getLogger().info("SKINTEST dispatchCommand(player, skin help) gave " + Bukkit.dispatchCommand(p, "skin help")));
        at(40, () -> say(p, "/skin Notch"));
        at(200, () -> {
            check(wearing(p, "Notch"), "/skin Notch puts Notch's skin on (" + who(p) + ")");
            check(signed(p), "the skin is signed by Mojang, so games show it");
            check(saved(p), "the skin is saved in skins.yml");
        });
        at(220, () -> say(p, "/nick CoolGuy"));
        at(260, () -> {
            check(asks.size() == 1 && asks.get(0).contains("JaceTester"), "/nick CoolGuy asks about a new skin (" + asks + ")");
            check(p.getName().equals("CoolGuy"), "/nick CoolGuy changes the name itself (above their head, tab list, messages): " + p.getName());
            if (justice()) check(!justiceId(p).equals(p.getUniqueId()), "Jace Justice punishes the nick's own id while nicked (" + justiceId(p) + ")");
            check(plain(p.displayName()).equals("CoolGuy"), "the display name is just the nickname (" + plain(p.displayName()) + ")");
            check(Hooks.name(p).hoverEvent() == null && data(p).nick == null, "nothing shows it's a nickname (no real name on hover)");
            check(Bukkit.getPlayerExact("CoolGuy") == p && Bukkit.getPlayerExact("JaceTester") == null, "commands find them by the nickname, not the real name");
            check(wearing(p, "Notch"), "the skin stays when the name changes (" + who(p) + ")");
            check(!decoyRan, "Jace Skins' /nick ran, not the other plugin's");
        });
        at(280, () -> say(p, "/nick a"));
        at(320, () -> check(asks.size() == 1 && p.getName().equals("CoolGuy"), "a nickname that isn't allowed changes nothing and doesn't ask (" + asks.size() + " asks, " + p.getName() + ")"));
        at(340, () -> say(p, "/nick off"));
        at(380, () -> {
            check(asks.size() == 1, "/nick off doesn't ask (" + asks.size() + " asks)");
            if (justice()) check(justiceId(p).equals(p.getUniqueId()), "after /nick off, Jace Justice uses their real id again");
            check(p.getName().equals("JaceTester") && Bukkit.getPlayerExact("JaceTester") == p, "/nick off gives their own name back (" + p.getName() + ")");
        });
        at(400, () -> say(p, "/nick jeb_"));
        at(440, () -> check(asks.size() == 2 && asks.get(1).contains("offered jeb_"), "/nick jeb_ asks and offers jeb_'s skin (" + (asks.size() > 1 ? asks.get(1) : "no ask") + ")"));
        // Clicking [Yes] runs /skin choose; then the next chat message is the name.
        at(450, () -> say(p, "/skin choose"));
        at(460, () -> say(p, "jeb_"));
        at(600, () -> check(wearing(p, "jeb_"), "Yes, then typing jeb_ in chat puts jeb_'s skin on (" + who(p) + ")"));
        at(620, () -> say(p, "/skin never"));
        at(640, () -> say(p, "/nick Another"));
        at(680, () -> check(asks.size() == 2 && p.getName().equals("Another"), "after Don't ask again, /nick doesn't ask (" + asks.size() + " asks)"));
        at(700, () -> say(p, "/skin ask on"));
        // Second account (op = Mod and up): a mute given while nicked goes away with /nick off.
        at(710, () -> { data(p).muteUntil = System.currentTimeMillis() + 3_600_000; data(p).muteReason = "test"; data(p).changed(); });
        at(720, () -> say(p, "/nick off"));
        at(760, () -> check(data(p).muteUntil == 0 && p.getName().equals("JaceTester"), "/nick off lifts a mute given while nicked (mute until " + data(p).muteUntil + ")"));
        // A mute from before the nickname stays.
        at(770, () -> { data(p).muteUntil = System.currentTimeMillis() + 3_600_000; data(p).changed(); });
        at(780, () -> say(p, "/nick Shadow"));
        at(800, () -> say(p, "/nick off"));
        at(840, () -> {
            check(data(p).muteUntil > System.currentTimeMillis(), "a mute from before the nickname stays after /nick off");
            data(p).muteUntil = 0; data(p).muteReason = null; data(p).changed();
        });
        // A ban given while nicked: the console's /nick off <player> lifts it.
        at(850, () -> say(p, "/nick Banned1"));
        at(870, () -> Bukkit.getBanList(BanListType.PROFILE).addBan(p.getPlayerProfile(), "test", (Date) null, "SkinsTest"));
        at(875, () -> check(Bukkit.getBanList(BanListType.PROFILE).isBanned(p.getPlayerProfile()), "the test ban is on the ban list"));
        at(880, () -> { getLogger().info("SKINTEST console: nick off JaceTester"); Bukkit.dispatchCommand(Bukkit.getConsoleSender(), "nick off JaceTester"); });
        at(920, () -> {
            check(!Bukkit.getBanList(BanListType.PROFILE).isBanned(Bukkit.createProfile(p.getUniqueId(), "JaceTester")), "/nick off JaceTester from the console lifts a ban given while nicked");
            check(p.getName().equals("JaceTester"), "/nick off from the console gives their name back (" + p.getName() + ")");
            check(removed.contains("Banned1 (second account)"), "other plugins hear that the nickname came off (" + removed + ")");
        });
        at(930, () -> say(p, "/skin reset"));
        at(950, () -> {
            check(who(p).equals("own skin"), "/skin reset puts their own skin back (" + who(p) + ")");
            check(!saved(p), "/skin reset takes it out of skins.yml");
        });
        at(960, () -> say(p, "/skin zzqxnotarealname"));
        at(1100, () -> check(who(p).equals("own skin") && p.isOnline(), "a name nobody has changes nothing (" + who(p) + ")"));
        // The default rank can't /nick.
        at(1102, () -> data(p).rank = "default");
        at(1104, () -> say(p, "/nick Nope"));
        at(1110, () -> { check(p.getName().equals("JaceTester"), "the default rank can't use /nick (" + p.getName() + ")"); data(p).rank = "Admin"; });
        // A rank that isn't lower than theirs isn't allowed.
        at(1112, () -> say(p, "/nick Sneaky Admin"));
        at(1118, () -> check(p.getName().equals("JaceTester"), "/nick with their own rank (not lower) is refused (" + p.getName() + ")"));
        at(1120, () -> say(p, "/skin Notch"));
        at(1140, () -> say(p, "/nick Rejoiner mvp-jace+"));
        at(1260, () -> {
            check(wearing(p, "Notch") && p.getName().equals("Rejoiner"), "Notch's skin and the name Rejoiner before leaving (" + who(p) + ", " + p.getName() + ")");
            check(plain(Hooks.ranks.prefix(data(p))).equals("[MVP-Jace+] "), "nicked as MVP-Jace+, everyone sees that rank (" + plain(Hooks.ranks.prefix(data(p))) + ")");
            check(Hooks.ranks.weight(data(p)) == 30, "but they keep what their real rank can do (weight " + Hooks.ranks.weight(data(p)) + ")");
            getLogger().info("SKINTEST FIRST JOIN DONE");
        });
    }

    private void second(Player p) {
        check(wearing(p, "Notch"), "joining again: Notch's skin is already on when they join (" + who(p) + ")");
        at(60, () -> {
            check(wearing(p, "Notch") && p.isOnline(), "joining again: still Notch's skin a few seconds later (" + who(p) + ")");
            check(p.getName().equals("Rejoiner"), "joining again: still called Rejoiner (" + p.getName() + ")");
            check(plain(Hooks.ranks.prefix(data(p))).equals("[MVP-Jace+] "), "joining again: still shown as MVP-Jace+");
            check("JaceTester".equals(data(p).name), "Jace Core still knows their real name (" + data(p).name + ")");
            getLogger().info("SKINTEST DONE " + passes + " passed, " + fails.size() + " failed" + (fails.isEmpty() ? "" : ": " + fails));
        });
    }

    private void say(Player p, String text) {
        if (!p.isOnline()) { check(false, "still online to say " + text); return; }
        getLogger().info("SKINTEST says: " + text);
        if (text.startsWith("/")) {
            // The stand-in player types it, like the game sends a typed command.
            try {
                Files.writeString(new File("say.txt").toPath(), text + "\n", StandardCharsets.UTF_8,
                        java.nio.file.StandardOpenOption.CREATE, java.nio.file.StandardOpenOption.APPEND);
            } catch (Exception e) {
                check(false, "could write the command for the stand-in player: " + e);
            }
        } else p.chat(text);
    }

    private static String plain(Component c) { return c == null ? "" : PlainTextComponentSerializer.plainText().serialize(c); }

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
