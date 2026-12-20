package company.jace.social;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

/**
 * Calls for other mods (Jace Social HUD's /call, /hangup, /mute, /deafen, /answer and /decline),
 * found by name, so neither mod needs the other. Each returns what to tell the player, or "" when
 * a Poly+ notice already says it.
 */
public final class Api {
	private Api() {}

	/** Friends by name (uuid -> name): Jace Social's and Poly+'s. */
	private static Map<String, String> friends() {
		Map<String, String> out = new LinkedHashMap<>(JaceChats.jaceFriendNames());
		Map<String, String> names = Poly.names();
		for (Object friend : Poly.polyFriendList()) {
			try {
				String id = JaceChats.norm(Poly.friendPlayer(friend));
				String name = names.get(Poly.friendPlayer(friend));
				if (name == null) {
					for (var entry : names.entrySet()) {
						if (JaceChats.samePlayer(entry.getKey(), id)) {
							name = entry.getValue();
							break;
						}
					}
				}
				if (name != null && !name.isEmpty()) {
					out.putIfAbsent(id, name);
				}
			} catch (RuntimeException e) {
				// a friend Poly+ shapes differently: skip
			}
		}
		return out;
	}

	/** Friends' names, for suggestions. */
	public static List<String> friendNames() {
		List<String> names = new ArrayList<>(friends().values());
		names.sort(String.CASE_INSENSITIVE_ORDER);
		return names;
	}

	/** Calls a friend by name (exact, or the only one starting with it). */
	public static String call(String name) {
		String wanted = name.trim().toLowerCase(Locale.ROOT);
		if (wanted.isEmpty()) {
			return "Who? Type /call and a friend's name";
		}
		String id = null, found = null;
		int starts = 0;
		for (var entry : friends().entrySet()) {
			String lower = entry.getValue().toLowerCase(Locale.ROOT);
			if (lower.equals(wanted)) {
				id = entry.getKey();
				found = entry.getValue();
				starts = 1;
				break;
			}
			if (lower.startsWith(wanted)) {
				starts++;
				id = entry.getKey();
				found = entry.getValue();
			}
		}
		if (starts == 0) {
			return "No friend called " + name.trim() + ". /call works with your Poly+ and Jace Social friends";
		}
		if (starts > 1) {
			return "More than one friend starts with " + name.trim() + ": type more of the name";
		}
		PartyCall.callFriend(id, found);
		return "";
	}

	public static String hangUp() {
		PartyCall.hangUp();
		return "Hung up";
	}

	public static String mute() {
		if (Poly.inVoice()) {
			Kt.call(Poly.voice(), "toggleMute");
			return "";
		}
		launcher("/call/mute");
		return "";
	}

	public static String deafen() {
		if (Poly.inVoice()) {
			Kt.call(Poly.voice(), "toggleDeafen");
			return "";
		}
		launcher("/voice/deafen");
		return "";
	}

	public static String answer() {
		launcher("/call/answer");
		return "";
	}

	public static String decline() {
		launcher("/call/hangup");
		return "";
	}

	private static void launcher(String path) {
		if (!Link.available()) {
			Poly.notice("Calls need the game started from Jace OneClient", null, null, null, null);
			return;
		}
		JaceChats.work().execute(() -> JaceChats.callButton(path));
	}
}
