package com.jace.worlds;

import com.jace.core.Msg;
import java.util.Locale;
import org.bukkit.Bukkit;
import org.bukkit.GameMode;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.LivingEntity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandPreprocessEvent;
import org.bukkit.event.server.ServerCommandEvent;
import org.bukkit.potion.PotionEffect;
import org.bukkit.potion.PotionEffectType;

/**
 * Lets staff use the usual commands on game bots: /gamemode, /tp, /tphere, /kill, /heal and /effect with a bot's
 * name where a player's name goes. Only when no player online has that name; everything else is left alone.
 */
final class BotCommands implements Listener {

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onCommand(PlayerCommandPreprocessEvent e) {
        if (handle(e.getPlayer(), e.getMessage().substring(1))) e.setCancelled(true);
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = true)
    public void onConsole(ServerCommandEvent e) {
        String c = e.getCommand().startsWith("/") ? e.getCommand().substring(1) : e.getCommand();
        if (handle(e.getSender(), c)) e.setCancelled(true);
    }

    private static boolean may(CommandSender s, String vanilla) {
        return s.hasPermission("minecraft.command." + vanilla) || s.hasPermission("jaceworlds.admin");
    }

    /** A bot by that name, if no online player has it. */
    private static Bots.Bot bot(CommandSender s, String name) {
        if (name == null || Bukkit.getPlayerExact(name) != null) return null;
        return Bots.find(s, name);
    }

    /** True if the command was about a bot and has been done here. */
    boolean handle(CommandSender s, String line) {
        String[] a = line.trim().split("\\s+");
        if (a.length < 2 || Bots.all().isEmpty()) return false;
        String label = a[0].toLowerCase(Locale.ROOT);
        int colon = label.indexOf(':');
        if (colon >= 0) label = label.substring(colon + 1);
        switch (label) {
            case "gamemode", "gm" -> {
                if (a.length < 3) return false;
                Bots.Bot b = bot(s, a[2]);
                if (b == null) return false;
                if (!may(s, "gamemode")) return false;
                GameMode m = mode(a[1]);
                if (m == null) { Msg.error(s, "Which game mode? creative, survival, adventure or spectator."); return true; }
                setMode(s, b, m);
                return true;
            }
            case "gmc", "gms", "gma", "gmsp" -> {
                Bots.Bot b = bot(s, a[1]);
                if (b == null || !may(s, "gamemode")) return false;
                setMode(s, b, switch (label) { case "gmc" -> GameMode.CREATIVE; case "gma" -> GameMode.ADVENTURE; case "gmsp" -> GameMode.SPECTATOR; default -> GameMode.SURVIVAL; });
                return true;
            }
            case "tp", "teleport" -> { return teleport(s, a); }
            case "tphere", "s" -> {
                Bots.Bot b = bot(s, a[1]);
                if (b == null || !(s instanceof Player p) || !may(s, "teleport")) return false;
                moveBot(s, b, p.getLocation());
                return true;
            }
            case "kill" -> {
                Bots.Bot b = bot(s, a[1]);
                if (b == null || !may(s, "kill")) return false;
                b.kill();
                Msg.ok(s, "Killed the bot <white>" + b.name() + "</white>.");
                return true;
            }
            case "heal" -> {
                Bots.Bot b = bot(s, a[1]);
                if (b == null || !(may(s, "effect") || s.hasPermission("jaceadmin.heal"))) return false;
                b.heal();
                Msg.ok(s, "Healed the bot <white>" + b.name() + "</white>.");
                return true;
            }
            case "effect" -> {
                if (a.length < 3) return false;
                Bots.Bot b = bot(s, a[2]);
                if (b == null || !may(s, "effect")) return false;
                LivingEntity body = b.body();
                if (a[1].equalsIgnoreCase("clear")) {
                    for (PotionEffect pe : body.getActivePotionEffects()) body.removePotionEffect(pe.getType());
                    Msg.ok(s, "Cleared the bot <white>" + b.name() + "</white>'s effects.");
                    return true;
                }
                if (!a[1].equalsIgnoreCase("give") || a.length < 4) return false;
                String id = a[3].toLowerCase(Locale.ROOT);
                PotionEffectType t = Registry.EFFECT.get(id.contains(":") ? NamespacedKey.fromString(id) : NamespacedKey.minecraft(id));
                if (t == null) { Msg.error(s, "No effect called " + a[3] + "."); return true; }
                int seconds = 30, amp = 0;
                try {
                    if (a.length > 4) seconds = a[4].equalsIgnoreCase("infinite") ? -1 : Integer.parseInt(a[4]);
                    if (a.length > 5) amp = Integer.parseInt(a[5]);
                } catch (NumberFormatException ex) { Msg.error(s, "Usage: /effect give <bot> <effect> [seconds] [level]"); return true; }
                body.addPotionEffect(new PotionEffect(t, seconds < 0 ? PotionEffect.INFINITE_DURATION : seconds * 20, Math.max(0, amp)));
                Msg.ok(s, "Gave the bot <white>" + b.name() + "</white> " + a[3] + ".");
                return true;
            }
            default -> { return false; }
        }
    }

    private static GameMode mode(String s) {
        return switch (s.toLowerCase(Locale.ROOT)) {
            case "creative", "c", "1" -> GameMode.CREATIVE;
            case "survival", "s", "0" -> GameMode.SURVIVAL;
            case "adventure", "a", "2" -> GameMode.ADVENTURE;
            case "spectator", "sp", "3" -> GameMode.SPECTATOR;
            default -> null;
        };
    }

    private static void setMode(CommandSender s, Bots.Bot b, GameMode m) {
        if (!b.gameMode(m)) { Msg.error(s, "The bot " + b.name() + " can't play in " + m.name().toLowerCase(Locale.ROOT) + " mode."); return; }
        String what = switch (m) {
            case CREATIVE -> "can't be hurt and never runs out of blocks";
            case ADVENTURE -> "can't place or break blocks";
            case SPECTATOR -> "is invisible and sits out (it can't fight or be hit)";
            default -> "plays normally";
        };
        Msg.ok(s, "The bot <white>" + b.name() + "</white> is in " + m.name().toLowerCase(Locale.ROOT) + " mode now: it " + what + ".");
    }

    private static void moveBot(CommandSender s, Bots.Bot b, Location to) {
        if (!to.getWorld().equals(b.body().getWorld())) { Msg.error(s, "Bots stay in their own game. Go into " + b.name() + "'s game first."); return; }
        b.teleport(to);
        Msg.ok(s, "Moved the bot <white>" + b.name() + "</white>.");
    }

    private boolean teleport(CommandSender s, String[] a) {
        if (!may(s, "teleport")) return false;
        Bots.Bot first = bot(s, a[1]);
        if (a.length == 2) {                                   // /tp <bot>: you go to the bot
            if (first == null || !(s instanceof Player p)) return false;
            JaceWorlds.get().send(p, first.body().getLocation());
            Msg.ok(s, "Teleported you to the bot <white>" + first.name() + "</white>.");
            return true;
        }
        if (a.length == 3) {
            Bots.Bot second = bot(s, a[2]);
            if (first != null) {                               // /tp <bot> <player or bot>
                Player p = Bukkit.getPlayerExact(a[2]);
                Location to = p != null ? p.getLocation() : second != null ? second.body().getLocation() : null;
                if (to == null) { Msg.error(s, a[2] + " isn't online."); return true; }
                moveBot(s, first, to);
                return true;
            }
            Player p = Bukkit.getPlayerExact(a[1]);            // /tp <player> <bot>
            if (second == null || p == null) return false;
            JaceWorlds.get().send(p, second.body().getLocation());
            Msg.ok(s, "Teleported <white>" + p.getName() + "</white> to the bot <white>" + second.name() + "</white>.");
            return true;
        }
        if (first != null && a.length >= 5) {                  // /tp <bot> x y z
            try {
                Location here = first.body().getLocation();
                Location to = new Location(here.getWorld(), coord(a[2], here.getX()), coord(a[3], here.getY()), coord(a[4], here.getZ()), here.getYaw(), here.getPitch());
                moveBot(s, first, to);
            } catch (NumberFormatException ex) {
                Msg.error(s, "Usage: /tp <bot> <x> <y> <z>");
            }
            return true;
        }
        return false;
    }

    private static double coord(String s, double from) {
        if (s.startsWith("~")) return from + (s.length() == 1 ? 0 : Double.parseDouble(s.substring(1)));
        return Double.parseDouble(s);
    }
}
