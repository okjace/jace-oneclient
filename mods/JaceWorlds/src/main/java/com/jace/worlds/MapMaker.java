package com.jace.worlds;

import com.jace.core.Msg;
import io.papermc.paper.event.player.AsyncChatEvent;
import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.block.Action;
import org.bukkit.event.block.BlockBreakEvent;
import org.bukkit.event.block.BlockPlaceEvent;
import org.bukkit.event.entity.EntityDamageEvent;
import org.bukkit.event.entity.FoodLevelChangeEvent;
import org.bukkit.event.player.PlayerDropItemEvent;
import org.bukkit.event.player.PlayerInteractEvent;
import org.bukkit.event.player.PlayerMoveEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.persistence.PersistentDataType;

/** Building maps (creative, with the game's setup tools) and playing them. Also handles "type it in chat" questions. */
final class MapMaker implements Listener {
    enum Mode { EDIT, PLAY }
    record Session(String map, Mode mode) { }

    private final JaceWorlds plugin;
    private final Map<UUID, Session> sessions = new HashMap<>();
    private final Map<UUID, Consumer<String>> prompts = new HashMap<>();
    /** Players trying out the map they were building: where to put them back when the try-out ends. */
    private record TryOut(String map, Location back) { }
    private final Map<UUID, TryOut> tryOuts = new HashMap<>();
    /** WorldEdit permissions given to players while they build a map. */
    private final Map<UUID, org.bukkit.permissions.PermissionAttachment> worldEdit = new HashMap<>();

    /** WorldEdit commands for building, given to everyone in the Map Maker (nothing that touches files or other worlds). */
    private static final java.util.List<String> WE_PERMS = java.util.List.of(
            "worldedit.selection.*", "worldedit.wand", "worldedit.wand.toggle", "worldedit.region.*", "worldedit.clipboard.*",
            "worldedit.history.*", "worldedit.generation.*", "worldedit.navigation.*", "worldedit.brush.*", "worldedit.tool.*",
            "worldedit.superpickaxe", "worldedit.superpickaxe.area", "worldedit.superpickaxe.recursive", "worldedit.fill", "worldedit.fill.recursive",
            "worldedit.drain", "worldedit.fixwater", "worldedit.fixlava", "worldedit.removeabove", "worldedit.removebelow", "worldedit.removenear",
            "worldedit.replacenear", "worldedit.snow", "worldedit.thaw", "worldedit.green", "worldedit.extinguish", "worldedit.butcher",
            "worldedit.biome.*", "worldedit.help", "worldedit.calc", "worldedit.global-mask", "worldedit.global-transform",
            "worldedit.chunkinfo", "worldedit.listchunks", "worldedit.analysis.*", "worldedit.light.*");
    /** Never for regular builders: these reach outside the map (other worlds, files, the server). */
    private static final java.util.Set<String> WE_BLOCKED = java.util.Set.of(
            "world", "/world", "schematic", "/schematic", "schem", "/schem", "cs", "/cs", "craftscript", "/craftscript", ".s", "/.s",
            "we", "/we", "worldedit", "/worldedit", "regen", "/regen", "searchitem", "/searchitem", "//l", "lrbuild", "/lrbuild");

    private void giveWorldEdit(Player p) {
        if (!plugin.getConfig().getBoolean("maps.worldedit-for-builders", true) || !Bukkit.getPluginManager().isPluginEnabled("WorldEdit")) return;
        if (worldEdit.containsKey(p.getUniqueId())) return;
        var att = p.addAttachment(plugin);
        for (String perm : WE_PERMS) att.setPermission(perm, true);
        worldEdit.put(p.getUniqueId(), att);
        p.updateCommands();
        Msg.raw(p, "<gray>You can use <white>WorldEdit</white> here (//wand, //set, //copy, //paste...). It only works on this map.");
    }

    private void takeWorldEdit(Player p) {
        var att = worldEdit.remove(p.getUniqueId());
        if (att == null) return;
        try { p.removeAttachment(att); } catch (IllegalArgumentException ignore) { }
        p.updateCommands();
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onWorldEditCommand(org.bukkit.event.player.PlayerCommandPreprocessEvent e) {
        Player p = e.getPlayer();
        if (!worldEdit.containsKey(p.getUniqueId()) || p.hasPermission("jaceworlds.admin")) return;
        String label = e.getMessage().substring(1).split(" ", 2)[0].toLowerCase(java.util.Locale.ROOT);
        if (label.startsWith("worldedit:")) label = label.substring("worldedit:".length());
        if (WE_BLOCKED.contains(label)) {
            e.setCancelled(true);
            Msg.error(p, "That WorldEdit command isn't available in the Map Maker.");
            return;
        }
        // WorldEdit only on the map you're building.
        GameMap m = editing(p);
        if (m == null || !p.getWorld().getName().equals(m.worldName)) {
            if (label.startsWith("/") || label.equals("sel") || label.equals("wand")) { e.setCancelled(true); Msg.error(p, "WorldEdit only works on the map you're building."); }
        }
    }

    @EventHandler
    public void onQuitWorldEdit(org.bukkit.event.player.PlayerQuitEvent e) {
        tryOuts.remove(e.getPlayer().getUniqueId());
        worldEdit.remove(e.getPlayer().getUniqueId());
    }

    MapMaker(JaceWorlds plugin) {
        this.plugin = plugin;
    }

    boolean inSession(Player p) {
        return sessions.containsKey(p.getUniqueId());
    }

    Session session(Player p) {
        return sessions.get(p.getUniqueId());
    }

    /** The map the player is building right now, or null. */
    GameMap editing(Player p) {
        Session s = sessions.get(p.getUniqueId());
        return s != null && s.mode == Mode.EDIT ? plugin.maps().get(s.map) : null;
    }

    // ---------------------------------------------------------------- start / stop

    void edit(Player p, GameMap map) {
        edit(p, map, null);
    }

    /** Starts building; at = where to put them (null = the map spawn). */
    void edit(Player p, GameMap map, Location at) {
        tryOuts.remove(p.getUniqueId());
        if (!map.canEdit(p)) {
            Msg.error(p, "Only the map's maker and their builders can build it.");
            return;
        }
        Game game = plugin.game(map.game);
        end(p);
        World w = map.world();
        if (w == null) { Msg.error(p, "Couldn't load that map."); return; }
        Location to = at != null && at.getWorld() != null && at.getWorld().equals(w) ? at : map.spawn();
        plugin.send(p, to).thenAccept(ok -> {
            if (!ok) return;
            sessions.put(p.getUniqueId(), new Session(map.id, Mode.EDIT));
            try {
                plugin.inventories().load(p, "mapmaker");
            } catch (IllegalStateException damaged) {
                Inventories.clear(p);
            }
            p.setGameMode(GameMode.CREATIVE);
            p.getInventory().setItem(8, plugin.maker().settingsItem());
            if (game != null) game.startEditing(p, map);
            giveWorldEdit(p);
            Msg.send(p, "<green>Building <white><n></white>. <gray>Use the <aqua>Map Settings</aqua> star (slot 9) to publish, set the spawn, add builders or leave."
                    + " <gray>Sneak + right-click the star (or <white>/tryout</white>) to try your map out.", Msg.p("n", map.name));
        });
    }

    void play(Player p, GameMap map) {
        play(p, map, null, BotLevel.NONE);
    }

    /** Plays a map; mode and bots come from the game menu (null / NONE when played some other way). */
    void play(Player p, GameMap map, PlayMode mode, BotLevel bots) {
        Game game = plugin.game(map.game);
        if (game == null) { Msg.error(p, "That game isn't installed right now."); return; }
        if (!map.canPlay(p)) { Msg.error(p, map.published ? "That map isn't shared with you." : "That map isn't published."); return; }
        end(p);
        map.played();
        if (game instanceof OwnTeleport) {
            if (mode == null && bots == BotLevel.NONE) game.play(p, map); else game.play(p, map, mode, bots);
            bringParty(p, game, map);
            return;
        }
        if (map.world() == null) { Msg.error(p, "Couldn't load that map."); return; }
        plugin.send(p, map.spawn()).thenAccept(ok -> {
            if (!ok) return;
            sessions.put(p.getUniqueId(), new Session(map.id, Mode.PLAY));
            Inventories.clear(p);
            p.setGameMode(GameMode.ADVENTURE);
            if (mode == null && bots == BotLevel.NONE) game.play(p, map); else game.play(p, map, mode, bots);
            bringParty(p, game, map);
        });
    }

    /**
     * A party leader joined a game: party members in the lobby follow them into the same round (a moment later,
     * once the leader is in). Members somewhere else (Survival, another game) get a [Join them] button instead.
     */
    void bringParty(Player leader, Game game, GameMap map) {
        if (!com.jace.core.Hooks.parties.leader(leader.getUniqueId())) return;
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (!leader.isOnline()) return;
            for (UUID id : com.jace.core.Hooks.parties.partyOf(leader.getUniqueId())) {
                Player m = Bukkit.getPlayer(id);
                if (m == null || m.equals(leader) || m.getWorld().equals(leader.getWorld())) continue;
                boolean inLobby = plugin.place(m.getWorld()).equals("lobby");
                if (inLobby) {
                    Msg.send(m, "<light_purple>Following your party leader <white><n></white> into <white><g></white>...",
                            Msg.p("n", leader.getName()), Msg.p("g", game.name()));
                    end(m);
                    if (!game.joinWith(m, leader)) Msg.error(m, "Couldn't join their game (it's full or already started).");
                } else {
                    m.sendMessage(Msg.parse("<light_purple>Your party leader <white>" + leader.getName() + "</white> joined <white>" + game.name()
                            + "</white>. <green><bold>[Join them]").clickEvent(net.kyori.adventure.text.event.ClickEvent.runCommand("/follow")));
                }
            }
        }, 50L);
    }

    /** /follow: join the round your party leader (or a party member) is in. */
    void follow(Player p) {
        for (UUID id : com.jace.core.Hooks.parties.partyOf(p.getUniqueId())) {
            Player other = Bukkit.getPlayer(id);
            if (other == null || other.equals(p)) continue;
            String place = plugin.place(other.getWorld());
            Game g = plugin.game(place);
            if (g == null) continue;
            end(p);
            if (g.joinWith(p, other)) return;
        }
        Msg.error(p, "Nobody in your party is in a game you can join right now.");
    }

    /**
     * Try it out: play your own map (the game decides how, e.g. against Easy bots). Beating it unlocks publishing.
     * If you were building it, you're put back where you were building when the try-out ends (or with /map back).
     */
    void test(Player p, GameMap map) {
        Game game = plugin.game(map.game);
        if (game == null) { Msg.error(p, "That game isn't installed right now."); return; }
        GameMap building = editing(p);
        Location back = building != null && building.id.equals(map.id) ? p.getLocation() : null;
        end(p);
        if (back != null) tryOuts.put(p.getUniqueId(), new TryOut(map.id, back));
        Msg.send(p, "<green><bold>Trying out</bold> <white>" + map.name + "</white><gray>. " + (map.cleared ? "" : "<white>" + game.beatHow() + "</white> to be able to publish it. ")
                + (back != null ? "When the round ends you'll come back here to keep building (or type <white>/map back</white>)." : ""));
        if (game instanceof OwnTeleport) { game.test(p, map); return; }
        if (map.world() == null) { Msg.error(p, "Couldn't load that map."); return; }
        plugin.send(p, map.spawn()).thenAccept(ok -> {
            if (!ok) return;
            sessions.put(p.getUniqueId(), new Session(map.id, Mode.PLAY));
            Inventories.clear(p);
            p.setGameMode(GameMode.ADVENTURE);
            game.test(p, map);
        });
    }

    /** A try-out ended (the game sent them to the lobby, or /map back): back to building where they were. */
    boolean backFromTryOut(Player p) {
        TryOut t = tryOuts.remove(p.getUniqueId());
        if (t == null) return false;
        GameMap m = plugin.maps().get(t.map());
        if (m == null || !m.canEdit(p)) return false;
        edit(p, m, t.back());
        return true;
    }

    boolean tryingOut(Player p) {
        return tryOuts.containsKey(p.getUniqueId());
    }

    /** Stops editing or playing (keeps the builder's creative inventory for next time). */
    void end(Player p) {
        Session s = sessions.remove(p.getUniqueId());
        prompts.remove(p.getUniqueId());
        takeWorldEdit(p);
        if (s == null) return;
        GameMap map = plugin.maps().get(s.map);
        Game game = map == null ? null : plugin.game(map.game);
        if (game != null) game.leave(p);    // first, so the game can take its setup tools back
        if (s.mode == Mode.EDIT) {
            plugin.inventories().save(p, "mapmaker", null);
            Inventories.clear(p);
        }
    }

    /** Leaving a map's world ends the session there. */
    void leftWorld(Player p, World from) {
        Session s = sessions.get(p.getUniqueId());
        if (s == null) return;
        GameMap map = plugin.maps().get(s.map);
        if (map == null || from.getName().equals(map.worldName)) end(p);
    }

    // ---------------------------------------------------------------- map settings star

    ItemStack settingsItem() {
        ItemStack it = Menu.item(Material.NETHER_STAR, "<aqua><bold>Map Settings</bold></aqua> <gray>(right-click)",
                "<gray>Publish, spawn point, name,", "<gray>builders, or go back to the lobby.", "", "<green>Sneak + right-click: try it out!");
        it.editMeta(m -> m.getPersistentDataContainer().set(plugin.lobby().itemKey, PersistentDataType.STRING, "map-settings"));
        return it;
    }

    @EventHandler(priority = EventPriority.LOW)
    public void onUse(PlayerInteractEvent e) {
        if (e.getAction() == Action.PHYSICAL) return;
        if (!"map-settings".equals(plugin.lobby().idOf(e.getItem()))) return;
        e.setCancelled(true);
        GameMap map = editing(e.getPlayer());
        if (map == null) return;
        if (e.getPlayer().isSneaking()) test(e.getPlayer(), map);
        else Menus.settings(e.getPlayer(), map);
    }

    @EventHandler(ignoreCancelled = true)
    public void onDrop(PlayerDropItemEvent e) {
        if ("map-settings".equals(plugin.lobby().idOf(e.getItemDrop().getItemStack()))) e.setCancelled(true);
    }

    // ---------------------------------------------------------------- map worlds: visitors can't change anything

    private boolean visitor(Player p) {
        return plugin.isGameWorld(p.getWorld()) && p.getWorld().getName().startsWith(Maps.PREFIX) && !inSession(p)
                && !(p.hasPermission("jaceworlds.admin") && p.getGameMode() == GameMode.CREATIVE);
    }

    private boolean building(Player p) {
        GameMap m = editing(p);
        return m != null && p.getWorld().getName().equals(m.worldName);
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onBreak(BlockBreakEvent e) {
        Player p = e.getPlayer();
        if (!p.getWorld().getName().startsWith(Maps.PREFIX)) return;
        Session s = session(p);
        if (s != null && s.mode == Mode.PLAY) return;   // the game decides
        if (!building(p) && visitor(p)) { e.setCancelled(true); return; }
        GameMap m = editing(p);
        if (m != null && building(p)) m.changed();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onPlace(BlockPlaceEvent e) {
        Player p = e.getPlayer();
        if (!p.getWorld().getName().startsWith(Maps.PREFIX)) return;
        Session s = session(p);
        if (s != null && s.mode == Mode.PLAY) return;
        if (!building(p) && visitor(p)) { e.setCancelled(true); return; }
        GameMap m = editing(p);
        if (m != null && building(p)) m.changed();
    }

    @EventHandler(priority = EventPriority.LOW, ignoreCancelled = true)
    public void onDamage(EntityDamageEvent e) {
        if (!(e.getEntity() instanceof Player p) || !p.getWorld().getName().startsWith(Maps.PREFIX)) return;
        Session s = session(p);
        if (s != null && s.mode == Mode.PLAY) return;
        e.setCancelled(true);
        if (e.getCause() == EntityDamageEvent.DamageCause.VOID) {
            GameMap m = plugin.maps().byWorld(p.getWorld());
            if (m != null) p.teleportAsync(m.spawn());
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onHunger(FoodLevelChangeEvent e) {
        if (e.getEntity() instanceof Player p && p.getWorld().getName().startsWith(Maps.PREFIX)) {
            Session s = session(p);
            if (s == null || s.mode == Mode.EDIT) e.setCancelled(true);
        }
    }

    @EventHandler(ignoreCancelled = true)
    public void onMove(PlayerMoveEvent e) {
        Player p = e.getPlayer();
        if (e.getTo().getY() > -70 || !p.getWorld().getName().startsWith(Maps.PREFIX)) return;
        Session s = session(p);
        if (s != null && s.mode == Mode.PLAY) return;
        GameMap m = plugin.maps().byWorld(p.getWorld());
        if (m != null) p.teleportAsync(m.spawn());
    }

    // ---------------------------------------------------------------- "type it in chat"

    void ask(Player p, String question, Consumer<String> answer) {
        p.closeInventory();
        prompts.put(p.getUniqueId(), answer);
        Msg.send(p, question + " <gray>(type it in chat, or <white>cancel</white>)");
        UUID id = p.getUniqueId();
        Bukkit.getScheduler().runTaskLater(plugin, () -> {
            if (prompts.remove(id, answer)) {
                Player pl = Bukkit.getPlayer(id);
                if (pl != null) Msg.error(pl, "Ran out of time. Try again.");
            }
        }, 20L * 90);
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onChat(AsyncChatEvent e) {
        Consumer<String> answer = prompts.remove(e.getPlayer().getUniqueId());
        if (answer == null) return;
        e.setCancelled(true);
        String text = PlainTextComponentSerializer.plainText().serialize(e.message()).trim();
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (text.equalsIgnoreCase("cancel")) Msg.send(e.getPlayer(), "<gray>Cancelled.");
            else answer.accept(text);
        });
    }
}
