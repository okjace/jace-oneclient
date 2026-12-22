package com.jace.worlds;

import org.bukkit.Material;

/**
 * A way to play a game, picked first in the game menu: e.g. Bedwars "2v2" or "Solo".
 * {@code id} is what the game uses; {@code name}, {@code icon} and {@code description} are shown.
 */
public record PlayMode(String id, String name, Material icon, String description) { }
