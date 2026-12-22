package com.jace.worlds;

/**
 * For games that move players themselves when a map is picked (e.g. Bedwars plays on a fresh copy of the map).
 * Jace Worlds then just calls {@link Game#play} from wherever the player is.
 */
public interface OwnTeleport { }
