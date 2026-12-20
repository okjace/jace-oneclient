package company.jace.servermods;

import java.nio.file.Path;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

import dev.moon.hotwire.api.ApiStatus;
import dev.moon.hotwire.api.ChangePlan;
import dev.moon.hotwire.api.ChangeRequest;
import dev.moon.hotwire.api.HotwireApi;
import dev.moon.hotwire.api.Reason;
import dev.moon.hotwire.api.SwitchResult;

/**
 * Hotwire's API (dev.moon.hotwire.api.HotwireApi, from Hotwire itself). Only touched when Hotwire
 * is loaded. A jar goes in with planChange(new ChangeRequest().jar(path)): Hotwire says whether it
 * can add it now, needs the world reopened, or only at the next start.
 */
final class HotwireInstall {
	private HotwireInstall() {}

	static CompletableFuture<Install.Outcome> install(Path jar, Supplier<Install.Outcome> withoutHotwire) {
		HotwireApi api = HotwireApi.getInstance();
		ApiStatus status = api.getStatus();
		if (status.state() == ApiStatus.State.STARTING || status.state() == ApiStatus.State.BUSY) {
			return done(Install.Kind.FAILED, "Hotwire is busy. Try again in a moment.");
		}
		if (status.state() == ApiStatus.State.UNAVAILABLE) {
			return done(Install.Kind.FAILED, "Hotwire isn't working this session: " + nice(status.message()));
		}
		// Hotwire wants its own first-time prompt read before any mod adds or switches mods
		if (api.showPrompt()) {
			return done(Install.Kind.HOTWIRE_PROMPT, "Hotwire is asking first. Accept it, then press Install again.");
		}
		return api.planChange(new ChangeRequest().jar(jar).tag("Jace Server Mods")).thenCompose(plan -> {
			// Leaving the server mid-game to add it is worse than waiting for the next start
			if (plan.canApply() && !plan.needsReopen()) return plan.accept().thenApply(HotwireInstall::outcome);
			if (plan.canWaitForNextStart()) {
				return plan.acceptAtNextStart().thenApply(result -> {
					Install.Outcome o = outcome(result);
					return o.kind() == Install.Kind.FAILED ? o : new Install.Outcome(Install.Kind.RESTART, lines(plan));
				});
			}
			if (plan.canApply()) {
				return plan.accept().thenApply(result -> {
					Install.Outcome o = outcome(result);
					return o.kind() == Install.Kind.NOW ? new Install.Outcome(Install.Kind.REJOIN, lines(plan)) : o;
				});
			}
			String why = join(plan.getBlockers());
			if (why.isEmpty()) why = lines(plan);
			plan.cancel();
			if (plan.getReason() == Reason.NEEDS_RESTART) return done(Install.Kind.FAILED, "Hotwire can't add it in a running game: " + why);
			return done(Install.Kind.FAILED, why.isEmpty() ? "Hotwire couldn't add it." : why);
		}).exceptionally(e -> {
			Throwable cause = e.getCause() == null ? e : e.getCause();
			// a Hotwire whose API differs from the one this was built against
			if (cause instanceof LinkageError) {
				JaceServerMods.LOG.warn("Hotwire's API isn't usable ({}); using the mods folder", cause.toString());
				return withoutHotwire.get();
			}
			return new Install.Outcome(Install.Kind.FAILED, "Hotwire couldn't add it: " + nice(cause.getMessage()));
		});
	}

	private static Install.Outcome outcome(SwitchResult result) {
		boolean restart = result.reason() == Reason.NEEDS_RESTART
				|| (result.atNextStart() != null && !result.atNextStart().isEmpty());
		if (result.kind() == SwitchResult.Kind.DONE) {
			return new Install.Outcome(restart ? Install.Kind.RESTART : Install.Kind.NOW, nice(result.message()));
		}
		if (result.kind() == SwitchResult.Kind.NEEDS_REOPEN) {
			return new Install.Outcome(Install.Kind.REJOIN, nice(result.message()));
		}
		if (restart) return new Install.Outcome(Install.Kind.RESTART, nice(result.message()));
		return new Install.Outcome(Install.Kind.FAILED, result.message() == null || result.message().isBlank()
				? "Hotwire couldn't add it." : result.message());
	}

	private static String lines(ChangePlan plan) {
		return join(plan.getLines());
	}

	private static String join(List<String> lines) {
		return lines == null ? "" : String.join(" ", lines).strip();
	}

	private static String nice(String text) {
		return text == null ? "" : text.strip();
	}

	private static CompletableFuture<Install.Outcome> done(Install.Kind kind, String message) {
		return CompletableFuture.completedFuture(new Install.Outcome(kind, message));
	}
}
