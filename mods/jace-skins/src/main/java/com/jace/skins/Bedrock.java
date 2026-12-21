package com.jace.skins;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.geysermc.cumulus.form.CustomForm;
import org.geysermc.cumulus.form.SimpleForm;
import org.geysermc.floodgate.api.FloodgateApi;

import java.util.ArrayList;
import java.util.List;

/**
 * Bedrock players can't click chat, so they get Floodgate forms instead. Only loaded when Floodgate is on the server.
 */
final class Bedrock {
    private final JaceSkins plugin;
    private final FloodgateApi api;

    Bedrock(JaceSkins plugin) {
        this.plugin = plugin;
        this.api = FloodgateApi.getInstance();
    }

    boolean is(Player p) {
        return api.isFloodgatePlayer(p.getUniqueId());
    }

    /** Yes / Wear [nick]'s skin / No / Don't ask again. */
    void ask(Player asker, Player subject, String nick, String match) {
        boolean self = asker.equals(subject);
        List<Runnable> actions = new ArrayList<>();
        SimpleForm.Builder f = SimpleForm.builder()
                .title("New skin?")
                .content(self ? "You changed your nickname to " + nick + ". Want a new skin to go with it?"
                        : subject.getName() + "'s nickname is now " + nick + ". Give them a new skin too?");
        f.button("Yes, pick a skin");
        actions.add(() -> askForName(asker, subject, match));
        if (match != null) {
            f.button("Wear " + match + "'s skin");
            actions.add(() -> plugin.change(asker, subject, match));
        }
        f.button("No thanks");
        actions.add(() -> { });
        if (self) {
            f.button("Don't ask me again");
            actions.add(() -> asker.performCommand("skin never"));
        }
        f.validResultHandler(r -> {
            int i = r.clickedButtonId();
            if (i >= 0 && i < actions.size()) sync(asker, actions.get(i));
        });
        api.sendForm(asker.getUniqueId(), f.build());
    }

    /** A text box for the player's name. */
    void askForName(Player p, Player target, String suggestion) {
        CustomForm form = CustomForm.builder()
                .title("Pick a skin")
                .input("Type the name of a Java player (or someone online) whose skin " + (p.equals(target) ? "you want." : target.getName() + " should get."),
                        "Player name", suggestion == null ? "" : suggestion)
                .validResultHandler(r -> {
                    String name = r.asInput(0);
                    if (name != null && !name.isBlank()) sync(p, () -> {
                        if (target.isOnline()) plugin.change(p, target, name.trim());
                    });
                })
                .build();
        api.sendForm(p.getUniqueId(), form);
    }

    /** Form answers come in off the main thread. */
    private void sync(Player p, Runnable r) {
        Bukkit.getScheduler().runTask(plugin, () -> {
            if (p.isOnline()) r.run();
        });
    }
}
