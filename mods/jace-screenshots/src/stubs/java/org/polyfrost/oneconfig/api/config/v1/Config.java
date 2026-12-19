package org.polyfrost.oneconfig.api.config.v1;

/** Stand-in for OneConfig's Config (compile only; the real one comes with OneConfig). */
public abstract class Config {
	public Config(String file, String icon, String title, Category category) {
	}

	protected void onInitialized(Tree tree) {
	}

	protected void addCallback(String property, Runnable callback) {
	}

	public void save() {
	}

	public void preload() {
	}

	public static final class Category {
		public static final Category QOL = null;
		public static final Category UTILITY = null;
		public static final Category OTHER = null;
		public static final Category HUD = null;
	}
}
