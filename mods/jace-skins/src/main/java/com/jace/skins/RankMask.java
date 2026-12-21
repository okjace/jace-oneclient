package com.jace.skins;

import com.jace.core.Hooks;
import com.jace.core.data.PlayerData;
import net.kyori.adventure.text.Component;

import java.util.List;
import java.util.UUID;
import java.util.function.Function;

/**
 * Sits on top of the server's ranks. For someone nicked as a lower rank, the rank everyone sees (chat prefix, name
 * color, tab list, rank name) is that lower rank; what they're allowed to do (weight, homes, permissions) stays theirs.
 */
final class RankMask implements Hooks.Ranks {
    private final Hooks.Ranks inner;
    private final Function<UUID, String> shown;

    RankMask(Hooks.Ranks inner, Function<UUID, String> shown) {
        this.inner = inner;
        this.shown = shown;
    }

    Hooks.Ranks inner() { return inner; }

    private PlayerData look(PlayerData d) {
        String r = d == null ? null : shown.apply(d.id);
        if (r == null) return d;
        PlayerData p = new PlayerData(d.id);
        p.name = d.name;
        p.rank = r;
        return p;
    }

    @Override public Component prefix(PlayerData d) { return inner.prefix(look(d)); }
    @Override public String nameColor(PlayerData d) { return inner.nameColor(look(d)); }
    @Override public String rankName(PlayerData d) { return inner.rankName(look(d)); }
    @Override public int weight(PlayerData d) { return inner.weight(d); }
    @Override public boolean full(PlayerData d) { return inner.full(d); }
    @Override public int maxHomes(PlayerData d) { return inner.maxHomes(d); }
    @Override public List<String> names() { return inner.names(); }
    @Override public boolean has(PlayerData d, String rank) { return inner.has(d, rank); }
    @Override public void changed(org.bukkit.entity.Player p) { inner.changed(p); }
}
