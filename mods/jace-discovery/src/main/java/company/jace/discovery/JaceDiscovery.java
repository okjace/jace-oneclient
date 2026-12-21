package company.jace.discovery;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;

/**
 * Jace Server Discovery: a Server Discovery button on Poly+'s server list (the one in the
 * OneClient lobby, not Minecraft's own Multiplayer screen). It opens a list of popular servers
 * Jace picked and servers players added, from Jace Social (/api/v1/discovery). Players can join
 * one, add it to their own server list, add their own server, or report one; Jace (okjacee)
 * sees the reports in the same screen and keeps the server or takes it out.
 */
public final class JaceDiscovery implements ClientModInitializer {
	public static final String ID = "jace_discovery";
	public static final Logger LOG = LoggerFactory.getLogger("Jace Server Discovery");

	@Override
	public void onInitializeClient() {
		ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> DiscoveryButton.attach(client, screen));
	}
}
