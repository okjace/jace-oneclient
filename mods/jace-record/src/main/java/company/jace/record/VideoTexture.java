package company.jace.record;

import org.lwjgl.system.MemoryUtil;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;
//#if MC >= 26.4
import com.mojang.renderpearl.api.textures.FilterMode;
import net.minecraft.client.renderer.texture.ExternalTextureProvider;
import net.minecraft.client.renderer.texture.TextureResources;
//#else
import net.minecraft.client.renderer.texture.DynamicTexture;
//#endif

/** A picture on the graphics card that changes every frame: the in-game video player's screen. */
final class VideoTexture {
	private static int next;

	final Identifier id;
	final int width;
	final int height;
	private final NativeImage frame;
	//#if MC >= 26.4
	private final TextureResources resources;
	//#else
	private final DynamicTexture texture;
	//#endif
	private boolean closed;

	VideoTexture(int width, int height) {
		this.width = width;
		this.height = height;
		this.id = Identifier.fromNamespaceAndPath(JaceRecord.ID, "video/" + next++);
		this.frame = new NativeImage(width, height, true);
		//#if MC >= 26.4
		NativeImage first = new NativeImage(width, height, true);
		// smooth when scaled, like a video player
		this.resources = TextureResources.from2dImage(() -> "Jace Record video", first,
				RenderSystem.getSamplerCache().getClampToEdge(FilterMode.LINEAR));
		first.close();
		Minecraft.getInstance().getTextureManager().registerProvider(id, new ExternalTextureProvider(resources));
		//#else
		this.texture = new DynamicTexture(() -> "Jace Record video", frame);
		Minecraft.getInstance().getTextureManager().register(id, texture);
		//#endif
	}

	/** Puts a frame (RGBA, width × height) on the screen. Call on the game's thread. */
	void upload(byte[] rgba) {
		if (closed) return;
		MemoryUtil.memByteBuffer(frame.getPointer(), width * height * 4).put(0, rgba, 0, width * height * 4);
		//#if MC >= 26.4
		frame.writeToGpuTexture(RenderSystem.getDevice().createCommandEncoder(), resources.texture());
		//#else
		texture.upload();
		//#endif
	}

	void draw(GuiGraphicsExtractor g, int x, int y, int w, int h) {
		Thumbnails.blit(g, id, x, y, w, h, width, height);
	}

	void close() {
		if (closed) return;
		closed = true;
		Minecraft.getInstance().getTextureManager().release(id);
		//#if MC >= 26.4
		frame.close();
		//#endif
	}
}
