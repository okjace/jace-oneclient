package org.polyfrost.oneconfig.api.notifications.v1;

/** Compile-time stand-in for OneConfig 1.12's notifications. */
public final class Notifications {
	public static final class Builder {
		public Builder(String title, String text) {}
		public final Builder type(NotificationType type) { return this; }
		public final Builder duration(long millis) { return this; }
		public final Builder onClick(Runnable action) { return this; }
		public final Builder action(String label, Runnable action) { return this; }
		public final Notification send() { return null; }
	}
}
