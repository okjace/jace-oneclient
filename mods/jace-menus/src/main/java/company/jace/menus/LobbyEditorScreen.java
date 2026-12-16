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
		// Jace Menus' own: the Discord button (no Poly+ setting), and the lobby look in other menus
		index = own(index, left, top, columns, buttonWidth, gap, "Discord button", "Shown", "Hidden",
			() -> !MenuConfig.get().hideDiscord, on -> MenuConfig.get().hideDiscord = !on);
		index = own(index, left, top, columns, buttonWidth, gap, "Lobby behind menus", "On", "Off",
			() -> MenuConfig.get().lobbyEverywhere, on -> MenuConfig.get().lobbyEverywhere = on);
		index = own(index, left, top, columns, buttonWidth, gap, "Lobby-style buttons", "On", "Off",
			() -> MenuConfig.get().lobbyButtons, on -> MenuConfig.get().lobbyButtons = on);
		int rows = (index + columns - 1) / columns;
		addRenderableWidget(Button.builder(Component.literal("Done"), button -> onClose())
			.bounds(this.width / 2 - 100, top + rows * 24 + 16, 200, 20).build());
	}

	private int own(int index, int left, int top, int columns, int buttonWidth, int gap, String name,
			String onText, String offText, java.util.function.BooleanSupplier get,
			java.util.function.Consumer<Boolean> set) {
		int x = left + (index % columns) * (buttonWidth + gap);
		int y = top + (index / columns) * 24;
		java.util.function.Supplier<Component> label =
			() -> Component.literal(name + ": " + (get.getAsBoolean() ? onText : offText));
		addRenderableWidget(Button.builder(label.get(), button -> {
			set.accept(!get.getAsBoolean());
			MenuConfig.save();
			button.setMessage(label.get());
		}).bounds(x, y, buttonWidth, 20).build());
		return index + 1;
	}

	private static Component label(PolyPlusMenus.Part part, boolean value) {
		if (!part.hides()) {
			return Component.literal(part.name() + ": " + (value ? "On" : "Off"));
		}
		return Component.literal(part.name() + ": " + (value ? "Hidden" : "Shown"));
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		drawText(graphics);
	}
	//#elseif MC >= 26.1
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		drawText(graphics);
	}
	//#else
	@Override
	public void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.render(graphics, mouseX, mouseY, delta);
		drawText(graphics);
	}
	//#endif

	private void drawText(GuiGraphicsExtractor graphics) {
		graphics.centeredText(this.font, this.title, this.width / 2, 16, 0xFFFFFFFF);
		graphics.centeredText(this.font,
			Component.literal("Poly+ draws the lobby itself, so its parts can be shown or hidden here."),
			this.width / 2, 32, 0xFFAAAAAA);
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
