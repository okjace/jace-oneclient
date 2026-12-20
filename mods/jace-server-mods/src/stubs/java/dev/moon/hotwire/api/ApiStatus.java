package dev.moon.hotwire.api;

/** Stand-in (a record in Hotwire). */
public final class ApiStatus {
	public enum State { STARTING, READY, BUSY, UNAVAILABLE }

	public State state() {
		throw new UnsupportedOperationException("stub");
	}

	public String message() {
		throw new UnsupportedOperationException("stub");
	}
}
