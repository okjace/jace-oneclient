package company.jace.discovery;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.ConnectScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.multiplayer.ServerData;
import net.minecraft.client.multiplayer.ServerList;
import net.minecraft.client.multiplayer.resolver.ServerAddress;

/** The player's own server list (servers.dat, which Poly+'s server list shows too), and joining. */
final class MyServers {
	private MyServers() {}

	/** The addresses in the player's server list, in lower case. */
	static Set<String> addresses() {
		Set<String> out = new HashSet<>();
		try {
			ServerList list = new ServerList(Minecraft.getInstance());
			list.load();
			for (int i = 0; i < list.size(); i++) out.add(list.get(i).ip.strip().toLowerCase(Locale.ROOT));
		} catch (RuntimeException e) {
			JaceDiscovery.LOG.warn("couldn't read the server list: {}", e.toString());
		}
		return out;
	}

	/** Adds a server to the end of the player's server list; false when that didn't work. */
	static boolean add(String name, String address) {
		try {
			ServerList list = new ServerList(Minecraft.getInstance());
			list.load();
			for (int i = 0; i < list.size(); i++) {
				if (list.get(i).ip.strip().equalsIgnoreCase(address)) return true;
			}
			list.add(new ServerData(name, address, ServerData.Type.OTHER), false);
			list.save();
			return true;
		} catch (RuntimeException e) {
			JaceDiscovery.LOG.warn("couldn't add {} to the server list: {}", address, e.toString());
			return false;
		}
	}

	/** Joins a server; leaving it (or failing to join) comes back to back. */
	static void join(Screen back, String name, String address) {
		Minecraft mc = Minecraft.getInstance();
		ConnectScreen.startConnecting(back, mc, ServerAddress.parseString(address),
			new ServerData(name, address, ServerData.Type.OTHER), false, null);
	}
}
