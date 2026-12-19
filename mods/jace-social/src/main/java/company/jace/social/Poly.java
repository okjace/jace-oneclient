package company.jace.social;

import java.lang.reflect.Field;
import java.util.List;

/** What this mod uses of Poly+ (2.6.8), by name. */
final class Poly {
	private static final String PKG = "org.polyfrost.polyplus.client.";
	private static final String RESPONSES = PKG + "network.http.responses.";

	private Poly() {}

	static Object parties() {
		return Kt.instance(PKG + "party.PartyRepository");
	}

	static Object voice() {
		return Kt.instance(PKG + "party.PartyVoice");
	}

	/** The party you're in, or null. */
	static Object party() {
		return Kt.value(Kt.call(parties(), "getParty"));
	}

	static String partyId(Object party) {
		return (String) Kt.call(party, "getId");
	}

	/** Party members other than you. */
	static List<?> others(Object party) {
		return (List<?>) Kt.call(parties(), "others", party);
	}

	static String selfId() {
		return (String) Kt.call(parties(), "localId");
	}

	static boolean voiceEnabled() {
		return (Boolean) Kt.call(Kt.type(PKG + "PolyPlusConfig"), "getVoiceEnabled");
	}

	static boolean inVoice() {
		try {
			Field field = Kt.type(PKG + "party.PartyVoice").getDeclaredField("inVoice");
			field.setAccessible(true);
			return field.getBoolean(null);
		} catch (ReflectiveOperationException e) {
			return false;
		}
	}

	/** Makes a party, then runs then (on Poly+'s thread) once it's there. */
	static void createParty(Runnable then) {
		Kt.call(parties(), "create", Kt.fn1(party -> then.run()));
	}

	static void joinVoice() {
		Kt.call(voice(), "join");
	}

	static void invite(String player) {
		Kt.call(parties(), "invite", player);
	}

	static void leaveParty() {
		Kt.call(parties(), "leave");
	}

	/** A Poly+ notice (top right), with up to two buttons. */
	static void notice(String text, String action, Runnable onAction, String other, Runnable onOther) {
		try {
			Object notices = Kt.instance(PKG + "party.PartyNotices");
			Kt.call(notices, "send", text, 12_000f, action, onAction == null ? null : Kt.fn0(onAction),
				other, onOther == null ? null : Kt.fn0(onOther));
		} catch (RuntimeException e) {
			JaceSocial.LOG.info("[Jace Social] {}", text);
		}
	}

	// -- Poly+'s friend and chat shapes

	static Object friend(String player, boolean online, String since) {
		Class<?> type = Kt.type(RESPONSES + "Friend");
		Object kind = Kt.enumValue(RESPONSES + "RelationshipKind", "Friend");
		Object status = Kt.enumValue(RESPONSES + "PlayerStatus", online ? "Online" : "Offline");
		try {
			return type.getConstructor(String.class, kind.getClass(), String.class, boolean.class, status.getClass())
				.newInstance(player, kind, since, online, status);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static String friendPlayer(Object friend) {
		return (String) Kt.call(friend, "getPlayer");
	}

	static Object group(int id, boolean direct, String name, List<String> members, Object last, boolean unread) {
		Class<?> type = Kt.type(RESPONSES + "GroupSummary");
		Object kind = Kt.enumValue(RESPONSES + "GroupKind", direct ? "Dm" : "Group");
		Class<?> lastType = Kt.type(RESPONSES + "GroupLastMessage");
		try {
			return type.getConstructor(int.class, kind.getClass(), String.class, List.class, lastType, boolean.class, boolean.class)
				.newInstance(id, kind, name, members, last, unread, false);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static int groupId(Object group) {
		return (Integer) Kt.call(group, "getId");
	}

	@SuppressWarnings("unchecked")
	static List<String> groupMembers(Object group) {
		return (List<String>) Kt.call(group, "getMembers");
	}

	static Object lastMessage(String content, String sender, String sentAt) {
		try {
			return Kt.type(RESPONSES + "GroupLastMessage").getConstructor(String.class, String.class, String.class)
				.newInstance(content, sender, sentAt);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	static Object message(long id, String sender, String content, String sentAt, String editedAt) {
		Class<?> type = Kt.type(RESPONSES + "GroupMessage");
		Class<?> invite = Kt.type(RESPONSES + "GroupMessageSessionInvite");
		try {
			return type.getConstructor(long.class, String.class, String.class, String.class, String.class, invite)
				.newInstance(id, sender, content, sentAt, editedAt, null);
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e);
		}
	}

	/** Teaches Poly+ the names of Jace Social players it may not know. */
	@SuppressWarnings("unchecked")
	static void addNames(java.util.Map<String, String> names) {
		if (names.isEmpty()) {
			return;
		}
		try {
			Class<?> repo = Kt.type(PKG + "social.PlayerNamesRepository");
			Object flow = repo.getMethod("access$get_names$p").invoke(null);
			java.util.Map<String, String> current = (java.util.Map<String, String>) Kt.value(flow);
			java.util.Map<String, String> next = new java.util.HashMap<>(current);
			boolean changed = false;
			for (var entry : names.entrySet()) {
				if (!current.containsKey(entry.getKey()) && entry.getValue() != null && !entry.getValue().isEmpty()) {
					next.put(entry.getKey(), entry.getValue());
					changed = true;
				}
			}
			if (changed) {
				Kt.setValue(flow, next);
			}
		} catch (ReflectiveOperationException | RuntimeException e) {
			JaceSocial.LOG.debug("[Jace Social] couldn't add names: {}", e.toString());
		}
	}
}
