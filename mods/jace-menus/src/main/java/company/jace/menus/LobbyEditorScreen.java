package company.jace.menus;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The editor for the OneClient lobby and the Poly+ menu: show or hide each part. */
final class LobbyEditorScreen extends Screen {
	private final Screen parent;

	LobbyEditorScreen(Screen parent) {
		super(Component.literal("Edit the lobby"));
		this.parent = parent;
	}

	@Override
	protected void init() {
		int columns = 2;
		int buttonWidth = 160;
		int gap = 6;
		int left = this.width / 2 - (buttonWidth * columns + gap) / 2;
		int top = 52;
		int index = 0;
		for (PolyPlusMenus.Part part : PolyPlusMenus.PARTS) {
			Boolean value = PolyPlusMenus.get(part);
			if (value == null) {
				continue; // not in this version of Poly+
			}
			int x = left + (index % columns) * (buttonWidth + gap);
			int y = top + (index / columns) * 24;
			addRenderableWidget(Button.builder(label(part, value), button -> {
				Boolean now = PolyPlusMenus.get(part);
				boolean next = now == null || !now;
				if (PolyPlusMenus.set(part, next)) {
					button.setMessage(label(part, next));
				}
			}).bounds(x, y, buttonWidth, 20).build());
			index++;
		}
		// The Discord button has no Poly+ setting: Jace Menus leaves it out itself
		{
			int x = left + (index % columns) * (buttonWidth + gap);
			int y = top + (index / columns) * 24;
			addRenderableWidget(Button.builder(discordLabel(), button -> {
				MenuConfig.get().hideDiscord = !MenuConfig.get().hideDiscord;
				MenuConfig.save();
				button.setMessage(discordLabel());
			}).bounds(x, y, buttonWidth, 20).build());
			index++;
		}
		int rows = (index + columns - 1) / columns;
		addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
			.bounds(this.width / 2 - 100, top + rows * 24 + 16, 200, 20).build());
	}

	private static Component discordLabel() {
		return Component.literal("Discord button: " + (MenuConfig.get().hideDiscord ? "Hidden" : "Shown"));
	}

	private static Component label(PolyPlusMenus.Part part, boolean value) {
		if (!part.hides()) {
			return Component.literal(part.name() + ": " + (value ? "On" : "Off"));
		}
		return Component.literal(part.name() + ": " + (value ? "Hidden" : "Shown"));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		graphics.centeredText(this.font, this.title, this.width / 2, 16, 0xFFFFFFFF);
		graphics.centeredText(this.font,
			Component.literal("Poly+ draws the lobby itself, so its parts can be shown or hidden here."),
			this.width / 2, 32, 0xFFAAAAAA);
	}

	@Override
	public void onClose() {
		this.minecraft.gui.setScreen(parent);
	}
}
