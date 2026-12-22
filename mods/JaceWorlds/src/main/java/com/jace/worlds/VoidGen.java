package com.jace.worlds;

import org.bukkit.generator.ChunkGenerator;

/** An empty world: no ground, no caves, nothing. Used for the lobby and for new maps. */
final class VoidGen extends ChunkGenerator {
    @Override public boolean shouldGenerateNoise() { return false; }
    @Override public boolean shouldGenerateSurface() { return false; }
    @Override public boolean shouldGenerateCaves() { return false; }
    @Override public boolean shouldGenerateDecorations() { return false; }
    @Override public boolean shouldGenerateMobs() { return false; }
    @Override public boolean shouldGenerateStructures() { return false; }
}
