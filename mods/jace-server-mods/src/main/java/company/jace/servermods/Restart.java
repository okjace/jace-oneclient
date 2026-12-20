package company.jace.servermods;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

import net.minecraft.client.Minecraft;

/**
 * Restart now: the game closes as usual, and once it's gone the same Java command starts it again
 * (where the system says what that command was: Linux and macOS). Elsewhere it only closes, and
 * the player starts it again from Jace OneClient.
 */
final class Restart {
	private Restart() {}

	private static List<String> command() {
		ProcessHandle.Info info = ProcessHandle.current().info();
		Optional<String> exe = info.command();
		Optional<String[]> args = info.arguments();
		if (exe.isEmpty() || args.isEmpty() || args.get().length == 0) return null;
		List<String> command = new ArrayList<>();
		command.add(exe.get());
		command.addAll(List.of(args.get()));
		return command;
	}

	static boolean canRestart() {
		try {
			return command() != null;
		} catch (RuntimeException e) {
			return false;
		}
	}

	static void now() {
		List<String> command = null;
		try {
			command = command();
		} catch (RuntimeException ignored) {
		}
		if (command != null) {
			List<String> again = command;
			File dir = new File(System.getProperty("user.dir"));
			Runtime.getRuntime().addShutdownHook(new Thread(() -> {
				try {
					new ProcessBuilder(again).directory(dir)
							.redirectOutput(ProcessBuilder.Redirect.DISCARD)
							.redirectError(ProcessBuilder.Redirect.DISCARD)
							.start();
				} catch (IOException e) {
					System.err.println("Jace Server Mods couldn't start the game again: " + e);
				}
			}, "Jace Server Mods: start the game again"));
			JaceServerMods.LOG.info("Restarting the game to finish installing {}", RestartScreen.names(Session.restartFor()));
		} else {
			JaceServerMods.LOG.info("Closing the game to finish installing {}; start it again from the launcher",
					RestartScreen.names(Session.restartFor()));
		}
		Minecraft.getInstance().stop();
	}
}
