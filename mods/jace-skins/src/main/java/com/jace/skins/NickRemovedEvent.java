package com.jace.skins;

import org.bukkit.event.Event;
import org.bukkit.event.HandlerList;

import java.util.UUID;

/**
 * Fired when a nickname is taken off (/nick off, by the player or by staff/console). For a nickname that worked
 * like a second account ({@link #isSecondAccount()}), punishments given since {@link #getSince()} belonged to the
 * nickname: other plugins (bans, mutes, warns, jail) can listen and lift theirs. Jace Skins already lifts Jace
 * Core mutes and the server's own (vanilla/Bukkit) bans from that time.
 */
public final class NickRemovedEvent extends Event {
    private static final HandlerList HANDLERS = new HandlerList();
    private final UUID playerId;
    private final String nick;
    private final long since;
    private final boolean secondAccount;

    public NickRemovedEvent(UUID playerId, String nick, long since, boolean secondAccount) {
        this.playerId = playerId;
        this.nick = nick;
        this.since = since;
        this.secondAccount = secondAccount;
    }

    public UUID getPlayerId() { return playerId; }
    public String getNick() { return nick; }
    /** When the nickname was put on, in epoch milliseconds. */
    public long getSince() { return since; }
    /** True for Mod and up: punishments on the nickname should be lifted. False: it only changed the name. */
    public boolean isSecondAccount() { return secondAccount; }

    @Override public HandlerList getHandlers() { return HANDLERS; }
    public static HandlerList getHandlerList() { return HANDLERS; }
}
