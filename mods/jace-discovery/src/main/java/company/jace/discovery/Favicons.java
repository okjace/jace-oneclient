package company.jace.discovery;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;

import com.mojang.blaze3d.platform.NativeImage;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
//#if MC >= 26.4
import net.minecraft.client.gui.GuiPipeline;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
//#else
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
//#endif

/**
 * Server pictures for the cards: the picture a server sends with its status (as in Poly+'s and
 * Minecraft's server lists), else a tile with its first letter.
 */
final class Favicons {
	private record Pic(byte[] from, Identifier id) {}

	private static final Map<String, Pic> PICS = new HashMap<>();
	private static int next;

	private Favicons() {}

	static void draw(GuiGraphicsExtractor g, Font font, Api.Entry server, Ping.Status status, int x, int y, int size, float in) {
		Identifier id = picture(server.address(), status);
		if (id != null && in >= 0.99f) {
			blit(g, id, x, y, size);
			return;
		}
		int[] tints = {0xFF2563EB, 0xFF7C3AED, 0xFF059669, 0xFFD97706, 0xFFDB2777, 0xFF0891B2};
		int tint = tints[Math.floorMod(server.name().hashCode(), tints.length)];
		Look.round(g, x, y, size, size, 6, Look.fade(tint, in));
		String letter = server.name().isBlank() ? "?" : server.name().substring(0, 1).toUpperCase(Locale.ROOT);
		Look.text(g, font, letter, x + (size - Look.width(font, letter, Look.TITLE)) / 2, y + (size - 12) / 2,
			Look.fade(Look.TEXT, in), Look.TITLE);
	}

	private static Identifier picture(String address, Ping.Status status) {
		if (status == null || status.icon() == null) return null;
		String key = address.toLowerCase(Locale.ROOT);
		Pic pic = PICS.get(key);
		if (pic != null && pic.from() == status.icon()) return pic.id();
		if (pic != null && pic.id() != null) Minecraft.getInstance().getTextureManager().release(pic.id());
		Identifier id = null;
		try {
			NativeImage image = NativeImage.read(status.icon());
			id = Identifier.fromNamespaceAndPath(JaceDiscovery.ID, "server/" + next++);
			//#if MC >= 26.4
			Minecraft.getInstance().getTextureManager().registerProvider(id,
					new ExternalTextureProvider(TextureResources.from2dImage(() -> "Server Discovery picture", image)));
			//#else
			Minecraft.getInstance().getTextureManager().register(id, new DynamicTexture(() -> "Server Discovery picture", image));
			//#endif
		} catch (Exception e) {
			id = null;
		}
		PICS.put(key, new Pic(status.icon(), id));
		return id;
	}

	private static void blit(GuiGraphicsExtractor g, Identifier id, int x, int y, int size) {
		//#if MC >= 26.4
		g.blit(GuiPipeline.TEXTURED, id, x, y, 0, 0, size, size, 64, 64, 64, 64);
		//#else
		g.blit(RenderPipelines.GUI_TEXTURED, id, x, y, 0, 0, size, size, 64, 64, 64, 64);
		//#endif
	}
}
