package company.jace.social.mixin;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.FrameNode;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import org.objectweb.asm.tree.IntInsnNode;
import org.objectweb.asm.tree.JumpInsnNode;
import org.objectweb.asm.tree.LabelNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.spongepowered.asm.mixin.extensibility.IMixinConfigPlugin;
import org.spongepowered.asm.mixin.extensibility.IMixinInfo;

import net.fabricmc.loader.api.FabricLoader;

/**
 * Poly+ is closed Kotlin and Compose, and its method names (and Compose's) are out of Mixin's
 * reach, so the empty mixins in this package only bring its classes here, and this changes
 * them with ASM before they load:
 *
 * <ul>
 * <li><b>Calls without a party</b>: PartyVoice.join and the join/leave voice key make a party
 * first when there is none (Hooks), the voice screen shows its Join voice button without a
 * party, and a party that was only made for a call is left again when the call ends.</li>
 * <li><b>Call on every friend</b>: the menu Poly+ builds for a friend (right click, and the
 * row's own buttons) starts with Call, which needs no party (Hooks.friendItems).</li>
 * <li><b>A Call button on every friend row</b>: next to Poly+'s own Message button, the same
 * kind of icon button (Hooks.iconButtonWithCall).</li>
 * <li><b>Jace Social</b>: the friends and chat lists Poly+'s screens read also hold Jace
 * Social's (from Jace OneClient, see Link), and anything about a Jace Social chat goes to
 * JaceChats instead of Poly+'s servers. Inviting a Jace Social friend to a party calls them
 * through the launcher instead.</li>
 * </ul>
 *
 * Every change is checked against what it expects, so another Poly+ version leaves it alone
 * (and the log says so) rather than breaking the game.
 */
public final class JaceSocialMixinPlugin implements IMixinConfigPlugin {
	private static final String HOOKS = "company/jace/social/Hooks";
	private static final String PARTY_VOICE = "org/polyfrost/polyplus/client/party/PartyVoice";
	private static final String PARTY_REPOSITORY = "org/polyfrost/polyplus/client/party/PartyRepository";
	private static final String LOBBY_PARTY = "org/polyfrost/polyplus/client/gui/lobbyshell/LobbyPartyKt";
	private static final String VOICE_PANE = "org/polyfrost/polyplus/client/gui/gamesocial/VoicePaneKt";
	private static final String FRIENDS = "org/polyfrost/polyplus/client/social/FriendsRepository";
	private static final String GROUPS = "org/polyfrost/polyplus/client/social/GroupsRepository";
	private static final String SOCIAL_PARTS = "org/polyfrost/polyplus/client/gui/lobbysocial/SocialPartsKt";
	private static final String SOCIAL_ROWS = "org/polyfrost/polyplus/client/gui/lobbysocial/SocialRowsKt";
	private static final String OVERVIEW = "org/polyfrost/polyplus/client/gui/gamesocial/OverviewPaneKt";
	private static final String ICON_BUTTON = "org/polyfrost/design/ui/components/IconButtonKt";
	private static final String CAPES = "org/polyfrost/polyplus/client/cosmetics/CapeResolver";
	private static final String VOICE_SETTINGS = "org/polyfrost/polyplus/client/party/PartyVoiceSettings";
	private static final String STATE_FLOW = "kotlinx/coroutines/flow/StateFlow";

	/** GroupsRepository methods that take a chat number first: Jace Social's go to JaceChats */
	private static final String[][] CHAT_METHODS = {
		{"messagesFlow", "(I)Lkotlinx/coroutines/flow/StateFlow;"},
		{"loadMessages", "(ILjava/lang/Long;Ljava/lang/Long;)Lkotlinx/coroutines/Job;"},
		{"sendMessage", "(ILjava/lang/String;Ljava/lang/String;)Lkotlinx/coroutines/Job;"},
		{"editMessage", "(IJLjava/lang/String;)Lkotlinx/coroutines/Job;"},
		{"deleteMessage", "(IJ)Lkotlinx/coroutines/Job;"},
		{"markRead", "(IJLkotlin/jvm/functions/Function1;)V"},
		{"acknowledge", "(ILjava/lang/Long;Ljava/time/Instant;Lkotlin/jvm/functions/Function1;)V"},
		{"conversationShown", "(I)V"},
		{"conversationHidden", "(I)V"},
		{"readingStarted", "(I)V"},
		{"readingStopped", "(I)V"},
		{"addMember", "(ILjava/lang/String;)Lkotlinx/coroutines/Job;"},
		{"removeMember", "(ILjava/lang/String;)Lkotlinx/coroutines/Job;"},
		{"claimSpecialChatGroup", "(I)Lkotlinx/coroutines/Job;"},
		{"newestMessage", "(I)Lorg/polyfrost/polyplus/client/network/http/responses/GroupMessage;"},
		{"openDirectMessage", "(Ljava/lang/String;Lkotlin/jvm/functions/Function1;)Lkotlinx/coroutines/Job;"},
	};

	@Override public void onLoad(String mixinPackage) {}
	@Override public String getRefMapperConfig() { return null; }
	@Override public boolean shouldApplyMixin(String targetClassName, String mixinClassName) {
		return FabricLoader.getInstance().isModLoaded("polyplus");
	}
	@Override public void acceptTargets(Set<String> myTargets, Set<String> otherTargets) {}
	@Override public List<String> getMixins() { return null; }
	@Override public void postApply(String targetClassName, ClassNode targetClass, String mixinClassName, IMixinInfo mixinInfo) {}

	@Override
	public void preApply(String targetClassName, ClassNode target, String mixinClassName, IMixinInfo mixinInfo) {
		try {
			switch (target.name) {
				case PARTY_VOICE -> {
					report("party voice: join", head(target, "join", "()V", "PartyVoice.join"));
					report("party voice: join/leave key", head(target, "onJoinLeaveKey", "()V", "PartyVoice.key"));
					report("party voice: leave", beforeReturns(target, "leave", "()V", "voiceLeft"));
				}
				case PARTY_REPOSITORY -> report("party invites",
					head(target, "invite", "(Ljava/lang/String;)Lkotlinx/coroutines/Job;", "PartyRepository.invite"));
				case LOBBY_PARTY -> report("voice buttons", voiceButtonsWithoutParty(target));
				case VOICE_PANE -> {
					report("voice screen", voicePaneWithoutParty(target));
					report("voice screen text", replaceText(target, "Join a party to use voice",
						"Not in a call: Join voice starts one, no party needed"));
				}
				case FRIENDS -> report("friends list", wrapGetter(target, "getFriends", "friends"));
				case GROUPS -> {
					report("chat list", wrapGetter(target, "getGroups", "groups"));
					int hooked = 0;
					for (String[] method : CHAT_METHODS) {
						hooked += head(target, method[0], method[1], "Groups." + method[0]);
					}
					report("chats", hooked);
				}
				case SOCIAL_PARTS -> report("call on friends", wrapList(target, "friendMenuItems",
					"(Lorg/polyfrost/polyplus/client/gui/lobbysocial/SocialPageState;Lorg/polyfrost/polyplus/client/gui/lobbysocial/SocialPerson;)Ljava/util/List;",
					1, "friendItems"));
				case SOCIAL_ROWS -> report("call button on friend rows", callButtonBeforeMessage(target, "RowActions-XO-JAsU"));
				case OVERVIEW -> report("call button on friends (overview)", callButtonBeforeMessage(target, "FriendCell"));
				case CAPES -> report("capes", head(target, "decide$org_polyfrost_polyplus",
					"(Lorg/polyfrost/polyplus/client/cosmetics/capes/CapeTarget;Lorg/polyfrost/polyplus/client/cosmetics/access/VanillaCapeLookup;Lorg/polyfrost/polyplus/client/cosmetics/capes/CapeCache;)V",
					"Capes.decide"));
				default -> {}
			}
		} catch (RuntimeException e) {
			// a different Poly+: leave it as it is
			System.out.println("[Jace Social] couldn't change " + target.name + ": " + e);
		}
	}

	private static void report(String what, int changed) {
		System.out.println("[Jace Social] " + what + ": " + (changed > 0 ? changed + " hooked" : "not found, left as it is"));
	}

	private static MethodNode method(ClassNode owner, String name, String desc) {
		for (MethodNode method : owner.methods) {
			if (method.name.equals(name) && method.desc.equals(desc)) {
				return method;
			}
		}
		return null;
	}

	/**
	 * At the start of the method: Object r = Hooks.head(key, new Object[] {args...}); unless r is
	 * Hooks.PASS, return r (unboxed or cast to the method's type). Otherwise it goes on as before.
	 */
	private static int head(ClassNode owner, String name, String desc, String key) {
		MethodNode method = method(owner, name, desc);
		if (method == null || method.instructions.size() == 0) {
			return 0;
		}
		boolean isStatic = (method.access & Opcodes.ACC_STATIC) != 0;
		Type[] args = Type.getArgumentTypes(desc);
		Type ret = Type.getReturnType(desc);

		InsnList code = new InsnList();
		code.add(new LdcInsnNode(key));
		code.add(new IntInsnNode(Opcodes.BIPUSH, args.length));
		code.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));
		int slot = isStatic ? 0 : 1;
		for (int i = 0; i < args.length; i++) {
			code.add(new InsnNode(Opcodes.DUP));
			code.add(new IntInsnNode(Opcodes.BIPUSH, i));
			code.add(new VarInsnNode(args[i].getOpcode(Opcodes.ILOAD), slot));
			box(code, args[i]);
			code.add(new InsnNode(Opcodes.AASTORE));
			slot += args[i].getSize();
		}
		code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "head",
			"(Ljava/lang/String;[Ljava/lang/Object;)Ljava/lang/Object;", false));
		code.add(new InsnNode(Opcodes.DUP));
		code.add(new FieldInsnNode(Opcodes.GETSTATIC, HOOKS, "PASS", "Ljava/lang/Object;"));
		LabelNode pass = new LabelNode();
		code.add(new JumpInsnNode(Opcodes.IF_ACMPEQ, pass));
		returnBoxed(code, ret);
		code.add(pass);
		code.add(frame(owner, isStatic, args, new Object[] {"java/lang/Object"}));
		code.add(new InsnNode(Opcodes.POP));
		method.instructions.insert(code);
		method.maxStack = Math.max(method.maxStack, 6);
		return 1;
	}

	/** Hooks.&lt;hook&gt;() just before the method returns. */
	private static int beforeReturns(ClassNode owner, String name, String desc, String hook) {
		MethodNode method = method(owner, name, desc);
		if (method == null) {
			return 0;
		}
		int changed = 0;
		for (AbstractInsnNode insn : method.instructions.toArray()) {
			if (insn.getOpcode() == Opcodes.RETURN) {
				method.instructions.insertBefore(insn, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, hook, "()V", false));
				changed++;
			}
		}
		return changed;
	}

	/** A StateFlow getter returns Hooks.&lt;hook&gt;(what it would have returned) instead. */
	private static int wrapGetter(ClassNode owner, String name, String hook) {
		MethodNode method = method(owner, name, "()L" + STATE_FLOW + ";");
		if (method == null) {
			return 0;
		}
		int changed = 0;
		for (AbstractInsnNode insn : method.instructions.toArray()) {
			if (insn.getOpcode() == Opcodes.ARETURN) {
				InsnList wrap = new InsnList();
				wrap.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, hook, "(Ljava/lang/Object;)Ljava/lang/Object;", false));
				wrap.add(new TypeInsnNode(Opcodes.CHECKCAST, STATE_FLOW));
				method.instructions.insertBefore(insn, wrap);
				changed++;
			}
		}
		return changed;
	}

	/**
	 * A static method returning a List returns Hooks.&lt;hook&gt;(that list, its argument number
	 * arg) instead.
	 */
	private static int wrapList(ClassNode owner, String name, String desc, int arg, String hook) {
		MethodNode method = method(owner, name, desc);
		if (method == null || (method.access & Opcodes.ACC_STATIC) == 0) {
			return 0;
		}
		int changed = 0;
		for (AbstractInsnNode insn : method.instructions.toArray()) {
			if (insn.getOpcode() == Opcodes.ARETURN) {
				InsnList wrap = new InsnList();
				wrap.add(new VarInsnNode(Opcodes.ALOAD, arg));
				wrap.add(new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, hook,
					"(Ljava/lang/Object;Ljava/lang/Object;)Ljava/lang/Object;", false));
				wrap.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/util/List"));
				method.instructions.insertBefore(insn, wrap);
				changed++;
			}
		}
		method.maxStack += 1;
		return changed;
	}

	/**
	 * In a static composable whose second argument is the friend (SocialPerson), its one
	 * IconButton (Poly+'s Message button) becomes Hooks.iconButtonWithCall(the same arguments,
	 * the friend), which draws a Call icon button first and then Message as before.
	 */
	private static int callButtonBeforeMessage(ClassNode owner, String name) {
		int changed = 0;
		for (MethodNode method : owner.methods) {
			if (!method.name.equals(name) || (method.access & Opcodes.ACC_STATIC) == 0
					|| !method.desc.startsWith("(Lorg/polyfrost/polyplus/client/gui/lobbysocial/SocialPageState;Lorg/polyfrost/polyplus/client/gui/lobbysocial/SocialPerson;")) {
				continue;
			}
			boolean message = false;
			MethodInsnNode button = null;
			int buttons = 0;
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof LdcInsnNode ldc && "Message".equals(ldc.cst)) {
					message = true;
				}
				if (insn instanceof MethodInsnNode call && call.owner.equals(ICON_BUTTON) && call.name.startsWith("IconButton")
						&& call.desc.endsWith("Landroidx/compose/runtime/Composer;IIII)V")) {
					button = call;
					buttons++;
				}
			}
			if (!message || buttons != 1) {
				continue;
			}
			StringBuilder desc = new StringBuilder("(");
			for (Type arg : Type.getArgumentTypes(button.desc)) {
				desc.append(arg.getSort() == Type.OBJECT || arg.getSort() == Type.ARRAY ? "Ljava/lang/Object;" : arg.getDescriptor());
			}
			desc.append("Ljava/lang/Object;)V");
			method.instructions.insertBefore(button, new VarInsnNode(Opcodes.ALOAD, 1));
			method.instructions.set(button, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "iconButtonWithCall", desc.toString(), false));
			method.maxStack += 1;
			changed++;
		}
		return changed;
	}

	/**
	 * VoiceButtons(party, ...) draws Join voice only when there is a party: that "party != null"
	 * check (the one just before PartyVoiceSettings.voiceAvailable) asks Hooks.showJoinVoice.
	 */
	private static int voiceButtonsWithoutParty(ClassNode owner) {
		int changed = 0;
		for (MethodNode method : owner.methods) {
			if (!method.name.equals("VoiceButtons")) {
				continue;
			}
			for (AbstractInsnNode insn : method.instructions.toArray()) {
				if (insn.getOpcode() == Opcodes.IFNULL && next(insn) instanceof FieldInsnNode field
						&& field.getOpcode() == Opcodes.GETSTATIC && field.owner.equals(VOICE_SETTINGS)) {
					askBeforeNullCheck(method, (JumpInsnNode) insn);
					changed++;
				}
			}
		}
		return changed;
	}

	/** VoicePane draws the voice buttons only with a party: the check before them asks Hooks too. */
	private static int voicePaneWithoutParty(ClassNode owner) {
		int changed = 0;
		for (MethodNode method : owner.methods) {
			if (!method.name.equals("VoicePane")) {
				continue;
			}
			JumpInsnNode lastNullCheck = null;
			for (AbstractInsnNode insn : method.instructions.toArray()) {
				if (insn.getOpcode() == Opcodes.IFNULL) {
					lastNullCheck = (JumpInsnNode) insn;
				}
				if (insn instanceof MethodInsnNode call && call.owner.equals(LOBBY_PARTY) && call.name.equals("VoiceButtons")
						&& lastNullCheck != null) {
					askBeforeNullCheck(method, lastNullCheck);
					lastNullCheck = null;
					changed++;
				}
			}
		}
		return changed;
	}

	/** "if (party == null) skip" becomes "if (!Hooks.showJoinVoice(party)) skip". */
	private static void askBeforeNullCheck(MethodNode method, JumpInsnNode check) {
		method.instructions.insertBefore(check, new MethodInsnNode(Opcodes.INVOKESTATIC, HOOKS, "showJoinVoice",
			"(Ljava/lang/Object;)Z", false));
		method.instructions.set(check, new JumpInsnNode(Opcodes.IFEQ, check.label));
	}

	private static int replaceText(ClassNode owner, String from, String to) {
		int changed = 0;
		for (MethodNode method : owner.methods) {
			for (AbstractInsnNode insn : method.instructions) {
				if (insn instanceof LdcInsnNode ldc && from.equals(ldc.cst)) {
					ldc.cst = to;
					changed++;
				}
			}
		}
		return changed;
	}

	/** The next instruction that does something (labels, line numbers and frames skipped). */
	private static AbstractInsnNode next(AbstractInsnNode insn) {
		AbstractInsnNode next = insn.getNext();
		while (next instanceof LabelNode || next instanceof LineNumberNode || next instanceof FrameNode) {
			next = next.getNext();
		}
		return next;
	}

	private static void box(InsnList code, Type type) {
		String box = switch (type.getSort()) {
			case Type.BOOLEAN -> "java/lang/Boolean";
			case Type.BYTE -> "java/lang/Byte";
			case Type.CHAR -> "java/lang/Character";
			case Type.SHORT -> "java/lang/Short";
			case Type.INT -> "java/lang/Integer";
			case Type.FLOAT -> "java/lang/Float";
			case Type.LONG -> "java/lang/Long";
			case Type.DOUBLE -> "java/lang/Double";
			default -> null;
		};
		if (box != null) {
			code.add(new MethodInsnNode(Opcodes.INVOKESTATIC, box, "valueOf",
				"(" + type.getDescriptor() + ")L" + box + ";", false));
		}
	}

	private static void returnBoxed(InsnList code, Type ret) {
		switch (ret.getSort()) {
			case Type.VOID -> {
				code.add(new InsnNode(Opcodes.POP));
				code.add(new InsnNode(Opcodes.RETURN));
			}
			case Type.BOOLEAN -> unbox(code, "java/lang/Boolean", "booleanValue", "Z", Opcodes.IRETURN);
			case Type.INT -> unbox(code, "java/lang/Integer", "intValue", "I", Opcodes.IRETURN);
			case Type.LONG -> unbox(code, "java/lang/Long", "longValue", "J", Opcodes.LRETURN);
			case Type.FLOAT -> unbox(code, "java/lang/Float", "floatValue", "F", Opcodes.FRETURN);
			case Type.DOUBLE -> unbox(code, "java/lang/Double", "doubleValue", "D", Opcodes.DRETURN);
			case Type.OBJECT, Type.ARRAY -> {
				code.add(new TypeInsnNode(Opcodes.CHECKCAST, ret.getInternalName()));
				code.add(new InsnNode(Opcodes.ARETURN));
			}
			default -> throw new IllegalArgumentException("can't return " + ret);
		}
	}

	private static void unbox(InsnList code, String box, String method, String desc, int opcode) {
		code.add(new TypeInsnNode(Opcodes.CHECKCAST, box));
		code.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, box, method, "()" + desc, false));
		code.add(new InsnNode(opcode));
	}

	/** The full frame at the start of a method (its arguments), with this on the stack. */
	private static FrameNode frame(ClassNode owner, boolean isStatic, Type[] args, Object[] stack) {
		List<Object> locals = new ArrayList<>();
		if (!isStatic) {
			locals.add(owner.name);
		}
		for (Type arg : args) {
			locals.add(switch (arg.getSort()) {
				case Type.BOOLEAN, Type.BYTE, Type.CHAR, Type.SHORT, Type.INT -> Opcodes.INTEGER;
				case Type.FLOAT -> Opcodes.FLOAT;
				case Type.LONG -> Opcodes.LONG;
				case Type.DOUBLE -> Opcodes.DOUBLE;
				default -> arg.getInternalName();
			});
		}
		return new FrameNode(Opcodes.F_NEW, locals.size(), locals.toArray(), stack.length, stack);
	}
}
