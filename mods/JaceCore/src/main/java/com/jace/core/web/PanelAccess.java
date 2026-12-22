package com.jace.core.web;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;

/**
 * Who can use the web panel and which tabs they see (panel-access.yml). Only the owner changes this, on the Admins tab.
 *
 *   admin-defaults: the tabs players with jacepanel.admin get, unless they have their own list.
 *   admins: one entry per player the owner set up by hand:
 *     access: false blocks them from the panel even if their rank allows it
 *     tabs: their own list of tabs (left out = they use admin-defaults)
 */
final class PanelAccess {
    /** One player the owner set up by hand. tabs == null means "use the admin defaults". */
    record Entry(String name, boolean access, Set<String> tabs) { }

    private final File file;
    private Set<String> defaults;          // null = not set yet (all tabs except Console and Plugins)
    private final Map<UUID, Entry> players = new LinkedHashMap<>();

    PanelAccess(File file) {
        this.file = file;
        load();
    }

    synchronized void load() {
        YamlConfiguration y = YamlConfiguration.loadConfiguration(file);
        defaults = y.contains("admin-defaults") ? new LinkedHashSet<>(y.getStringList("admin-defaults")) : null;
        players.clear();
        ConfigurationSection a = y.getConfigurationSection("admins");
        if (a != null) for (String k : a.getKeys(false)) {
            ConfigurationSection e = a.getConfigurationSection(k);
            if (e == null) continue;
            try {
                players.put(UUID.fromString(k), new Entry(e.getString("name", "?"), e.getBoolean("access", true),
                        e.contains("tabs") ? new LinkedHashSet<>(e.getStringList("tabs")) : null));
            } catch (IllegalArgumentException ignore) { }
        }
    }

    private synchronized void save() {
        YamlConfiguration y = new YamlConfiguration();
        y.options().setHeader(List.of(
                "Who can use the Jace web panel and which tabs they see. Easiest to change on the panel's Admins tab (owner only).",
                "admin-defaults: tabs that players with jacepanel.admin can open.",
                "admins: players set up one by one. access: false = blocked. tabs: their own list (left out = admin-defaults)."));
        if (defaults != null) y.set("admin-defaults", new ArrayList<>(defaults));
        players.forEach((id, e) -> {
            String base = "admins." + id + ".";
            y.set(base + "name", e.name());
            y.set(base + "access", e.access());
            if (e.tabs() != null) y.set(base + "tabs", new ArrayList<>(e.tabs()));
        });
        try {
            file.getParentFile().mkdirs();
            y.save(file);
        } catch (IOException e) {
            throw new IllegalStateException("Couldn't save panel-access.yml: " + e.getMessage());
        }
    }

    /** The tabs admins get by default. Before the owner picks, that's every tab except Console and Plugins. */
    synchronized Set<String> defaults(List<String> allTabs) {
        if (defaults != null) return Set.copyOf(defaults);
        Set<String> d = new LinkedHashSet<>(allTabs);
        d.remove(WebEditor.CONSOLE_TAB);
        d.remove("loader");
        return d;
    }

    synchronized boolean defaultsSet() {
        return defaults != null;
    }

    synchronized void setDefaults(Set<String> tabs) {
        defaults = new LinkedHashSet<>(tabs);
        save();
    }

    synchronized Entry get(UUID id) {
        return id == null ? null : players.get(id);
    }

    synchronized Map<UUID, Entry> all() {
        return new LinkedHashMap<>(players);
    }

    synchronized void set(UUID id, Entry e) {
        if (e == null) players.remove(id); else players.put(id, e);
        save();
    }
}
