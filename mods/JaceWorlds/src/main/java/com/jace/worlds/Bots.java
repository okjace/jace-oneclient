package com.jace.worlds;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.CopyOnWriteArrayList;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.attribute.Attribute;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Entity;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.util.Vector;

/**
 * Every game bot on the server (Bedwars, Skywars, Duels...), so staff commands work on them like on players:
 * /gamemode, /tp, /kill, /effect, /smite and /trolls. Games add their bots here and take them away when they go.
 */
public final class Bots {
    private Bots() {}

    /** One bot, as a game shows it to commands. */
    public interface Bot {
        /** Its name without colors, like "PixelPanda". */
        String name();

        /** The entity that moves, fights and takes damage (null while it's dead or between lives). */
        LivingEntity body();

        /** The game it's playing, for messages ("Bedwars"). */
        default String game() { return "a game"; }

        /** What players see (its skin), which can differ from the body. */
        default Entity looks() { return body(); }

        /** Also true for its look-alike (the skin players see). */
        default boolean is(Entity e) { return e != null && e.equals(body()); }

        default GameMode gameMode() { return GameMode.SURVIVAL; }

        /** Changes how it plays. False if the bot can't do that mode. */
        default boolean gameMode(GameMode mode) { return false; }

        /** Moves it (only inside its own game world). */
        default void teleport(Location to) { if (body() != null) body().teleport(to); }

        /** Shoves it (trolls, explosions...): it stops walking for a moment so the shove isn't undone. */
        default void push(Vector v) { if (body() != null) body().setVelocity(v); }

        /** It stands still and does nothing for a while. */
        default void freeze(int ticks) {}

        default void kill() { if (body() != null) body().setHealth(0); }

        default void heal() {
            LivingEntity b = body();
            if (b == null) return;
            var max = b.getAttribute(Attribute.MAX_HEALTH);
            b.setHealth(max == null ? 20 : max.getValue());
            b.setFireTicks(0);
        }
    }

    private static final List<Bot> bots = new CopyOnWriteArrayList<>();

    public static void add(Bot b) { if (!bots.contains(b)) bots.add(b); }

    public static void remove(Bot b) { bots.remove(b); }

    /** Bots that are alive right now. */
    public static List<Bot> all() {
        List<Bot> out = new ArrayList<>();
        for (Bot b : bots) if (alive(b)) out.add(b);
        return out;
    }

    static boolean alive(Bot b) {
        LivingEntity e = b.body();
        return e != null && e.isValid() && !e.isDead();
    }

    /** The bot an entity belongs to (its body or its skin), or null. */
    public static Bot of(Entity e) {
        if (e == null) return null;
        for (Bot b : bots) if (alive(b) && b.is(e)) return b;
        return null;
    }

    /**
     * A living bot by name (no colors, any case). If two games have a bot with the same name, the one nearest
     * to whoever asked wins (in their world first).
     */
    public static Bot find(CommandSender by, String name) {
        if (name == null) return null;
        String n = name.toLowerCase(Locale.ROOT);
        Bot best = null;
        double bestD = Double.MAX_VALUE;
        Location from = by instanceof Player p ? p.getLocation() : null;
        for (Bot b : all()) {
            if (!b.name().toLowerCase(Locale.ROOT).equals(n)) continue;
            Location at = b.body().getLocation();
            double d = from == null ? 0 : !from.getWorld().equals(at.getWorld()) ? 1e12 : from.distanceSquared(at);
            if (d < bestD) { bestD = d; best = b; }
        }
        return best;
    }

    /** Names of living bots, for tab completion. */
    public static List<String> names() {
        List<String> out = new ArrayList<>();
        for (Bot b : all()) if (!out.contains(b.name())) out.add(b.name());
        return out;
    }
}
