package company.jace.social;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.google.gson.JsonObject;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.loader.api.FabricLoader;

/**
 * Jace Social in Poly+: see JaceSocialMixinPlugin for what changes in Poly+. This starts the
 * one background thread that keeps Jace Social's lists current and tells you about calls
 * (Jace Social's calls ring in Jace OneClient, which runs them; you answer here or there).
 */
public final class JaceSocial implements ClientModInitializer {
	static final Logger LOG = LoggerFactory.getLogger("Jace Social");

	private static String lastCallState = "idle";
	/** The last problem told to the player (JaceChats.problem), so each is said once */
	private static String toldProblem = "";
	/** Notices only after the game has had time to show its menus */
	private static final long TELL_AFTER = System.currentTimeMillis() + 20_000;

	@Override
	public void onInitializeClient() {
		if (!FabricLoader.getInstance().isModLoaded("polyplus")) {
			LOG.info("[Jace Social] Poly+ isn't installed: nothing to do");
			return;
		}
		if (!Link.available()) {
			LOG.info("[Jace Social] not started from Jace OneClient: Poly+'s calls work without a party, no Jace Social");
			return;
		}
		Thread thread = new Thread(JaceSocial::run, "Jace Social lists");
		thread.setDaemon(true);
		thread.start();
	}

	private static void run() {
		long nextRefresh = 0;
		long nextChats = 0;
		long nextCall = 0;
		while (true) {
			long now = System.currentTimeMillis();
			try {
				if (now >= nextRefresh) {
					nextRefresh = now + JaceChats.refreshEvery();
					JaceChats.work().execute(JaceChats::refresh);
				}
				if (now >= nextChats) {
					nextChats = now + JaceChats.openChatEvery();
					JaceChats.work().execute(JaceChats::refreshOpenChats);
				}
				if (now >= nextCall) {
					nextCall = now + 2_000;
					JaceChats.work().execute(JaceSocial::checkCall);
				}
				String problem = JaceChats.problem;
				if (problem.isEmpty()) {
					toldProblem = "";
				} else if (now >= TELL_AFTER && !problem.equals(toldProblem)) {
					toldProblem = problem;
					Poly.notice(problem, null, null, null, null);
				}
				JaceChats.tick();
				JaceCapes.tick();
				Thread.sleep(500);
			} catch (InterruptedException e) {
				return;
			} catch (Throwable e) {
				LOG.debug("[Jace Social] {}", e.toString());
			}
		}
	}

	/** Someone calling on Jace Social: a notice with Answer and Decline. */
	private static void checkCall() {
		JsonObject status;
		try {
			status = Link.get("/call");
		} catch (Link.LinkException e) {
			return;
		}
		String state = Link.str(status, "state");
		String name = Link.str(status, "peer_name");
		if (state.equals(lastCallState)) {
			return;
		}
		String was = lastCallState;
		lastCallState = state;
		switch (state) {
			case "ringing" -> Poly.notice((name.isEmpty() ? "Someone" : name) + " is calling you on Jace Social",
				"Answer", () -> JaceChats.work().execute(() -> post("/call/answer")),
				"Decline", () -> JaceChats.work().execute(() -> post("/call/hangup")));
			case "in-call" -> Poly.notice("On a call with " + (name.isEmpty() ? "your friend" : name)
				+ ". /mute, /deafen and /hangup work in chat too", "Mute",
				() -> JaceChats.work().execute(() -> post("/call/mute")), "Hang up",
				() -> JaceChats.work().execute(() -> post("/call/hangup")));
			case "idle" -> {
				if (was.equals("in-call") || was.equals("calling")) {
					Poly.notice("Call ended", null, null, null, null);
				}
			}
			default -> {}
		}
	}

	private static void post(String path) {
		try {
			Link.post(path, null);
		} catch (Link.LinkException e) {
			Poly.notice(e.getMessage(), null, null, null, null);
		}
	}
}
