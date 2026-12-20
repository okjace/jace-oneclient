package dev.moon.hotwire.api;

import java.nio.file.Path;

/** Stand-in (a record in Hotwire). */
public final class ChangeRequest {
	public ChangeRequest() {}

	public ChangeRequest jar(Path jar) {
		throw new UnsupportedOperationException("stub");
	}

	public ChangeRequest tag(String tag) {
		throw new UnsupportedOperationException("stub");
	}
}
