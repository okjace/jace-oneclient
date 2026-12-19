package org.polyfrost.oneconfig.api.hud.v1;

/**
 * Stand-in for OneConfig 1.12's OneConfigHudWrapper (compile only): a HUD element another mod
 * draws itself, which OneConfig's HUD editor moves, resizes and switches off. Its defaults
 * (register() included) come from the real one.
 */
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
	default boolean getPlacementReady() { return true; }
	default boolean getOwnsPlacement() { return false; }
	default void onDragStart() {}
	default void onDragEnd() {}
	default void save() {}
	default void register() {}
}
