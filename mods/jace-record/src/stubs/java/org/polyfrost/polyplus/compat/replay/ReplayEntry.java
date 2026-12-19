package org.polyfrost.polyplus.compat.replay;

import java.nio.file.Path;

import kotlin.jvm.functions.Function0;

/** Compile-time stand-in for Poly+'s replay entry. */
public final class ReplayEntry {
	public ReplayEntry(ReplayProvider provider, Path path, String name, String world, Long durationMillis, long modified,
			long size, Function0<byte[]> iconSource, boolean playable, String warning) {}
	public final Path getPath() { return null; }
}
