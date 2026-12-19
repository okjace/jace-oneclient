package company.jace.record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Type a new name for a recording (it stays an .mp4 in the same folder). */
final class RenameRecordingScreen extends Screen {
	private final RecordingsScreen parent;
	private final Path file;
	private EditBox box;
	private String problem = "";

	RenameRecordingScreen(RecordingsScreen parent, Path file) {
		super(Component.literal("Rename recording"));
		this.parent = parent;
		this.file = file;
	}

	@Override
	protected void init() {
		int x = this.width / 2 - 100;
		int y = this.height / 2 - 20;
		String current = file.getFileName().toString().replaceFirst("(?i)\\.mp4$", "");
		box = new EditBox(this.font, x, y, 200, 20, box, Component.literal("Name"));
		box.setMaxLength(100);
		if (box.getValue().isEmpty()) box.setValue(current);
		addRenderableWidget(box);
		addRenderableWidget(Button.builder(Component.literal("Rename"), b -> done()).bounds(x, y + 28, 98, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Cancel"), b -> onClose()).bounds(x + 102, y + 28, 98, 20).build());
		setInitialFocus(box);
	}

	private void done() {
		String name = box.getValue().strip().replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_");
		if (name.isEmpty() || name.equals(".") || name.equals("..")) {
			problem = "Type a name.";
			return;
		}
		Path target = file.resolveSibling(name + ".mp4");
		if (target.equals(file)) {
			onClose();
			return;
		}
		if (Files.exists(target)) {
			problem = "There's already a recording called that.";
			return;
		}
		try {
			Files.move(file, target);
			onClose();
		} catch (IOException e) {
			problem = "Couldn't rename it: " + e.getMessage();
		}
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
		if (key.key() == InputConstants.KEY_RETURN || key.key() == InputConstants.KEY_NUMPADENTER) {
			done();
			return true;
		}
		return super.keyPressed(key);
	}

	//#if MC >= 26.4
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics) {
		super.extractRenderState(graphics);
		draw(graphics);
	}
	//#else
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		super.extractRenderState(graphics, mouseX, mouseY, delta);
		draw(graphics);
	}
	//#endif

	private void draw(GuiGraphicsExtractor graphics) {
		graphics.centeredText(this.font, this.title, this.width / 2, this.height / 2 - 40, 0xFFFFFFFF);
		if (!problem.isEmpty()) graphics.centeredText(this.font, problem, this.width / 2, this.height / 2 + 36, 0xFFFF7070);
	}

	@Override
	public void onClose() {
		parent.reload();
		Mc.setScreen(parent);
	}
}
