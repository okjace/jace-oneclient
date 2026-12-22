package com.jace.core;

import com.jace.core.data.PlayerData;
import java.util.List;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.HoverEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/**
 * How the Jace plugins talk to each other. Each one fills in its part when it starts
 * (Jace Ranks fills in ranks, Jace Chat the display name, Jace Admin vanish and AFK, Jace Economy money).
 * If a plugin isn't installed, the simple defaults below are used, so every plugin works on its own.
 */
public final class Hooks {
    private Hooks() { }

    /** Rank info. Filled in by Jace Ranks. */
    public interface Ranks {
        /** The prefix shown in chat (the player's shown rank), with a hover listing their other ranks. Empty if none. */
        Component prefix(PlayerData d);
        /** MiniMessage color tag for the player's name, e.g. "<yellow>". */
        String nameColor(PlayerData d);
        /** The shown rank's name, e.g. "vip". */
        String rankName(PlayerData d);
        /** Highest weight of all the player's ranks (staff can only act on people below them). */
        int weight(PlayerData d);
        /** True for the owner / OP ranks: can do everything in the web panel. */
        boolean full(PlayerData d);
        int maxHomes(PlayerData d);
        List<String> names();
        /** Whether their ranks give this permission (works when they're offline). */
        default boolean has(PlayerData d, String permission) { return false; }
        /** Called after a player's rank changed, so chat names refresh. */
        default void changed(Player p) { }
    }

    /** Names in chat. Filled in by Jace Chat. */
    public interface Display {
        Component name(Player p);
        void refresh(Player p);
    }

    /** Vanish and AFK. Filled in by Jace Admin. */
    public interface Staff {
        boolean vanished(Player p);
        boolean hideOnJoin(Player p);
        void active(Player p);
        boolean afk(Player p);
    }

    /** Friends. Filled in by Jace Friends. */
    public interface Friends {
        boolean friends(java.util.UUID a, java.util.UUID b);
        java.util.Set<java.util.UUID> of(java.util.UUID player);
    }

    public static final Friends NO_FRIENDS = new Friends() {
        public boolean friends(java.util.UUID a, java.util.UUID b) { return false; }
        public java.util.Set<java.util.UUID> of(java.util.UUID player) { return java.util.Set.of(); }
    };

    /** Parties. Filled in by Jace Parties. */
    public interface Parties {
        /** Everyone in this player's party (them included), or just them if they aren't in one. */
        java.util.List<java.util.UUID> partyOf(java.util.UUID player);
        boolean leader(java.util.UUID player);
    }

    public static final Parties NO_PARTIES = new Parties() {
        public java.util.List<java.util.UUID> partyOf(java.util.UUID player) { return java.util.List.of(player); }
        public boolean leader(java.util.UUID player) { return false; }
    };

    public interface Money {
        String format(double amount);
    }

    public static final Ranks NO_RANKS = new Ranks() {
        public Component prefix(PlayerData d) { return Component.empty(); }
        public String nameColor(PlayerData d) { return "<white>"; }
        public String rankName(PlayerData d) { return "member"; }
        public int weight(PlayerData d) { return 0; }
        public boolean full(PlayerData d) { return false; }
        public int maxHomes(PlayerData d) { return 3; }
        public List<String> names() { return List.of(); }
    };

    public static final Display PLAIN_NAMES = new Display() {
        public Component name(Player p) {
            PlayerData d = JaceCore.get().data().get(p);
            Component n = Msg.parse(ranks.nameColor(d) + "<n>", Msg.p("n", d.nick != null ? d.nick : p.getName()));
            if (d.nick != null) n = n.hoverEvent(HoverEvent.showText(Component.text("Real name: " + p.getName())));
            return n;
        }
        public void refresh(Player p) {
            Component name = name(p);
            p.displayName(name);
            Component prefix = ranks.prefix(JaceCore.get().data().get(p));
            p.playerListName(prefix.equals(Component.empty()) ? name : prefix.append(Component.space()).append(name));
        }
    };

    public static final Staff NO_STAFF = new Staff() {
        public boolean vanished(Player p) { return false; }
        public boolean hideOnJoin(Player p) { return false; }
        public void active(Player p) { }
        public boolean afk(Player p) { return false; }
    };

    public static final Money PLAIN_MONEY = a -> String.format("$%,.2f", a);

    public static volatile Ranks ranks = NO_RANKS;
    public static volatile Display display = PLAIN_NAMES;
    public static volatile Staff staff = NO_STAFF;
    public static volatile Money money = PLAIN_MONEY;
    public static volatile Friends friends = NO_FRIENDS;
    public static volatile Parties parties = NO_PARTIES;

    /** Weight of whoever runs a command (the console is above everyone). */
    public static int weight(CommandSender s) {
        return s instanceof Player p ? ranks.weight(JaceCore.get().data().get(p)) : Integer.MAX_VALUE;
    }

    /**
     * Whether staff may act on another player: only on people with a lower rank (the console may do anything,
     * and anyone may act on themselves). Tells the sender why not.
     */
    public static boolean outranks(CommandSender s, Player target) {
        if (!(s instanceof Player p) || p.getUniqueId().equals(target.getUniqueId())) return true;
        if (weight(s) > ranks.weight(JaceCore.get().data().get(target))) return true;
        Msg.error(s, "You can only do that to players with a lower rank than yours.");
        return false;
    }

    /** Same as {@link #outranks(CommandSender, Player)} for someone who may be offline. */
    public static boolean outranks(CommandSender s, PlayerData target) {
        if (!(s instanceof Player p) || p.getUniqueId().equals(target.id)) return true;
        if (weight(s) > ranks.weight(target)) return true;
        Msg.error(s, "You can only do that to players with a lower rank than yours.");
        return false;
    }

    public static Component name(Player p) {
        return display.name(p);
    }
}
