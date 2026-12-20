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

	private static java.lang.reflect.Method iconButton;
	private static boolean callButtonBroken;

	/**
	 * Poly+'s Message button on a friend (IconButton's own arguments, then the friend): a Call
	 * button just like it first, then Message. If drawing Call ever fails, it stops being drawn
	 * and Message carries on alone.
	 */
	public static void iconButtonWithCall(Object icon, Object label, Object onClick, Object modifier, boolean enabled,
			Object style, Object size, boolean b1, boolean b2, Object tooltip, Object placement, long l1, Object source,
			Object shape, long l2, boolean b3, float f1, float f2, Object sound, boolean b4, boolean b5, long l3,
			Object composer, int changed, int changed1, int changed2, int defaults, Object person) {
		Object[] args = {icon, label, onClick, modifier, enabled, style, size, b1, b2, tooltip, placement, l1, source,
			shape, l2, b3, f1, f2, sound, b4, b5, l3, composer, changed, changed1, changed2, defaults};
		try {
			if (iconButton == null) {
				for (java.lang.reflect.Method m : Class.forName("org.polyfrost.design.ui.components.IconButtonKt", true,
						Hooks.class.getClassLoader()).getMethods()) {
					if (m.getName().startsWith("IconButton") && m.getParameterCount() == 27) {
						iconButton = m;
						break;
					}
				}
			}
			if (!callButtonBroken && iconButton != null) {
				String id = (String) Kt.call(person, "getId");
				String name = (String) Kt.call(person, "getName");
				Object[] call = args.clone();
				call[0] = PartyCall.CALL_ICON;
				call[1] = "Call".equals(label) || "Message".equals(label) ? "Call" : label;
				call[2] = Kt.fn0(() -> PartyCall.callFriend(id, name));
				if ("Message".equals(tooltip)) {
					call[9] = "Call " + name;
				}
				// Poly+'s notes on which arguments changed are about Message's: Compose compares ours itself
				call[23] = 0;
				call[24] = 0;
				call[25] = 0;
				iconButton.invoke(null, call);
			}
		} catch (Throwable e) {
			callButtonBroken = true;
			JaceSocial.LOG.warn("[Jace Social] call button: {}", e.toString());
		}
		if (iconButton == null) {
			throw new IllegalStateException("Poly+'s IconButton wasn't found");
		}
		try {
			iconButton.invoke(null, args);
		} catch (java.lang.reflect.InvocationTargetException e) {
			if (e.getCause() instanceof RuntimeException r) throw r;
			if (e.getCause() instanceof Error r) throw r;
			throw new IllegalStateException(e.getCause());
		} catch (ReflectiveOperationException e) {
			throw new IllegalStateException(e.getCause() == null ? e : e.getCause());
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
