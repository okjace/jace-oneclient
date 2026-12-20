package dev.moon.hotwire.api;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/** Stand-in. */
public interface ChangePlan {
	boolean canApply();

	Reason getReason();

	List<String> getLines();

	default List<String> getBlockers() {
		return List.of();
	}

	CompletableFuture<SwitchResult> accept();

	boolean needsReopen();

	boolean canWaitForNextStart();

	CompletableFuture<SwitchResult> acceptAtNextStart();

	void cancel();
}
