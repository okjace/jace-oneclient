package com.jace.trolls;

import com.jace.core.Hooks;
import com.jace.core.JaceCore;
import com.jace.core.Msg;
import com.jace.core.Settings;
import com.jace.core.commands.JCmd;
import com.jace.worlds.Menu;
import io.papermc.paper.event.player.AsyncChatEvent;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Particle;
import org.bukkit.Sound;
import org.bukkit.attribute.Attribute;
import org.bukkit.attribute.AttributeInstance;
import org.bukkit.block.Block;
import org.bukkit.block.data.BlockData;
import org.bukkit.entity.Entity;
import org.bukkit.entity.EntityType;
import org.bukkit.entity.FallingBlock;
import org.bukkit.entity.Item;
import org.bukkit.entity.Player;
import org.bukkit.entity.TNTPrimed;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.inventory.PrepareItemCraftEvent;
import org.bukkit.event.player.PlayerArmorStandManipulateEvent;
import org.bukkit.event.player.PlayerInteractEntityEvent;
import org.bukkit.event.entity.EntityChangeBlockEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.EntityExplodeEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerItemHeldEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.java.JavaPlugin;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;
import org.bukkit.scheduler.BukkitTask;
import org.bukkit.NamespacedKey;
import org.bukkit.util.Vector;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import java.util.function.BiConsumer;

/**
 * Jace Trolls (/trolls): Admins and higher troll lower ranks. Every troll ends by itself and
 * {@code /trolls stop <player>} undoes everything right away: items come back, sizes reset, and so on.
 */
public final class JaceTrolls extends JavaPlugin implements Listener {

    enum Kind {
        MOVE("Movement", "move", Material.FEATHER, "<aqua>"),
        SCARE("Scares", "scares", Material.CREEPER_HEAD, "<green>"),
        SCREEN("Fake screens", "screens", Material.PAPER, "<yellow>"),
        ITEMS("Inventory & items", "items", Material.CHEST, "<gold>"),
        SOUNDS("Sounds", "sounds", Material.NOTE_BLOCK, "<light_purple>"),
        EFFECTS("Particles & effects", "effects", Material.BLAZE_POWDER, "<red>"),
        MOBS("Mobs", "mobs", Material.ZOMBIE_HEAD, "<dark_green>"),
        WORLD("Blocks & world", "world", Material.GRASS_BLOCK, "<dark_aqua>"),
        CHAT("Chat & titles", "chat", Material.OAK_SIGN, "<white>");
        final String nice, word, color; final Material icon;
        Kind(String nice, String word, Material icon, String color) { this.nice = nice; this.word = word; this.icon = icon; this.color = color; }
        static Kind find(String w) {
            for (Kind k : values()) if (k.word.equalsIgnoreCase(w) || k.name().equalsIgnoreCase(w)) return k;
            return null;
        }
    }

    record Troll(String id, String name, Kind kind, Material icon, String about, BiConsumer<Active, Player> run) {}

    /** Everything a troll did to one player, so it can be undone. */
    final class Active {
        final UUID target;
        final List<Runnable> undo = new ArrayList<>();
        final List<BukkitTask> tasks = new ArrayList<>();
        /** Flag name -> server tick it ends on. Two of the same troll just keep it on until the later one ends. */
        final Map<String, Integer> flags = new HashMap<>();
        final List<UUID> spawned = new ArrayList<>();
        /** Where Freeze holds them, and when it last snapped them back. */
        Location anchor;
        int lastSnap;
        Active(UUID target) { this.target = target; }

        void later(long ticks, Runnable r) {
            tasks.removeIf(BukkitTask::isCancelled);
            tasks.add(Bukkit.getScheduler().runTaskLater(JaceTrolls.this, r, ticks));
        }

        JaceTrolls plugin() { return JaceTrolls.this; }

        boolean has(String f) {
            Integer until = flags.get(f);
            if (until == null) return false;
            if (until > Bukkit.getCurrentTick()) return true;
            flags.remove(f);
            return false;
        }

        /** Runs every {@code period} ticks, {@code times} times. */
        void repeat(long period, int times, java.util.function.IntConsumer r) {
            int[] n = {0};
            BukkitTask[] t = new BukkitTask[1];
            t[0] = Bukkit.getScheduler().runTaskTimer(JaceTrolls.this, () -> {
                Player p = Bukkit.getPlayer(target);
                if (p == null || n[0] >= times) { t[0].cancel(); return; }
                r.accept(n[0]++);
            }, 0L, period);
            tasks.add(t[0]);
        }

        /** A flag the listeners look at, on for a while. */
        void flag(String f, long ticks) {
            flags.merge(f, Bukkit.getCurrentTick() + (int) ticks, Math::max);
        }

        /** Remember how to undo this, and undo it by itself after {@code ticks}. */
        void undoAfter(long ticks, Runnable r) {
            boolean[] done = {false};
            Runnable once = () -> { if (!done[0]) { done[0] = true; r.run(); } };
            undo.add(once);
            later(ticks, once);
        }

        <T extends Entity> T spawn(Location l, Class<T> type, java.util.function.Consumer<T> setup, long ticks) {
            T e = l.getWorld().spawn(l, type, x -> {
                x.setPersistent(false);
                x.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
                if (setup != null) setup.accept(x);
            });
            spawned.add(e.getUniqueId());
            later(ticks, () -> { if (e.isValid()) e.remove(); });
            return e;
        }

        void stop() {
            for (BukkitTask t : tasks) t.cancel();
            tasks.clear();
            for (Runnable r : new ArrayList<>(undo)) try { r.run(); } catch (Exception e) { getLogger().warning("Undo failed: " + e); }
            undo.clear();
            flags.clear();
            anchor = null;
            for (UUID id : spawned) { Entity e = Bukkit.getEntity(id); if (e != null) e.remove(); }
            spawned.clear();
        }
    }

    private final Map<String, Troll> trolls = new LinkedHashMap<>();
    private final Map<UUID, Active> active = new HashMap<>();
    private final Map<UUID, Long> safeFall = new HashMap<>();
    /** Player -> when "keep everything if you die" runs out (Smite and Fake Creeper). */
    private final Map<UUID, Long> keepOnDeath = new HashMap<>();
    /** Player -> attribute -> {their real value, how many trolls are changing it right now}. */
    private final Map<UUID, Map<Attribute, double[]>> realAttr = new HashMap<>();
    private NamespacedKey key;
    private BotTrolls botTrolls;

    @Override
    public void onEnable() {
        key = new NamespacedKey(this, "troll");
        Settings.add("troll_protection", "Staff", Material.SHIELD, "Troll protection",
                "Off = anyone with /trolls can troll you, even lower ranks", "on", "off").perm("jacetrolls.use");
        TrollList.addAll(this);
        TrollPacks.addAll(this);
        botTrolls = new BotTrolls(this);
        getServer().getPluginManager().registerEvents(this, this);
        JaceCore.get().registerCommands(this, List.of(JCmd.of("smite", "Strike a player or a bot with lightning").usage("/smite [player|bot]")
                .perm("jacetrolls.smite").run((s, a) -> botTrolls.smiteCommand(s, a))
                .complete((s, a) -> {
                    if (a.length != 1) return List.of();
                    List<String> l = new ArrayList<>();
                    for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
                    l.addAll(com.jace.worlds.Bots.names());
                    return l;
                })));
        JaceCore.get().registerCommands(this, List.of(JCmd.of("trolls", "Troll a player (/trolls help)").aliases("troll").perm("jacetrolls.use")
                .run((s, a) -> command(s, a)).complete((s, a) -> {
                    if (a.length == 1) {
                        List<String> l = new ArrayList<>(List.of("stop", "protection", "list", "help", "random"));
                        for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
                        l.addAll(com.jace.worlds.Bots.names());
                        return l;
                    }
                    if (a.length == 2 && a[0].equalsIgnoreCase("protection")) return List.of("on", "off");
                    if (a.length == 2 && a[0].equalsIgnoreCase("list")) return Arrays.stream(Kind.values()).map(k -> k.word).toList();
                    if (a.length == 2 && (a[0].equalsIgnoreCase("stop") || a[0].equalsIgnoreCase("undo"))) {
                        List<String> l = new ArrayList<>(List.of("all"));
                        for (Player p : Bukkit.getOnlinePlayers()) l.add(p.getName());
                        l.addAll(com.jace.worlds.Bots.names());
                        return l;
                    }
                    if (a.length == 2 && Bukkit.getPlayerExact(a[0]) == null && com.jace.worlds.Bots.find(s, a[0]) != null) {
                        List<String> l = new ArrayList<>(List.of("random"));
                        l.addAll(botTrolls.all.keySet());
                        return l;
                    }
                    if (a.length == 2) return null;
                    if (a.length == 3) {
                        // 700 names is too many to show at once: only the ones that start with what they typed.
                        String typed = a[2].toLowerCase(Locale.ROOT);
                        List<String> l = new ArrayList<>(List.of("random"));
                        for (String id : trolls.keySet()) if (id.startsWith(typed)) l.add(id);
                        return l.size() > 200 ? l.subList(0, 200) : l;
                    }
                    return List.of();
                })));
        getLogger().info("Jace Trolls is ready with " + trolls.size() + " trolls.");
    }

    @Override
    public void onDisable() {
        if (botTrolls != null) botTrolls.stopAll();
        for (Active a : active.values()) a.stop();
        active.clear();
    }

    void add(String id, String name, Kind kind, Material icon, String about, BiConsumer<Active, Player> run) {
        trolls.put(id, new Troll(id, name, kind, icon, about, run));
    }

    NamespacedKey key() { return key; }

    Active of(Player p) { return active.computeIfAbsent(p.getUniqueId(), Active::new); }

    boolean flagged(Player p, String f) {
        Active a = active.get(p.getUniqueId());
        return a != null && a.has(f);
    }

    void safeFall(Player p, long ticks) { safeFall.put(p.getUniqueId(), System.currentTimeMillis() + ticks * 50 + 4000); }

    void keepOnDeath(Player p) { keepOnDeath.put(p.getUniqueId(), System.currentTimeMillis() + 10_000); }

    // ---------------------------------------------------------------- who may troll whom

    static boolean protectionOff(Player p) { return "off".equals(Settings.get(p, "troll_protection")); }

    boolean mayTroll(org.bukkit.command.CommandSender by, Player target) {
        if (by instanceof Player p && p.equals(target)) return true;           // trying it on yourself
        if (protectionOff(target)) return true;
        // Store ranks (Jace+) only have jacetrolls.use, not jacetrolls.full: they may only troll people with protection off.
        if (by instanceof Player p && !p.hasPermission("jacetrolls.full")) return false;
        return Hooks.weight(by) > Hooks.weight(target);
    }

    // ---------------------------------------------------------------- commands and menus

    private void command(org.bukkit.command.CommandSender s, String[] a) {
        if (a.length == 0) {
            if (s instanceof Player p) playersMenu(p); else help(s);
            return;
        }
        switch (a[0].toLowerCase(Locale.ROOT)) {
            case "help" -> help(s);
            case "list" -> {
                Kind k = a.length > 1 ? Kind.find(a[1]) : null;
                if (k == null) {
                    Msg.send(s, "<gold><bold>Jace Trolls</bold> <gray>(" + trolls.size() + " trolls). /trolls list <category> [page]");
                    for (Kind x : Kind.values())
                        Msg.raw(s, "<dark_gray>- " + x.color + x.nice + " <gray>(" + count(x) + "): <white>/trolls list " + x.word);
                    return;
                }
                List<String> ids = trolls.values().stream().filter(t -> t.kind() == k).map(Troll::id).toList();
                int pages = Math.max(1, (ids.size() + 59) / 60);
                int page = 1;
                try { if (a.length > 2) page = Math.max(1, Math.min(pages, Integer.parseInt(a[2]))); } catch (NumberFormatException ignored) {}
                List<String> show = ids.subList((page - 1) * 60, Math.min(ids.size(), page * 60));
                Msg.raw(s, k.color + "<bold>" + k.nice + "</bold> <gray>(" + ids.size() + ", page " + page + "/" + pages + "): <white>" + String.join(", ", show));
            }
            case "protection" -> {
                if (!(s instanceof Player p)) return;
                if (a.length < 2) { Msg.send(p, "<gray>Troll protection is <white>" + (protectionOff(p) ? "off" : "on") + "</white>. /trolls protection on|off"); return; }
                boolean off = a[1].equalsIgnoreCase("off");
                Settings.set(p, "troll_protection", off ? "off" : "on");
                Msg.ok(p, off ? "Troll protection is <white>off</white>: anyone with /trolls can troll you now." : "Troll protection is <white>on</white>: only higher ranks can troll you.");
            }
            case "stop", "undo" -> {
                if (a.length > 1 && a[1].equalsIgnoreCase("all")) {
                    for (Player o : Bukkit.getOnlinePlayers()) stopAll(o);
                    botTrolls.stopAll();
                    Msg.ok(s, "Stopped every troll on everyone and put everything back.");
                    return;
                }
                Player t = a.length > 1 ? Bukkit.getPlayerExact(a[1]) : (s instanceof Player p ? p : null);
                if (t == null && a.length > 1) {
                    com.jace.worlds.Bots.Bot b = com.jace.worlds.Bots.find(s, a[1]);
                    if (b != null) { botTrolls.stop(b); Msg.ok(s, "Stopped every troll on the bot <white>" + b.name() + "</white>."); return; }
                }
                if (t == null) { Msg.error(s, "Who? /trolls stop <player>"); return; }
                stopAll(t);
                Msg.ok(s, "Stopped every troll on <white>" + t.getName() + "</white> and put everything back.");
            }
            default -> {
                Player t = Bukkit.getPlayerExact(a[0]);
                if (t == null) {
                    com.jace.worlds.Bots.Bot b = com.jace.worlds.Bots.find(s, a[0]);
                    if (b != null) {
                        if (a.length < 2) { Msg.send(s, "<gold>Trolls for bots: <white>" + String.join(", ", botTrolls.all.keySet()) + "</white> <gray>(/trolls " + b.name() + " <troll>)"); return; }
                        botTrolls.troll(s, b, a[1].toLowerCase(Locale.ROOT));
                        return;
                    }
                }
                if (t == null) { Msg.error(s, a[0] + " isn't online."); return; }
                if (a.length < 2) { if (s instanceof Player p) trollMenu(p, t, null); else Msg.error(s, "/trolls <player> <troll>"); return; }
                String id = a[1].toLowerCase(Locale.ROOT);
                Troll tr = id.equals("random") ? new ArrayList<>(trolls.values()).get(ThreadLocalRandom.current().nextInt(trolls.size())) : trolls.get(id);
                if (tr == null) { Msg.error(s, "No troll called " + a[1] + ". /trolls list"); return; }
                troll(s, t, tr);
            }
        }
    }

    private void help(org.bukkit.command.CommandSender s) {
        Msg.send(s, "<gold><bold>Jace Trolls</bold> <gray>(" + trolls.size() + " trolls)");
        for (String l : List.of("/trolls - pick a player and a troll", "/trolls <player> <troll|random> - troll them", "/trolls <bot> <troll> - troll a game bot", "/smite <player|bot> - lightning", "/trolls stop <player|all> - undo everything",
                "/trolls list [category] - every troll", "/trolls protection on|off - off lets anyone troll you"))
            Msg.raw(s, "<dark_gray>- <white>" + l.replace(" - ", "</white> <gray>"));
    }

    void troll(org.bukkit.command.CommandSender by, Player t, Troll tr) {
        if (!mayTroll(by, t)) {
            if (by instanceof Player bp && !bp.hasPermission("jacetrolls.full")) Msg.error(by, t.getName() + " has troll protection on. You can only troll people who turned it off.");
            else Msg.error(by, t.getName() + " is a higher (or the same) rank. They can turn on trolling with /trolls protection off.");
            return;
        }
        try {
            tr.run().accept(of(t), t);
            Msg.ok(by, "Trolled <white>" + t.getName() + "</white> with <white>" + tr.name() + "</white>. <gray>(/trolls stop " + t.getName() + " undoes it)");
            getLogger().info(by.getName() + " trolled " + t.getName() + " with " + tr.id());
        } catch (Exception e) {
            Msg.error(by, "That troll didn't work: " + e.getMessage());
            getLogger().warning("Troll " + tr.id() + " failed: " + e);
        }
    }

    void stopAll(Player t) {
        Active a = active.remove(t.getUniqueId());
        if (a != null) a.stop();
        restoreAttributes(t);
        keepOnDeath.remove(t.getUniqueId());
        removeTagged(t);
        clearTrollEffects(t);
        t.resetTitle();
        t.resetPlayerTime();
        t.resetPlayerWeather();
    }

    /** Custom layout for picking a player: one row each (5 max), protection button at the bottom. */
    public static com.jace.core.Screen playersScreen(List<String> names, List<Boolean> ok, boolean protectionOff) {
        com.jace.core.Screen sc = com.jace.core.Screen.of(5).header("Trolls - Pick a player");
        for (int r = 0; r < names.size(); r++)
            sc.slots(r, 1, 8, names.get(r) + (ok.get(r) ? "" : " (protected)"), ok.get(r) ? com.jace.core.Screen.Look.NORMAL : com.jace.core.Screen.Look.OFF);
        sc.lowerBar(5, 0, 8, "Your troll protection: " + (protectionOff ? "Off" : "On"), com.jace.core.Screen.Look.ACTIVE);
        return sc.footer(5, "Right-click: untroll");
    }

    /**
     * Custom layout for the trolls: category tiles on the left (two columns), the trolls on the right
     * (35 a page), and Random, Stop all, page arrows and Back along the bottom.
     */
    public static com.jace.core.Screen trollScreen(String target, int kind, String kindName, int page, int pages) {
        var L = com.jace.core.Screen.Look.NORMAL;
        com.jace.core.Screen sc = com.jace.core.Screen.of(6).header("Troll " + target + " - " + kindName + (pages > 1 ? " " + (page + 1) + "/" + pages : ""));
        for (int i = 0; i < Kind.values().length; i++) sc.tile(i / 2, i % 2, i == kind ? com.jace.core.Screen.Look.ACTIVE : L);
        sc.tile(5, 0, L);   // Random
        sc.tile(5, 1, L);   // Stop all
        if (pages > 1) { sc.tile(5, 3, L); sc.tile(5, 5, L); }
        sc.slots(5, 7, 8, "Back", L);
        return sc.footer(6, "Hover for details");
    }

    int count(Kind k) { return (int) trolls.values().stream().filter(x -> x.kind() == k).count(); }

    private void playersMenu(Player p) {
        List<Player> online = new ArrayList<>(Bukkit.getOnlinePlayers());
        if (Menu.fancy(p) && online.size() <= 5) {
            List<String> names = new ArrayList<>();
            List<Boolean> oks = new ArrayList<>();
            for (Player t : online) { names.add(t.getName()); oks.add(mayTroll(p, t)); }
            Menu m = new Menu(5, playersScreen(names, oks, protectionOff(p)));
            for (int r = 0; r < online.size(); r++) {
                Player t = online.get(r);
                boolean ok = oks.get(r);
                ItemStack head = Menu.item(Material.PLAYER_HEAD, (ok ? "<green>" : "<red>") + t.getName(),
                        ok ? "<gray>Click to pick a troll" : "<gray>Higher rank, protected",
                        active.containsKey(t.getUniqueId()) ? "<yellow>Right-click: stop all trolls" : "");
                head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(t); });
                m.area(r * 9, Menu.rect(r, 0, r, 8), head, c -> {
                    if (c.isRightClick()) { stopAll(t); Msg.ok(p, "Stopped trolls on " + t.getName() + "."); playersMenu(p); return; }
                    if (ok) trollMenu(p, t, null); else Msg.error(p, t.getName() + " is protected.");
                });
            }
            m.lower(0, 8, c -> { Settings.set(p, "troll_protection", protectionOff(p) ? "on" : "off"); playersMenu(p); });
            m.open(p);
            return;
        }
        Menu m = new Menu(6, "<dark_gray>Trolls · Pick a player");
        int i = 0;
        for (Player t : Bukkit.getOnlinePlayers()) {
            if (i >= 45) break;
            boolean ok = mayTroll(p, t);
            ItemStack head = Menu.item(Material.PLAYER_HEAD, (ok ? "<green>" : "<red>") + t.getName(),
                    ok ? "<gray>Click to pick a troll" : "<gray>Higher rank, protected",
                    active.containsKey(t.getUniqueId()) ? "<yellow>Right-click: stop all trolls" : "");
            head.editMeta(meta -> { if (meta instanceof SkullMeta sm) sm.setOwningPlayer(t); });
            m.button(i++, head, c -> {
                if (c.isRightClick()) { stopAll(t); Msg.ok(p, "Stopped trolls on " + t.getName() + "."); playersMenu(p); return; }
                if (ok) trollMenu(p, t, null); else Msg.error(p, t.getName() + " is protected.");
            });
        }
        m.button(49, Menu.item(protectionOff(p) ? Material.RED_DYE : Material.LIME_DYE, "<white>Your troll protection: " + (protectionOff(p) ? "<red>Off" : "<green>On"),
                "<gray>Click to switch"), c -> { Settings.set(p, "troll_protection", protectionOff(p) ? "on" : "off"); playersMenu(p); });
        m.open(p);
    }

    private void trollMenu(Player p, Player t, Kind kind) { trollMenu(p, t, kind, 0); }

    private void trollMenu(Player p, Player t, Kind kind, int page) {
        Kind show = kind == null ? Kind.MOVE : kind;
        List<Troll> list = trolls.values().stream().filter(x -> x.kind() == show).toList();
        boolean fancy = Menu.fancy(p);
        int per = fancy ? 35 : 36;
        int pages = Math.max(1, (list.size() + per - 1) / per);
        int pg = Math.max(0, Math.min(page, pages - 1));
        List<Troll> here = list.subList(pg * per, Math.min(list.size(), (pg + 1) * per));
        java.util.function.Consumer<Troll> run = tr -> {
            if (!t.isOnline()) { Msg.error(p, t.getName() + " left."); p.closeInventory(); return; }
            troll(p, t, tr);
        };
        Runnable random = () -> {
            List<Troll> l = new ArrayList<>(trolls.values());
            troll(p, t, l.get(ThreadLocalRandom.current().nextInt(l.size())));
        };
        ItemStack randomItem = Menu.item(Material.ENDER_EYE, "<light_purple><bold>Random troll", "<gray>Any of the " + trolls.size() + " trolls");
        ItemStack stopItem = Menu.item(Material.MILK_BUCKET, "<white><bold>Stop all", "<gray>Undo every troll on " + t.getName());
        ItemStack prevItem = Menu.item(Material.SPECTRAL_ARROW, "<white>Previous page", "<gray>Page " + pg + " of " + pages);
        ItemStack nextItem = Menu.item(Material.SPECTRAL_ARROW, "<white>Next page", "<gray>Page " + (pg + 2) + " of " + pages);
        if (fancy) {
            Menu m = new Menu(6, trollScreen(t.getName(), show.ordinal(), show.nice, pg, pages));
            for (Kind k : Kind.values()) {
                int slot = (k.ordinal() / 2) * 9 + k.ordinal() % 2;
                m.button(slot, Menu.item(k.icon, k.color + "<bold>" + k.nice, "<gray>" + count(k) + " trolls"), c -> trollMenu(p, t, k, 0));
            }
            for (int i = 0; i < here.size(); i++) {
                Troll tr = here.get(i);
                m.button((i / 7) * 9 + 2 + i % 7, Menu.item(tr.icon(), show.color + tr.name(), "<gray>" + tr.about(), "", "<yellow>Click to troll " + t.getName()), c -> run.accept(tr));
            }
            m.button(45, randomItem, c -> random.run());
            m.button(46, stopItem, c -> { stopAll(t); Msg.ok(p, "Stopped."); });
            if (pages > 1) {
                m.button(48, prevItem, c -> trollMenu(p, t, show, pg == 0 ? pages - 1 : pg - 1));
                m.button(50, nextItem, c -> trollMenu(p, t, show, pg + 1 >= pages ? 0 : pg + 1));
            }
            m.area(-1, Menu.rect(5, 7, 5, 8), Menu.item(Material.ARROW, "<gray>Back"), c -> playersMenu(p));
            m.open(p);
            return;
        }
        Menu m = new Menu(6, "<dark_gray>Troll " + t.getName() + " · " + show.nice + (pages > 1 ? " " + (pg + 1) + "/" + pages : ""));
        for (Kind k : Kind.values())
            m.button(k.ordinal(), Menu.item(k == show ? Material.LIME_STAINED_GLASS_PANE : k.icon, k.color + "<bold>" + k.nice,
                    "<gray>" + count(k) + " trolls"), c -> trollMenu(p, t, k, 0));
        for (int i = 0; i < here.size(); i++) {
            Troll tr = here.get(i);
            m.button(9 + i, Menu.item(tr.icon(), show.color + tr.name(), "<gray>" + tr.about(), "", "<yellow>Click to troll " + t.getName()), c -> run.accept(tr));
        }
        m.button(45, Menu.item(Material.ARROW, "<gray>Back"), c -> playersMenu(p));
        if (pages > 1) {
            m.button(47, prevItem, c -> trollMenu(p, t, show, pg == 0 ? pages - 1 : pg - 1));
            m.button(51, nextItem, c -> trollMenu(p, t, show, pg + 1 >= pages ? 0 : pg + 1));
        }
        m.button(49, randomItem, c -> random.run());
        m.button(53, stopItem, c -> { stopAll(t); Msg.ok(p, "Stopped."); });
        m.open(p);
    }

    // ---------------------------------------------------------------- listeners the trolls use

    @EventHandler(priority = EventPriority.MONITOR)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        // Leftovers from the old version, or from a server crash in the middle of a troll.
        repairAttributes(p);
        removeTagged(p);
        Bukkit.getScheduler().runTaskLater(this, () -> {
            if (p.isOnline()) Msg.raw(p, "<dark_gray>[<light_purple>Trolls</light_purple>]</dark_gray> <gray>Heads up: staff may troll you for fun! Nothing you own is ever lost.");
        }, 60L);
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent e) {
        stopAll(e.getPlayer());   // items come back before they leave
    }

    @EventHandler(ignoreCancelled = true)
    public void onFall(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p)) return;
        Long until = safeFall.get(p.getUniqueId());
        if (until != null && until > System.currentTimeMillis() && e.getCause() == EntityDamageEvent.DamageCause.FALL) e.setCancelled(true);
        if (flagged(p, "nodamage")) e.setCancelled(true);
    }

    @EventHandler
    public void onDeath(PlayerDeathEvent e) {
        e.getDrops().removeIf(it -> it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key));
        Long until = keepOnDeath.remove(e.getEntity().getUniqueId());
        if (until == null || until < System.currentTimeMillis()) return;
        e.setKeepInventory(true);
        e.getDrops().clear();
        e.setKeepLevel(true);
        e.setDroppedExp(0);
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        Active a = active.get(p.getUniqueId());
        if (a != null && a.has("freeze") && e.hasChangedPosition()) {
            // Their speed and jump are 0, so they can't walk away. Only snap them back when something
            // else moved them (knockback, water, flying), and at most every half second: snapping back
            // on every step makes their game send a flood of packets and get kicked for it.
            if (a.anchor == null || !a.anchor.getWorld().equals(e.getTo().getWorld())) a.anchor = e.getFrom().clone();
            int now = Bukkit.getCurrentTick();
            if (e.getTo().distanceSquared(a.anchor) > 1.0 && now - a.lastSnap >= 10) {
                a.lastSnap = now;
                Location to = a.anchor.clone();
                to.setYaw(e.getTo().getYaw());
                to.setPitch(e.getTo().getPitch());
                e.setTo(to);
            }
        } else if (flagged(p, "reverse") && e.hasChangedPosition() && p.isOnGround()) {
            Vector d = e.getTo().toVector().subtract(e.getFrom().toVector()).setY(0);
            if (d.lengthSquared() > 0.001) p.setVelocity(d.multiply(-2.5).setY(0.05));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHeld(PlayerItemHeldEvent e) {
        if (flagged(e.getPlayer(), "sticky")) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDropTroll(PlayerDropItemEvent e) {
        ItemStack it = e.getItemDrop().getItemStack();
        if (it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key)) e.getItemDrop().remove();
    }

    // ---- troll items (fake diamonds, junk, Excalibur, the pumpkin) never leave the player, so they always go away

    boolean tagged(ItemStack it) { return it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key); }

    @EventHandler(ignoreCancelled = true)
    public void onPlaceTroll(BlockPlaceEvent e) {
        if (tagged(e.getItemInHand())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onClickTroll(InventoryClickEvent e) {
        if (e.getView().getTopInventory().getType() == InventoryType.CRAFTING) return;   // their own inventory
        ItemStack hot = e.getHotbarButton() >= 0 ? e.getWhoClicked().getInventory().getItem(e.getHotbarButton()) : null;
        if (tagged(e.getCurrentItem()) || tagged(e.getCursor()) || tagged(hot)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDragTroll(InventoryDragEvent e) {
        if (e.getView().getTopInventory().getType() != InventoryType.CRAFTING && tagged(e.getOldCursor())) e.setCancelled(true);
    }

    @EventHandler
    public void onCraftTroll(PrepareItemCraftEvent e) {
        for (ItemStack it : e.getInventory().getMatrix()) if (tagged(it)) { e.getInventory().setResult(null); return; }
    }

    @EventHandler(ignoreCancelled = true)
    public void onGiveTroll(PlayerInteractEntityEvent e) {
        if (tagged(e.getPlayer().getInventory().getItem(e.getHand()))) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onStandTroll(PlayerArmorStandManipulateEvent e) {
        if (tagged(e.getPlayerItem())) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        if (flagged(e.getPlayer(), "weak")) {
            e.setCancelled(true);
            e.getPlayer().sendActionBar(Msg.parse("<gray>Your hands feel too weak..."));
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onLand(EntityChangeBlockEvent e) {
        if (e.getEntity() instanceof FallingBlock && e.getEntity().getPersistentDataContainer().has(key)) {
            e.setCancelled(true);
            e.getEntity().remove();
        }
    }

    // ---- troll mobs never hurt anyone, never burn, never drop anything

    @EventHandler(ignoreCancelled = true)
    public void onTrollHit(org.bukkit.event.entity.EntityDamageByEntityEvent e) {
        Entity d = e.getDamager();
        if (d instanceof org.bukkit.entity.Projectile pr && pr.getShooter() instanceof Entity sh) d = sh;
        if (isTroll(d, key)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrollBurn(org.bukkit.event.entity.EntityCombustEvent e) {
        if (isTroll(e.getEntity(), key)) e.setCancelled(true);
    }

    @EventHandler(ignoreCancelled = true)
    public void onTrollTarget(org.bukkit.event.entity.EntityTargetEvent e) {
        if (isTroll(e.getEntity(), key)) e.setCancelled(true);
    }

    @EventHandler
    public void onTrollDeath(org.bukkit.event.entity.EntityDeathEvent e) {
        if (isTroll(e.getEntity(), key)) { e.getDrops().clear(); e.setDroppedExp(0); }
    }

    @EventHandler(ignoreCancelled = true)
    public void onBoom(EntityExplodeEvent e) {
        if (e.getEntity().getPersistentDataContainer().has(key)) e.blockList().clear();
    }

    @EventHandler(priority = EventPriority.HIGHEST, ignoreCancelled = true)
    public void onChat(AsyncChatEvent e) {
        Player p = e.getPlayer();
        if (flagged(p, "scramble")) {
            String s = PlainTextComponentSerializer.plainText().serialize(e.message());
            List<String> words = new ArrayList<>();
            for (String w : s.split(" ")) {
                List<Character> c = new ArrayList<>();
                for (char ch : w.toCharArray()) c.add(ch);
                Collections.shuffle(c);
                StringBuilder b = new StringBuilder();
                for (char ch : c) b.append(ch);
                words.add(b.toString());
            }
            e.message(Component.text(String.join(" ", words)));
        } else if (flagged(p, "uwu")) {
            String s = PlainTextComponentSerializer.plainText().serialize(e.message())
                    .replace("r", "w").replace("l", "w").replace("R", "W").replace("L", "W").replace("th", "d");
            e.message(Component.text(s + " uwu"));
        } else if (flagged(p, "caps")) {
            e.message(Component.text(PlainTextComponentSerializer.plainText().serialize(e.message()).toUpperCase(Locale.ROOT) + "!!!"));
        }
    }

    // ---------------------------------------------------------------- helpers for the trolls

    /** A player's normal value for the attributes the trolls change. */
    static final Map<Attribute, Double> NORMAL = new HashMap<>();
    /** Values only a troll sets. A player stuck on one of these gets fixed when they join or on /trolls stop. */
    static final Map<Attribute, double[]> TROLL_VALUES = new HashMap<>();
    static {
        NORMAL.put(Attribute.SCALE, 1.0);
        NORMAL.put(Attribute.GRAVITY, 0.08);
        NORMAL.put(Attribute.JUMP_STRENGTH, 0.41999998688697815);
        NORMAL.put(Attribute.MOVEMENT_SPEED, 0.10000000149011612);
        // The extra values are the size, gravity, jump and speed trolls in TrollPacks.
        TROLL_VALUES.put(Attribute.SCALE, new double[]{0.25, 3.0, 0.15, 0.4, 0.6, 1.35, 1.7, 2.2, 4.5});
        TROLL_VALUES.put(Attribute.GRAVITY, new double[]{0.012, 0.25, 0.005, 0.03, 0.15});
        TROLL_VALUES.put(Attribute.JUMP_STRENGTH, new double[]{0, 1.6, 0.15, 0.9, 2.4});
        TROLL_VALUES.put(Attribute.MOVEMENT_SPEED, new double[]{0, 0.05, 0.6, 0.02, 0.2, 0.35});
    }

    static boolean trollValue(Attribute at, double v) {
        double[] vals = TROLL_VALUES.get(at);
        if (vals != null) for (double x : vals) if (Math.abs(x - v) < 1e-6) return true;
        return false;
    }

    /**
     * Changes an attribute for a while. The real value is remembered by the first troll only, and it's
     * put back when the last troll on that attribute ends. (Before, a second troll remembered the first
     * troll's value as "normal" and put it back at the end, so people stayed tiny, slow or floaty.)
     */
    static void attr(Active a, Player p, Attribute at, double value, long ticks) {
        JaceTrolls pl = a.plugin();
        AttributeInstance i = p.getAttribute(at);
        if (i == null) return;
        double[] real = pl.realAttr.computeIfAbsent(p.getUniqueId(), u -> new HashMap<>())
                .computeIfAbsent(at, x -> new double[]{trollValue(at, i.getBaseValue()) ? NORMAL.getOrDefault(at, i.getBaseValue()) : i.getBaseValue(), 0});
        real[1]++;
        i.setBaseValue(value);
        a.undoAfter(ticks, () -> pl.releaseAttr(p, at));
    }

    void releaseAttr(Player p, Attribute at) {
        Map<Attribute, double[]> m = realAttr.get(p.getUniqueId());
        double[] real = m == null ? null : m.get(at);
        if (real == null) return;
        if (--real[1] > 0) return;   // another troll still uses it
        m.remove(at);
        if (m.isEmpty()) realAttr.remove(p.getUniqueId());
        AttributeInstance j = p.getAttribute(at);
        if (j != null) j.setBaseValue(real[0]);
    }

    /** Puts every attribute a troll changed back to the real value, then fixes anything still on a troll value. */
    void restoreAttributes(Player p) {
        Map<Attribute, double[]> m = realAttr.remove(p.getUniqueId());
        if (m != null) for (Map.Entry<Attribute, double[]> en : m.entrySet()) {
            AttributeInstance j = p.getAttribute(en.getKey());
            if (j != null) j.setBaseValue(en.getValue()[0]);
        }
        repairAttributes(p);
    }

    /** Anyone left on a value only a troll sets (and with no troll running) goes back to normal. */
    void repairAttributes(Player p) {
        if (realAttr.containsKey(p.getUniqueId())) return;
        for (Map.Entry<Attribute, Double> en : NORMAL.entrySet()) {
            AttributeInstance j = p.getAttribute(en.getKey());
            if (j != null && trollValue(en.getKey(), j.getBaseValue())) {
                j.setBaseValue(en.getValue());
                getLogger().info("Put " + p.getName() + "'s " + en.getKey().getKey().getKey() + " back to normal (a troll had left it changed).");
            }
        }
    }

    static final Set<PotionEffectType> TROLL_EFFECTS = Set.of(PotionEffectType.NAUSEA, PotionEffectType.SLOWNESS, PotionEffectType.DARKNESS,
            PotionEffectType.BLINDNESS, PotionEffectType.GLOWING, PotionEffectType.LEVITATION, PotionEffectType.SLOW_FALLING,
            PotionEffectType.MINING_FATIGUE, PotionEffectType.WEAKNESS, PotionEffectType.JUMP_BOOST, PotionEffectType.SPEED,
            PotionEffectType.HASTE, PotionEffectType.NIGHT_VISION, PotionEffectType.INVISIBILITY, PotionEffectType.DOLPHINS_GRACE,
            PotionEffectType.WATER_BREATHING, PotionEffectType.FIRE_RESISTANCE, PotionEffectType.RESISTANCE, PotionEffectType.LUCK,
            PotionEffectType.UNLUCK);

    /** A troll's effect for a while: no icon, no particles, and taken off at the end (a real potion of the same kind is left alone). */
    static void trollEffect(Active a, Player p, PotionEffectType t, int seconds, int level) {
        effect(p, t, seconds, level);
        a.undoAfter(seconds * 20L, () -> {
            PotionEffect now = p.getPotionEffect(t);
            if (now != null && !now.hasIcon() && !now.hasParticles()) p.removePotionEffect(t);
        });
    }

    /** Removes effects a troll gave: those have no icon and no particles, unlike potions and beacons. */
    static void clearTrollEffects(Player p) {
        for (PotionEffect pe : new ArrayList<>(p.getActivePotionEffects()))
            if (TROLL_EFFECTS.contains(pe.getType()) && !pe.hasIcon() && !pe.hasParticles()) p.removePotionEffect(pe.getType());
    }

    static void effect(Player p, PotionEffectType t, int seconds, int level) {
        p.addPotionEffect(new PotionEffect(t, seconds * 20, level, false, false, false));
    }

    /** Takes the whole inventory away for a while; it always comes back. */
    static void hideInventory(Active a, Player p, long ticks) {
        ItemStack[] saved = p.getInventory().getContents().clone();
        for (int i = 0; i < saved.length; i++) if (saved[i] != null) saved[i] = saved[i].clone();
        p.getInventory().clear();
        a.undoAfter(ticks, () -> {
            Player q = Bukkit.getPlayer(a.target);
            Player to = q != null ? q : p;
            // Anything they picked up meanwhile is added on top, nothing is overwritten.
            ItemStack[] now = to.getInventory().getContents();
            to.getInventory().setContents(saved);
            for (ItemStack it : now) if (it != null && !it.getType().isAir()) for (ItemStack left : to.getInventory().addItem(it).values()) to.getWorld().dropItem(to.getLocation(), left);
        });
    }

    /** Client-side fake blocks around the player; nothing in the world changes. */
    static void fakeBlocks(Active a, Player p, List<Location> spots, BlockData data, long ticks) {
        for (Location l : spots) p.sendBlockChange(l, data);
        a.undoAfter(ticks, () -> { if (p.isOnline()) for (Location l : spots) p.sendBlockChange(l, l.getBlock().getBlockData()); });
    }

    ItemStack tagged(ItemStack it, String name) {
        it.editMeta(meta -> {
            meta.displayName(Msg.parse("<!italic>" + name));
            meta.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1);
        });
        return it;
    }

    /** Removes every troll item (fake diamonds and such) from the player. */
    void removeTagged(Player p) {
        PlayerInventory inv = p.getInventory();
        for (int i = 0; i < inv.getSize(); i++) {
            ItemStack it = inv.getItem(i);
            if (it != null && it.hasItemMeta() && it.getItemMeta().getPersistentDataContainer().has(key)) inv.setItem(i, null);
        }
    }

    static Location safeSpot(Location around, int range) {
        ThreadLocalRandom r = ThreadLocalRandom.current();
        for (int tries = 0; tries < 20; tries++) {
            Location l = around.clone().add(r.nextInt(-range, range + 1), 0, r.nextInt(-range, range + 1));
            Block top = l.getWorld().getHighestBlockAt(l);
            if (top.getType().isSolid() && !top.isLiquid() && top.getY() > l.getWorld().getMinHeight()) return top.getLocation().add(0.5, 1, 0.5);
        }
        return around;
    }

    static Title title(String a, String b) { return Title.title(Msg.parse(a), Msg.parse(b)); }

    static List<Material> junk() { return Arrays.asList(Material.DIRT, Material.DEAD_BUSH, Material.ROTTEN_FLESH, Material.POISONOUS_POTATO, Material.STICK); }

    static void particle(Player p, Particle pt, int n) { p.getWorld().spawnParticle(pt, p.getLocation().add(0, 1, 0), n, 0.5, 0.8, 0.5, 0.05); }

    static void sound(Player p, Sound s, float pitch) { p.playSound(p.getLocation(), s, 1f, pitch); }

    static Location behind(Player p, double d) {
        Vector dir = p.getLocation().getDirection().setY(0);
        if (dir.lengthSquared() < 0.01) dir = new Vector(0, 0, 1);
        return p.getLocation().subtract(dir.normalize().multiply(d));
    }

    static List<Location> ring(Location c, int r, int height) {
        List<Location> out = new ArrayList<>();
        for (int x = -r; x <= r; x++) for (int z = -r; z <= r; z++) for (int y = 0; y < height; y++) {
            if (Math.abs(x) == r || Math.abs(z) == r || y == height - 1 && height > 1) out.add(c.getBlock().getLocation().add(x, y, z));
        }
        return out;
    }

    static boolean isTroll(Entity e, NamespacedKey key) { return e.getPersistentDataContainer().has(key); }

    void tnt(Active a, Location l) {
        a.spawn(l, TNTPrimed.class, t -> { t.setFuseTicks(40); t.setYield(0f); t.setIsIncendiary(false); }, 60);
    }

    void dropTagged(Item i) { i.getPersistentDataContainer().set(key, PersistentDataType.BYTE, (byte) 1); }

    EntityType[] cute() { return new EntityType[]{EntityType.CHICKEN, EntityType.PIG, EntityType.RABBIT, EntityType.SHEEP, EntityType.COW}; }
}
