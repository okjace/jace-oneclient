package company.jace.record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Type a new name for a recording (it stays an .mp4 in the same folder). */
final class RenameRecordingScreen extends JaceScreen {
	private final RecordingsScreen list;
	private final Path file;
	private EditBox box;
	private String problem = "";

	RenameRecordingScreen(RecordingsScreen parent, Path file) {
		super("Rename recording", parent);
		this.list = parent;
		this.file = file;
	}

	@Override
	protected void init() {
		int x = left() + 12;
		int y = top() + 40;
		String current = file.getFileName().toString().replaceFirst("(?i)\\.mp4$", "");
		box = new EditBox(this.font, x, y, panelWidth() - 24, 20, box, Component.literal("Name"));
		box.setMaxLength(100);
		if (box.getValue().isEmpty()) box.setValue(current);
		addRenderableWidget(box);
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
			Thumbnails.forget(file);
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

	@Override
	protected int panelWidth() {
		return Math.min(280, this.width - 24);
	}

	@Override
	protected int panelHeight() {
		return 112;
	}

	@Override
	protected void content(GuiGraphicsExtractor g, double mx, double my, float a) {
		if (!problem.isEmpty()) g.text(this.font, problem, left() + 12, top() + 66, Indicator.alpha(0xFFFF7070, a), false);
		int by = top() + panelHeight() - 28;
		int right = left() + panelWidth() - 12;
		button(g, "Rename", right - 80, by, 80, mx, my, true, a, this::done);
		button(g, "Cancel", right - 80 - 6 - 80, by, 80, mx, my, false, a, this::onClose);
	}

	@Override
	public void onClose() {
		list.reload();
		Mc.setScreen(parent);
	}
}
