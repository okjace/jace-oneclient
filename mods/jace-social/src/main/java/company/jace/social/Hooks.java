package company.jace.social;

/**
 * Where Poly+'s code comes in (JaceSocialMixinPlugin points it here). Everything is guarded:
 * if something here fails, Poly+ carries on as it would have.
 */
public final class Hooks {
	/** "Carry on with Poly+'s own code" */
	public static final Object PASS = new Object();

	private Hooks() {}

	/** The start of a Poly+ method: PASS, or what it returns instead. */
	public static Object head(String key, Object[] args) {
		try {
			return switch (key) {
				case "PartyVoice.join" -> PartyCall.join();
				case "PartyVoice.key" -> PartyCall.key();
				case "PartyRepository.invite" -> PartyCall.invite((String) args[0]);
				case "Capes.decide" -> JaceCapes.decide(args[0], args[2]);
				default -> key.startsWith("Groups.") ? JaceChats.groups(key.substring(7), args) : PASS;
			};
		} catch (Throwable e) {
			JaceSocial.LOG.warn("[Jace Social] {} failed, Poly+ handles it: {}", key, e.toString());
			return PASS;
		}
	}

	/** PartyVoice.leave: a party that was only made for the call goes with it. */
	public static void voiceLeft() {
		try {
			PartyCall.left();
		} catch (Throwable e) {
			JaceSocial.LOG.debug("[Jace Social] after leaving voice: {}", e.toString());
		}
	}

	/** Whether Poly+'s voice controls show their Join voice button (normally: only in a party). */
	public static boolean showJoinVoice(Object party) {
		return party != null || PartyCall.canCallWithoutParty();
	}

	/** FriendsRepository.getFriends: Poly+'s friends, then Jace Social's. */
	public static Object friends(Object polyFriends) {
		try {
			return JaceChats.friends(polyFriends);
		} catch (Throwable e) {
			return polyFriends;
		}
	}

	/** SocialPartsKt.friendMenuItems: Call first, then Poly+'s own (Remove friend, Block). */
	public static Object friendItems(Object items, Object person) {
		try {
			return PartyCall.withCall((java.util.List<?>) items, person);
		} catch (Throwable e) {
			JaceSocial.LOG.debug("[Jace Social] call item: {}", e.toString());
			return items;
		}
	}

	/** GroupsRepository.getGroups: Jace Social's chats, then Poly+'s. */
	public static Object groups(Object polyGroups) {
		try {
			return JaceChats.chats(polyGroups);
		} catch (Throwable e) {
			return polyGroups;
		}
	}
}
