package com.jace.core;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.EntityPickupItemEvent;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.player.PlayerJoinEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerTeleportEvent;
import org.bukkit.inventory.ItemStack;

/**
 * While a custom menu screen is open, the player's own items are put away so the bottom half of the screen is just
 * the picture. They're written to disk first (plugins/JaceCore/stash) and always come back: when the menu closes,
 * on quit, teleport, death (dropped or kept like normal), shutdown, or on the next join after a crash.
 */
public final class Stash implements Listener {
    private final JaceCore plugin;
    private final File folder;
    private final Map<UUID, ItemStack[]> stashed = new HashMap<>();

    Stash(JaceCore plugin) {
        this.plugin = plugin;
        this.folder = new File(plugin.getDataFolder(), "stash");
    }

    public static boolean styled(org.bukkit.inventory.Inventory top) {
        return top != null && top.getHolder(false) instanceof Screen.Styled s && s.styled();
    }

    private File file(UUID id) { return new File(folder, id + ".yml"); }

    private void hide(Player p) {
        if (stashed.containsKey(p.getUniqueId())) return;
        ItemStack[] items = p.getInventory().getStorageContents();
        YamlConfiguration y = new YamlConfiguration();
        List<ItemStack> list = new ArrayList<>();
        for (ItemStack it : items) list.add(it);
        y.set("items", list);
        try {
            folder.mkdirs();
            y.save(file(p.getUniqueId()));
        } catch (Exception e) {
            plugin.getLogger().warning("Couldn't save " + p.getName() + "'s items, so they stay visible: " + e.getMessage());
            return;
        }
        stashed.put(p.getUniqueId(), items);
        p.getInventory().setStorageContents(new ItemStack[items.length]);
    }

    /** Gives a player's put-away items back (anything they got meanwhile is kept too). */
    public void restore(Player p) {
        ItemStack[] items = stashed.remove(p.getUniqueId());
        if (items == null) return;
        ItemStack[] now = p.getInventory().getStorageContents();
        p.getInventory().setStorageContents(items);
        for (ItemStack it : now) {
            if (it == null || it.getType().isAir()) continue;
            for (ItemStack left : p.getInventory().addItem(it).values()) p.getWorld().dropItemNaturally(p.getLocation(), left);
        }
        file(p.getUniqueId()).delete();
    }

    public void restoreAll() {
        for (Player p : Bukkit.getOnlinePlayers()) restore(p);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent e) {
        if (e.getPlayer() instanceof Player p && styled(e.getInventory()) && Pack.has(p)) hide(p);
    }

    @EventHandler
    public void onClose(InventoryCloseEvent e) {
        if (!(e.getPlayer() instanceof Player p) || !stashed.containsKey(p.getUniqueId())) return;
        // Next tick: if they went straight into another custom screen, keep the items put away.
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline() && !styled(p.getOpenInventory().getTopInventory())) restore(p);
        });
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onTeleport(PlayerTeleportEvent e) {
        if (stashed.containsKey(e.getPlayer().getUniqueId())) restore(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onQuit(PlayerQuitEvent e) {
        restore(e.getPlayer());
    }

    @EventHandler(priority = EventPriority.LOWEST)
    public void onDeath(PlayerDeathEvent e) {
        Player p = e.getEntity();
        ItemStack[] items = stashed.get(p.getUniqueId());
        if (items == null) return;
        if (e.getKeepInventory()) { restore(p); return; }
        stashed.remove(p.getUniqueId());
        for (ItemStack it : items) if (it != null && !it.getType().isAir()) e.getDrops().add(it);
        file(p.getUniqueId()).delete();
    }

    @EventHandler(ignoreCancelled = true)
    public void onPickup(EntityPickupItemEvent e) {
        if (e.getEntity() instanceof Player p && stashed.containsKey(p.getUniqueId())) e.setCancelled(true);
    }

    /** After a crash: the file is still there, so give the items back. */
    @EventHandler(priority = EventPriority.LOWEST)
    public void onJoin(PlayerJoinEvent e) {
        Player p = e.getPlayer();
        File f = file(p.getUniqueId());
        if (!f.exists()) return;
        List<?> list = YamlConfiguration.loadConfiguration(f).getList("items", List.of());
        ItemStack[] items = new ItemStack[p.getInventory().getStorageContents().length];
        for (int i = 0; i < list.size() && i < items.length; i++) if (list.get(i) instanceof ItemStack it) items[i] = it;
        stashed.put(p.getUniqueId(), items);
        restore(p);
        plugin.getLogger().info("Gave " + p.getName() + " back the items put away during a menu.");
    }
}
