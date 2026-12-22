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
import org.bukkit.event.EventPriority;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.plugin.java.JavaPlugin;

import java.io.File;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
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
            // Give them a rank, a permission in their data and one from another plugin, to see jail take them and give them back.
            PlayerData d = JaceCore.get().data().get(p);
            d.rank = "mod";
            d.permissions.add("jacetest.saved");
            d.changed();
            secret = p.addAttachment(this, "jacetest.secret", true);
            check("before jail they're op and have the other plugin's permission", p.isOp() && p.hasPermission("jacetest.secret"));
            cmd("jail JaceTester 3 Griefing");
        });
        step(4, () -> {
            check("jailed player is in the jail world (" + where(p) + ")", where(p).equals("jace_jail"));
            check("jailed player is in survival (" + p.getGameMode() + ")", p.getGameMode() == GameMode.SURVIVAL);
            check("jailed player holds the jail pickaxe (" + p.getInventory().getItemInMainHand().getType() + ")",
                    p.getInventory().getItemInMainHand().getType() == Material.STONE_PICKAXE);
            check("jail has coal ore", countCoal(p.getWorld()) > 10);
            PlayerData d = JaceCore.get().data().get(p);
            check("jail takes their rank and saved permissions (rank '" + d.rank + "', " + d.permissions + ")", d.rank.isEmpty() && d.permissions.isEmpty());
            check("jail takes op", !p.isOp());
            check("jail takes permissions from other plugins too", !p.hasPermission("jacetest.secret"));
            check("what jail took is saved for later", "mod".equals(data().getString("jails." + id + ".old-rank")) && data().getBoolean("jails." + id + ".old-op"));
            p.setGameMode(GameMode.CREATIVE);
            check("can't go into creative in jail (" + p.getGameMode() + ")", p.getGameMode() == GameMode.SURVIVAL);
            blocked.clear();
            p.chat("/warns");
            p.chat("/msg Victim hi");
            check("jail blocks every command (" + blocked + ")", blocked.equals(List.of("/warns", "/msg Victim hi")));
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
            PlayerData d = JaceCore.get().data().get(p);
            check("getting out gives back their rank and saved permissions (rank '" + d.rank + "', " + d.permissions + ")",
                    d.rank.equals("mod") && d.permissions.contains("jacetest.saved"));
            check("getting out gives back op", p.isOp());
            check("getting out gives back the other plugin's permission", p.hasPermission("jacetest.secret"));
            p.chat("/jailworld");
        });
        step(2, () -> {
            check("/jailworld takes an admin to the jail as a spectator, not jailed (" + where(p) + ", " + p.getGameMode() + ")",
                    where(p).equals("jace_jail") && p.getGameMode() == GameMode.SPECTATOR && !JusticeApi.jailed(id));
            p.chat("/jailworld");
        });
        step(3, () -> {
            check("/jailworld again goes back (" + where(p) + ", " + p.getGameMode() + ")", inLobby(p) && p.getGameMode() != GameMode.SPECTATOR);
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
            p.chat("/appeal jail This should be blocked");
        });
        step(2, () -> {
            check("no /appeal in jail by default (" + appealType(2) + ")", appealType(2).equals("none"));
            org.bukkit.plugin.Plugin jj = Bukkit.getPluginManager().getPlugin("JaceJustice");
            jj.getConfig().set("jail.commands-allowed", List.of("appeal"));
            p.chat("/appeal jail I am sorry please let me out");
            jj.getConfig().set("jail.commands-allowed", List.of());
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
        });
        punishSteps(p);
        step(2, () -> {
            stage("banned");
            cmd("ban JaceTester Hacking");
        });
    }

    // ---- bans, mutes, times, menus ----------------------------------------------------------------

    final UUID victim = UUID.randomUUID();
    final UUID boss = UUID.randomUUID();
    final List<String> chats = Collections.synchronizedList(new ArrayList<>());

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        chats.add(PlainTextComponentSerializer.plainText().serialize(e.message()));
    }

    long ban(UUID id) { return data().getLong("bans." + id + ".until", -1); }
    boolean hasBan(UUID id) { return data().isConfigurationSection("bans." + id); }
    boolean listed(UUID id) {
        return Bukkit.getBanList(BanListType.PROFILE).isBanned((org.bukkit.profile.PlayerProfile) Bukkit.createProfile(id, "Victim"));
    }
    java.util.Date listedUntil(UUID id) {
        org.bukkit.BanEntry<?> e = Bukkit.getBanList(BanListType.PROFILE).getBanEntry((org.bukkit.profile.PlayerProfile) Bukkit.createProfile(id, "Victim"));
        return e == null ? null : e.getExpiration();
    }
    static boolean about(long at, long want) { return Math.abs(at - want) < 60_000; }
    static long now() { return System.currentTimeMillis(); }
    static String plain(Component c) { return PlainTextComponentSerializer.plainText().serialize(c); }

    String menuTitle(Player p) {
        return p.getOpenInventory().getTopInventory().getHolder() == null ? "(no menu)" : plain(p.getOpenInventory().title());
    }

    void click(Player p, int slot) {
        InventoryView v = p.getOpenInventory();
        Bukkit.getPluginManager().callEvent(new InventoryClickEvent(v, InventoryType.SlotType.CONTAINER, slot, ClickType.LEFT, InventoryAction.PICKUP_ALL));
    }

    Material at(Player p, int slot) {
        ItemStack it = p.getOpenInventory().getTopInventory().getItem(slot);
        return it == null ? Material.AIR : it.getType();
    }

    Object field(Object o, String name) throws Exception {
        Field f = o.getClass().getDeclaredField(name);
        f.setAccessible(true);
        return f.get(o);
    }

    Object call(Object o, String name, Class<?>[] types, Object... args) throws Exception {
        Method m = o.getClass().getDeclaredMethod(name, types);
        m.setAccessible(true);
        return m.invoke(o, args);
    }

    interface Risky { void run() throws Exception; }
    Runnable r(Risky x) {
        return () -> { try { x.run(); } catch (Exception e) { throw new RuntimeException(e); } };
    }

    void punishSteps(Player p) {
        UUID id = p.getUniqueId();
        step(1, () -> {
            // Staff need a higher rank than who they punish. Give the tester one, like a Mod rank would.
            com.jace.core.Hooks.Ranks old = com.jace.core.Hooks.ranks;
            com.jace.core.Hooks.ranks = (com.jace.core.Hooks.Ranks) java.lang.reflect.Proxy.newProxyInstance(com.jace.core.Hooks.Ranks.class.getClassLoader(),
                    new Class<?>[]{com.jace.core.Hooks.Ranks.class}, (proxy, m, args) -> {
                        if (m.getName().equals("weight") && args != null && args.length == 1 && args[0] instanceof PlayerData d) return d.id.equals(id) ? 100 : d.id.equals(boss) ? 200 : 0;
                        try {
                            return m.invoke(old, args);
                        } catch (java.lang.reflect.InvocationTargetException e) {
                            throw e.getCause();
                        }
                    });
            PlayerData bd = JaceCore.get().data().get(boss);
            bd.name = "Boss";
            bd.changed();
            JaceCore.get().data().save(bd);
            PlayerData vd = JaceCore.get().data().get(victim);
            vd.name = "Victim";
            vd.changed();
            JaceCore.get().data().save(vd);
            cmd("ban Victim 2d Hacking stuff");
        });
        step(1, () -> {
            check("/ban with a time saves it (" + (ban(victim) - now()) + " ms left)", about(ban(victim), now() + 2 * 86_400_000L));
            java.util.Date d = listedUntil(victim);
            check("/ban with a time is in the server's ban list with an end (" + d + ")", d != null && about(d.getTime(), now() + 2 * 86_400_000L));
            check("ban reason saved", "Hacking stuff".equals(data().getString("bans." + victim + ".reason")));
            cmd("unban Victim 2s Appeal okay");
        });
        step(1, () -> {
            check("a timed /unban waits (" + data().getConfigurationSection("later-unbans") + ")", listed(victim) && data().isConfigurationSection("later-unbans.ban_" + victim));
        });
        step(13, () -> {
            check("the timed unban happens", !listed(victim) && !hasBan(victim));
            check("the unban reason waits for when they join (" + lastNote(victim) + ")",
                    String.valueOf(lastNote(victim)).endsWith("Appeal okay"));
            cmd("ban Victim Being mean");
        });
        step(1, () -> {
            check("/ban with no time is forever (" + ban(victim) + ", list end " + listedUntil(victim) + ")", ban(victim) == 0 && listed(victim) && listedUntil(victim) == null);
            cmd("tempban Victim 1w Old habit");
        });
        step(1, () -> {
            check("/tempban works like /ban with a time", about(ban(victim), now() + 7 * 86_400_000L));
            cmd("unban Victim");
        });
        step(1, () -> {
            check("/unban with no time unbans now", !listed(victim) && !hasBan(victim));
            cmd("mute Victim 1h Spam");
        });
        step(1, () -> {
            PlayerData vd = JaceCore.get().data().get(victim);
            check("/mute with a time (" + (vd.muteUntil - now()) + " ms)", about(vd.muteUntil, now() + 3_600_000L) && "Spam".equals(vd.muteReason));
            cmd("unmute Victim Sorry");
        });
        step(1, () -> {
            check("/unmute", JaceCore.get().data().get(victim).muteUntil == 0);
            cmd("mute Victim");
        });
        step(1, () -> {
            check("/mute with no time is forever", JaceCore.get().data().get(victim).muteUntil < 0);
            cmd("unmute Victim");
            // menus: /ban Victim opens the time step
            p.chat("/ban Victim");
        });
        step(1, () -> {
            check("/ban <player> opens the time menu (" + menuTitle(p) + ")", menuTitle(p).contains("how long"));
            click(p, 12); // 1 day
        });
        step(1, () -> {
            check("then the reason menu (" + menuTitle(p) + ")", menuTitle(p).contains("why"));
            click(p, 0); // Hacking
        });
        step(1, () -> {
            check("then are you sure (" + menuTitle(p) + ")", menuTitle(p).contains("Are you sure you want to ban Victim"));
            check("nothing is banned before yes", !hasBan(victim));
            click(p, 15); // No
        });
        step(1, () -> {
            check("No doesn't ban", !hasBan(victim));
            p.chat("/ban Victim 3d Typed out");
        });
        step(1, () -> {
            check("a typed /ban still asks are you sure (" + menuTitle(p) + ")", menuTitle(p).contains("Are you sure"));
            click(p, 11); // Yes
        });
        step(1, () -> {
            check("Yes bans for the picked time", about(ban(victim), now() + 3 * 86_400_000L) && "Typed out".equals(data().getString("bans." + victim + ".reason")));
            p.chat("/mute Victim");
        });
        step(1, () -> {
            check("/mute <player> opens the time menu", menuTitle(p).contains("how long"));
            click(p, 22); // type a time
        });
        step(1, () -> {
            p.chat("45m");
        });
        step(1, () -> {
            check("typed time goes on to the reason menu (" + menuTitle(p) + ")", menuTitle(p).contains("why"));
            click(p, 21); // type a reason
        });
        step(1, () -> p.chat("Typed reason here"));
        step(1, () -> {
            PlayerData vd = JaceCore.get().data().get(victim);
            check("menu mute with typed time and reason (" + (vd.muteUntil - now()) + ", " + vd.muteReason + ")",
                    about(vd.muteUntil, now() + 45 * 60_000L) && "Typed reason here".equals(vd.muteReason));
            check("typed answers didn't go to chat (" + chats + ")", !chats.contains("45m") && !chats.contains("Typed reason here"));
            p.chat("/punish Victim");
        });
        step(1, () -> {
            check("/punish <player> menu (" + menuTitle(p) + ")", menuTitle(p).contains("Punish Victim"));
            check("it shows Ban, Mute, Jail and Warn", at(p, 10) == Material.BARRIER && at(p, 12) == Material.PAPER && at(p, 14) == Material.IRON_BARS && at(p, 16) == Material.BELL);
            check("and Unban and Unmute because they're banned and muted", at(p, 20) == Material.LIME_DYE && at(p, 22) == Material.LIME_DYE);
            click(p, 20); // Unban
        });
        step(1, () -> {
            check("Unban asks when (" + menuTitle(p) + ")", menuTitle(p).contains("when"));
            click(p, 10); // Now
        });
        step(1, () -> click(p, 0)); // first unban reason
        step(1, () -> {
            check("menu unban (" + lastNote(victim) + ")", !hasBan(victim) && !listed(victim)
                    && String.valueOf(lastNote(victim)).endsWith("Appeal accepted"));
            p.chat("/punish");
        });
        step(1, () -> {
            check("/punish opens the player list (" + menuTitle(p) + ")", menuTitle(p).contains("pick a player"));
            p.closeInventory();
            cmd("unmute Victim");
            // a ban from somewhere else, shown like the template
            Bukkit.getBanList(BanListType.PROFILE).addBan((org.bukkit.profile.PlayerProfile) Bukkit.createProfile(victim, "Victim"), "Old ban", (java.util.Date) null, "Console");
        });
        step(1, r(() -> {
            Object punish = field(com.jace.justice.JaceJustice.get(), "punish");
            Component c = (Component) call(punish, "listedBan", new Class<?>[]{UUID.class, String.class}, victim, "Victim");
            String t = c == null ? "null" : plain(c);
            getLogger().info("JUSTEST listed ban screen: " + t.replace("\n", " | "));
            check("a ban from the server's own list is shown like the template", t.contains("Jace Server -- Banned") && t.contains("Hello Victim, your join request has been denied because you are banned.")
                    && t.contains("You can appeal at") && t.contains("Your reason is: Old ban") && t.contains("This will expire never"));
            // a ban appeal accepted lifts it
            Object appeals = field(com.jace.justice.JaceJustice.get(), "appeals");
            Object ap = call(appeals, "file", new Class<?>[]{org.bukkit.command.CommandSender.class, UUID.class, String.class, String.class, int.class, String.class},
                    null, victim, "Victim", "ban", 0, "Please unban me");
            int n = (int) field(ap, "number");
            cmd("appeals accept " + n);
        }));
        step(1, () -> {
            check("accepting a ban appeal lifts a ban from the server's list", !listed(victim));
            cmd("mute JaceTester 10m Testing mute");
            chats.clear();
        });
        step(1, () -> p.chat("hello while muted"));
        step(1, () -> {
            check("a muted player's chat doesn't go out (" + chats + ")", !chats.contains("hello while muted"));
            cmd("unmute JaceTester");
        });
        step(1, () -> p.chat("hello after unmute"));
        step(1, () -> {
            check("after /unmute they can chat (" + chats + ")", chats.contains("hello after unmute"));
            JusticeApi.setIdentity(pl -> pl.getUniqueId().equals(id) ? fake : null);
            JusticeApi.refresh(p);
            cmd("mute JaceTester 1h Nick mute");
        });
        step(1, () -> {
            check("a mute while nicked is on the nick, not the account", JaceCore.get().data().get(p).muteUntil == 0 && data().isConfigurationSection("mutes." + fake));
            chats.clear();
            p.chat("nick talking");
        });
        step(1, () -> {
            check("the nick can't chat", !chats.contains("nick talking"));
            JusticeApi.setIdentity(null);
            JusticeApi.refresh(p);
            p.chat("real me talking");
        });
        step(1, () -> {
            check("nick off: the real account can chat (" + chats + ")", chats.contains("real me talking"));
            cmd("jail JaceTester 500 4s Timed jail");
        });
        step(3, () -> check("timed jail: in jail (" + where(p) + ")", where(p).equals("jace_jail")));
        step(5, () -> {
            check("timed jail lets them out when the time is up (" + where(p) + ")", !JusticeApi.jailed(id) && inLobby(p));
            cmd("warn JaceTester 2s Short warn");
        });
        step(0.5, () -> check("timed warn counts", JusticeApi.warns(id) == 1));
        step(3, () -> {
            check("timed warn goes away", JusticeApi.warns(id) == 0);
            p.chat("/mute Boss 1h Not allowed");
            p.chat("/ban Boss 1h Not allowed");
        });
        step(1, () -> {
            check("can't mute someone with a higher rank", JaceCore.get().data().get(boss).muteUntil == 0 && !data().isConfigurationSection("mutes." + boss));
            check("can't ban someone with a higher rank (" + menuTitle(p) + ")", !menuTitle(p).contains("Are you sure") && !hasBan(boss));
            p.chat("/ban JaceTester 1h Me");
            p.chat("/jail JaceTester 5 Me");
            p.chat("/warn JaceTester Me");
            p.chat("/mute JaceTester 1h Me");
        });
        step(2, () -> {
            check("can't ban yourself (" + menuTitle(p) + ")", !menuTitle(p).contains("Are you sure") && !hasBan(id));
            check("can't jail, warn or mute yourself", !JusticeApi.jailed(id) && JusticeApi.warns(id) == 0 && JaceCore.get().data().get(p).muteUntil == 0);
            cmd("mute Boss 1m Console can");
        });
        step(1, () -> {
            check("the console can still punish anyone", data().isConfigurationSection("mutes." + boss));
            cmd("unmute Boss");
            check("Jace Skins is on the test server", Bukkit.getPluginManager().isPluginEnabled("JaceSkins"));
            cmd("mute JaceTester 1h Mute while nicked");
            cmd("jail JaceTester 500 Jail while nicked");
            cmd("ban Victim 1h Ban while nicked");
        });
        step(3, r(() -> {
            // A nick that started after these: /nick off lifts them.
            nickOff(victim, now() - 60_000);
            nickOff(id, now() - 60_000);
        }));
        step(3, () -> {
            check("/nick off lifts a ban given during the nick", !hasBan(victim) && !listed(victim));
            check("/nick off lifts a mute given during the nick", !data().isConfigurationSection("mutes." + id) && JaceCore.get().data().get(p).muteUntil == 0);
            check("/nick off lifts a jail given during the nick (" + where(p) + ")", !JusticeApi.jailed(id) && inLobby(p));
            cmd("mute JaceTester 1h Mute before the nick");
        });
        step(1, r(() -> nickOff(id, now() + 60_000)));
        step(1, () -> {
            check("/nick off keeps a mute from before the nick", data().isConfigurationSection("mutes." + id));
            cmd("unmute JaceTester");
            cmd("jail Victim 9999999999999999999999999999 Huge");
            cmd("jail JaceTester 500 Later test");
            cmd("unjail JaceTester 8s Later reason");
            cmd("warn JaceTester Later warn");
            cmd("unwarn JaceTester all 8s Taken back");
        });
        step(3, () -> {
            check("a huge amount of coal is kept exactly (" + data().getString("jails." + victim + ".needed") + ")",
                    "9999999999999999999999999999".equals(data().getString("jails." + victim + ".needed")) && JusticeApi.coalLeft(victim) == Integer.MAX_VALUE
                    && JusticeApi.coalLeftExact(victim).toString().equals("9999999999999999999999999999"));
            check("a timed /unjail waits", JusticeApi.jailed(id) && where(p).equals("jace_jail"));
            check("a timed /unwarn waits", JusticeApi.warns(id) == 1);
            cmd("unjail Victim");
        });
        step(16, () -> {
            check("a timed /unjail lets them out later (" + where(p) + ")", !JusticeApi.jailed(id) && inLobby(p));
            check("a timed /unwarn takes the warn back later", JusticeApi.warns(id) == 0);
            check("the huge jail is gone after /unjail", !JusticeApi.jailed(victim));
            check("rank is back after a timed /unjail", JaceCore.get().data().get(p).rank.equals("mod") && p.isOp());
        });
    }

    /** Fires Jace Skins' own NickRemovedEvent, as /nick off does for a Mod+ nick. */
    void nickOff(UUID who, long since) throws Exception {
        org.bukkit.plugin.Plugin skins = Bukkit.getPluginManager().getPlugin("JaceSkins");
        Class<?> cls = Class.forName("com.jace.skins.NickRemovedEvent", true, skins.getClass().getClassLoader());
        Object ev = cls.getConstructor(UUID.class, String.class, long.class, boolean.class).newInstance(who, "Nicky", since, true);
        Bukkit.getPluginManager().callEvent((org.bukkit.event.Event) ev);
    }

    void third(Player p) {
        step(3, () -> {
            check("unbanned player can join again", true);
            check("the unban reason was shown when they joined", !data().contains("notes." + p.getUniqueId()));
            check("a jail given while offline sends them to jail on join (" + where(p) + ")", where(p).equals("jace_jail"));
            cmd("unjail JaceTester");
        });
        step(3, () -> {
            check("/unjail lets them out (" + where(p) + ")", inLobby(p));
            check("a jail given while offline still gives back rank and op", JaceCore.get().data().get(p).rank.equals("mod") && p.isOp());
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

    /** While banned: check the website appeal, unban them a few seconds later with a reason, and jail them while they're offline. */
    void poll() {
        if (stage.equals("banned")) {
            ConfigurationSection s = data().getConfigurationSection("appeals");
            if (s == null) return;
            for (String k : s.getKeys(false)) {
                if (s.getString(k + ".type", "").equals("ban") && s.getString(k + ".status", "").equals("open") && s.getString(k + ".name", "").equals("JaceTester")) {
                    check("ban appeal from the website (" + s.getString(k + ".message") + ")", s.getString(k + ".message", "").contains("not hacking"));
                    UUID id = UUID.fromString(s.getString(k + ".id"));
                    tester = id;
                    check("/ban of an online player bans them forever", ban(id) == 0);
                    cmd("unban JaceTester 3s Your ban was a mistake");
                    stage("waiting");
                    return;
                }
            }
        } else if (stage.equals("waiting")) {
            if (hasBan(tester)) return;
            check("the timed unban lifted their ban", !Bukkit.getBanList(BanListType.PROFILE).isBanned((org.bukkit.profile.PlayerProfile) Bukkit.createProfile(tester, "JaceTester")));
            check("the unban reason is waiting for them", String.valueOf(lastNote(tester)).endsWith("Your ban was a mistake"));
            cmd("jail JaceTester 2 Offline jail");
            stage("unbanned");
        }
    }

    UUID tester;

    /** The newest note waiting for them (they can have a few, like an unban and an unjail). */
    String lastNote(UUID who) {
        List<String> l = data().getStringList("notes." + who);
        return l.isEmpty() ? null : l.get(l.size() - 1);
    }
    org.bukkit.permissions.PermissionAttachment secret;
    final List<String> blocked = new java.util.ArrayList<>();

    @EventHandler(priority = org.bukkit.event.EventPriority.MONITOR)
    public void onCommandTry(org.bukkit.event.player.PlayerCommandPreprocessEvent e) {
        if (e.isCancelled()) blocked.add(e.getMessage());
    }
}
