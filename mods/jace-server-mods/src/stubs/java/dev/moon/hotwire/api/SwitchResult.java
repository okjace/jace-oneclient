package dev.moon.hotwire.api;

import java.util.List;

/** Stand-in (a record in Hotwire). */
public final class SwitchResult {
	public enum Kind { DONE, REFUSED, NEEDS_REOPEN, FAILED }

	public Kind kind() {
		throw new UnsupportedOperationException("stub");
	}

	public Reason reason() {
		throw new UnsupportedOperationException("stub");
	}

	public String message() {
		throw new UnsupportedOperationException("stub");
	}

	public List<String> appliedNow() {
		throw new UnsupportedOperationException("stub");
	}

	public List<String> atNextStart() {
		throw new UnsupportedOperationException("stub");
	}

	public boolean isDone() {
		throw new UnsupportedOperationException("stub");
	}
}
