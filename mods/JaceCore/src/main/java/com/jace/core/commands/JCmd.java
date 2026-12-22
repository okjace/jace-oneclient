package com.jace.core.commands;

import com.jace.core.JaceCore;
import com.jace.core.Msg;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;

/** A Jace Core command. Built with a small fluent style: JCmd.of("name").perm(...).run(...). */
public final class JCmd extends Command {
    private BiConsumer<CommandSender, String[]> action = (s, a) -> { };
    private BiFunction<CommandSender, String[], List<String>> completer;
    private boolean playerOnly;
    private int minArgs;

    private JCmd(String name) {
        super(name);
    }

    public static JCmd of(String name, String description) {
        JCmd c = new JCmd(name);
        c.setDescription(description);
        c.setPermission("jacecore." + name);
        return c;
    }

    public JCmd aliases(String... aliases) {
        setAliases(Arrays.asList(aliases));
        return this;
    }

    public JCmd perm(String perm) {
        setPermission(perm);
        return this;
    }

    public JCmd usage(String usage) {
        setUsage(usage);
        return this;
    }

    public JCmd players() {
        playerOnly = true;
        return this;
    }

    public JCmd min(int args) {
        minArgs = args;
        return this;
    }

    public JCmd run(BiConsumer<CommandSender, String[]> action) {
        this.action = action;
        return this;
    }

    public JCmd complete(BiFunction<CommandSender, String[], List<String>> completer) {
        this.completer = completer;
        return this;
    }

    @Override
    public boolean execute(CommandSender sender, String label, String[] args) {
        if (getPermission() != null && !sender.hasPermission(getPermission())) {
            Msg.error(sender, "You don't have permission to do that.");
            return true;
        }
        if (playerOnly && !(sender instanceof Player)) {
            sender.sendMessage("Only players can use /" + getName() + ".");
            return true;
        }
        if (args.length < minArgs) {
            Msg.send(sender, "<gray>Usage: <white><usage>", Msg.p("usage", getUsage()));
            return true;
        }
        try {
            action.accept(sender, args);
        } catch (RuntimeException e) {
            Msg.error(sender, "Something went wrong. Check the server log.");
            JaceCore.get().getLogger().log(java.util.logging.Level.WARNING, "Error in /" + getName(), e);
        }
        return true;
    }

    @Override
    public List<String> tabComplete(CommandSender sender, String alias, String[] args) {
        if (getPermission() != null && !sender.hasPermission(getPermission())) return List.of();
        if (completer != null) {
            List<String> options = completer.apply(sender, args);
            if (options != null) return filter(options, args[args.length - 1]);
        }
        return filter(onlineNames(sender), args[args.length - 1]);
    }

    public static List<String> onlineNames(CommandSender viewer) {
        List<String> names = new ArrayList<>();
        for (Player p : Bukkit.getOnlinePlayers()) {
            if (viewer instanceof Player v && !v.canSee(p)) continue;
            names.add(p.getName());
        }
        return names;
    }

    public static List<String> filter(List<String> options, String start) {
        String s = start.toLowerCase();
        return options.stream().filter(o -> o.toLowerCase().startsWith(s)).toList();
    }
}
