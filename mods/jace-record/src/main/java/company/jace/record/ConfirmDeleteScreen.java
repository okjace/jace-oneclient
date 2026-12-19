package company.jace.record;

import java.io.IOException;
import java.nio.file.Path;

import net.minecraft.client.gui.GuiGraphicsExtractor;

/** "Delete this recording?" in OneClient's look; it goes to the Trash where there is one. */
final class ConfirmDeleteScreen extends JaceScreen {
	private final RecordingsScreen list;
	private final Path file;

	ConfirmDeleteScreen(RecordingsScreen list, Path file) {
		super("Delete recording", list);
		this.list = list;
		this.file = file;
	}

	@Override
	protected int panelWidth() {
		return Math.min(300, this.width - 24);
	}

	@Override
	protected int panelHeight() {
		return 100;
	}

	@Override
	protected void content(GuiGraphicsExtractor g, double mx, double my, float a) {
		String name = file.getFileName().toString();
		int room = panelWidth() - 24;
		if (this.font.width(name) > room) name = this.font.plainSubstrByWidth(name, room - 8) + "…";
		g.text(this.font, name, left() + 12, top() + 40, Indicator.alpha(0xFFFFFFFF, a), false);
		boolean linux = System.getProperty("os.name", "").toLowerCase().contains("linux");
		g.text(this.font, linux ? "It goes to the Trash, where you can bring it back." : "This can't be undone.",
				left() + 12, top() + 52, Indicator.alpha(Ui.GREY, a), false);
		int by = top() + panelHeight() - 28;
		int right = left() + panelWidth() - 12;
		button(g, "Delete", right - 80, by, 80, mx, my, true, a, this::delete);
		button(g, "Cancel", right - 80 - 6 - 80, by, 80, mx, my, false, a, this::onClose);
	}

	private void delete() {
		try {
			Thumbnails.forget(file);
			Trash.remove(file);
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't delete {}", file, e);
			Mc.toast("Couldn't delete it", e.getMessage());
		}
		list.reload();
		onClose();
	}
}
