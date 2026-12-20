package company.jace.socialhud;

import java.lang.reflect.Method;
import java.util.List;

import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;

import net.fabricmc.fabric.api.client.command.v2.ClientCommandRegistrationCallback;
import net.fabricmc.fabric.api.client.command.v2.ClientCommands;
import net.fabricmc.fabric.api.client.command.v2.FabricClientCommandSource;
import net.minecraft.network.chat.Component;

/**
 * Calls from the chat box, no party needed: /call &lt;friend&gt;, /answer, /decline, /mute,
 * /deafen and /hangup. The Jace Social mod (company.jace.social.Api, found by name) does the
 * work: a Jace Social friend rings on Jace Social, anyone else gets a Poly+ voice call.
 */
final class Commands {
	private Commands() {}

	private static final String API = "company.jace.social.Api";

	static void register() {
		ClientCommandRegistrationCallback.EVENT.register((dispatcher, context) -> {
			dispatcher.register(ClientCommands.literal("call")
				.executes(c -> say(c, "Type /call and a friend's name"))
				.then(ClientCommands.argument("friend", StringArgumentType.greedyString())
					.suggests((c, builder) -> {
						String typed = builder.getRemaining().toLowerCase(java.util.Locale.ROOT);
						for (String name : friendNames()) {
							if (name.toLowerCase(java.util.Locale.ROOT).startsWith(typed)) builder.suggest(name);
						}
						return builder.buildFuture();
					})
					.executes(c -> run(c, "call", StringArgumentType.getString(c, "friend")))));
			dispatcher.register(ClientCommands.literal("answer").executes(c -> run(c, "answer", null)));
			dispatcher.register(ClientCommands.literal("decline").executes(c -> run(c, "decline", null)));
			dispatcher.register(ClientCommands.literal("hangup").executes(c -> run(c, "hangUp", null)));
			dispatcher.register(ClientCommands.literal("mute").executes(c -> run(c, "mute", null)));
			dispatcher.register(ClientCommands.literal("deafen").executes(c -> run(c, "deafen", null)));
		});
	}

	@SuppressWarnings("unchecked")
	private static List<String> friendNames() {
		try {
			return (List<String>) api().getMethod("friendNames").invoke(null);
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			return List.copyOf(Social.names.values());
		}
	}

	private static int run(CommandContext<FabricClientCommandSource> c, String what, String argument) {
		String said;
		try {
			Method method = argument == null ? api().getMethod(what) : api().getMethod(what, String.class);
			said = (String) (argument == null ? method.invoke(null) : method.invoke(null, argument));
		} catch (ClassNotFoundException e) {
			c.getSource().sendError(Component.literal("Calls need the Jace Social mod, which Jace OneClient adds with Poly+"));
			return 0;
		} catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
			Throwable cause = e.getCause() == null ? e : e.getCause();
			c.getSource().sendError(Component.literal("Jace Social couldn't do that: " + cause.getMessage()));
			return 0;
		}
		return said == null || said.isEmpty() ? 1 : say(c, said);
	}

	private static int say(CommandContext<FabricClientCommandSource> c, String text) {
		c.getSource().sendFeedback(Component.literal("Jace Social  ").withColor(Look.ACCENT & 0xFFFFFF)
			.append(Component.literal(text).withColor(Look.MUTED & 0xFFFFFF)));
		return 1;
	}

	private static Class<?> api() throws ClassNotFoundException {
		return Class.forName(API, true, Commands.class.getClassLoader());
	}
}
