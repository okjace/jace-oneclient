package dev.moon.hotwire.api;

import java.util.concurrent.CompletableFuture;

/** Stand-in for Hotwire's API: only the calls Jace Server Mods makes, with Hotwire's own signatures. */
public interface HotwireApi {
	static HotwireApi getInstance() {
		throw new UnsupportedOperationException("stub");
	}

	ApiStatus getStatus();

	/** Shows Hotwire's opening prompt if the player hasn't accepted it yet (true then). */
	boolean showPrompt();

	CompletableFuture<ChangePlan> planChange(ChangeRequest request);
}
