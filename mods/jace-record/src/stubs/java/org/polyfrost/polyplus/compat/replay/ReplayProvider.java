package org.polyfrost.polyplus.compat.replay;

import java.util.List;

/** Compile-time stand-in for Poly+'s replay provider (the real one comes with Poly+). */
public interface ReplayProvider {
	String getId();
	String getName();
	boolean getAvailable();
	boolean getInReplay();
	List<ReplayEntry> list();
	void watch(ReplayEntry entry);
	void openFolder();
	void openNativeBrowser();
	RecordingState getRecording();
	boolean getCanStart();
	boolean getCanPause();
	boolean getCanDiscard();
	List<String> getControlKeyPrefixes();
	default String getFinishLabel() { return null; }
	void start();
	void setPaused(boolean paused);
	void finish();
	void discard();
}
