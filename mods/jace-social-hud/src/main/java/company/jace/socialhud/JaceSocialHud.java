package company.jace.socialhud;

import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.minecraft.resources.Identifier;

/**
 * Jace Social HUD: a small on-screen list of the Jace Social friends who are online, and a
 * pop-up when someone messages you while you play. It reads Jace Social through the Jace
 * OneClient that started the game, so it shows nothing in a game started some other way.
 */
public final class JaceSocialHud implements ClientModInitializer {
	public static final String ID = "jace_social_hud";

	@Override
	public void onInitializeClient() {
		Settings.load();
		//#if MC >= 26.4
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "friends"), FriendsList::draw);
		//#else
		HudElementRegistry.addLast(Identifier.fromNamespaceAndPath(ID, "friends"), (graphics, delta) -> FriendsList.draw(graphics));
		//#endif
		Social.start();
		OneConfigPage.register();
	}
}
