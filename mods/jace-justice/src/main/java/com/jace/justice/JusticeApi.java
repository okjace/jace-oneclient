package com.jace.justice;

import org.bukkit.entity.Player;

import java.util.UUID;
import java.util.function.Function;

/**
 * For other Jace plugins (like a /nick plugin that makes a nick act as its own account).
 *
 * <p>Jace Justice keeps jails and warns by an id. For an online player that id is
 * {@link #identity(Player)}, which is their own UUID unless another plugin sets a resolver with
 * {@link #setIdentity(Function)}. A nick plugin can return a made-up UUID for each nick: a jail or
 * warn given while nicked then belongs to the nick and lifts when the nick is turned off. Call
 * {@link #refresh(Player)} right after a player's identity changes so they go to or leave the jail.
 *
 * <p>Depend or softdepend on JaceJustice to use it. Main thread only.
 */
public final class JusticeApi {
    private JusticeApi() {}

    private static volatile Function<Player, UUID> resolver;

    /** The id Jace Justice uses for this online player right now. */
    public static UUID identity(Player p) {
        Function<Player, UUID> r = resolver;
        if (r != null) {
            try {
                UUID id = r.apply(p);
                if (id != null) return id;
            } catch (RuntimeException ignored) {
                // a broken resolver falls back to the real account
            }
        }
        return p.getUniqueId();
    }

    /** Set (or with null, clear) the plugin that decides a player's identity. */
    public static void setIdentity(Function<Player, UUID> identity) {
        resolver = identity;
    }

    /**
     * Call after a player's identity changed (nick on or off): sends them to jail or lets them out,
     * and kicks them if the identity they now have is banned. Mutes follow the identity by themselves.
     */
    public static void refresh(Player p) {
        JaceJustice.get().jail().check(p);
        if (p.isOnline()) JaceJustice.get().punish().check(p);
    }

    public static boolean banned(UUID id) {
        return JaceJustice.get().punish().banned(id);
    }

    /** Muted right now (by Jace Justice, or by Jace Core's mute for a real account). */
    public static boolean muted(Player p) {
        return JaceJustice.get().punish().muteOf(identity(p), p.getUniqueId()) != null;
    }

    public static boolean jailed(UUID id) {
        return JaceJustice.get().store().jails.containsKey(id);
    }

    /** Coal still to mine, or 0 when not jailed. Huge amounts read as Integer.MAX_VALUE: see {@link #coalLeftExact(UUID)}. */
    public static int coalLeft(UUID id) {
        java.math.BigInteger left = coalLeftExact(id);
        return left.min(java.math.BigInteger.valueOf(Integer.MAX_VALUE)).intValue();
    }

    /** Coal still to mine, any size, or 0 when not jailed. */
    public static java.math.BigInteger coalLeftExact(UUID id) {
        Store.Jail j = JaceJustice.get().store().jails.get(id);
        return j == null ? java.math.BigInteger.ZERO : j.left();
    }

    public static void jail(UUID id, String name, int coal, String reason, String by) {
        JaceJustice.get().jail().jail(id, name, coal, reason, by);
    }

    public static boolean release(UUID id, String why) {
        return JaceJustice.get().jail().release(id, why);
    }

    public static int warns(UUID id) {
        return JaceJustice.get().store().warnsOf(id).size();
    }
}
