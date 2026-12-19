package org.polyfrost.oneconfig.api.hud.v1;

/** Compile-time stand-in for OneConfig 1.12's HUD wrapper (the real one comes with OneConfig). */
public interface OneConfigHudWrapper {
	String getId();
	void setId(String id);
	String getName();
	void setName(String name);
	default String getModId() { return null; }
	float getX();
	void setX(float x);
	float getY();
	void setY(float y);
	float getScale();
	void setScale(float scale);
	float getScaledWidth();
	void setScaledWidth(float width);
	float getScaledHeight();
	void setScaledHeight(float height);
	default boolean getHidden() { return false; }
	default void setHidden(boolean hidden) {}
	default boolean getSupportsScale() { return true; }
	default void save() {}
	default void register() {}
}
