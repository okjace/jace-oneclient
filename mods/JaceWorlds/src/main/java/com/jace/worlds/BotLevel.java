package com.jace.worlds;

/** "Play with bots?" in the game menu: NONE means real players only. */
public enum BotLevel {
    NONE, EASY, NORMAL, HARD;

    public String nice() {
        return this == NONE ? "Real players" : name().charAt(0) + name().substring(1).toLowerCase(java.util.Locale.ROOT);
    }
}
