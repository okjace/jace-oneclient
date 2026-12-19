package company.jace.record;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.format.DateTimeFormatter;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

import com.mojang.blaze3d.Blaze3D;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.ConfirmScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** Your recordings, newest first: play, edit in Jace Design, rename or delete (to the Trash). */
final class RecordingsScreen extends Screen {
	private static final int ROW = 24;
	private static final int TOP = 36;
	private static final int NAME_WIDTH = 150;
	/** The name, then Play, Jace Design, Rename and Delete. */
	private static final int WIDTH = NAME_WIDTH + 4 + 232;
	private static final DateTimeFormatter WHEN = DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a");

	private final Screen parent;
	private final List<Path> files = new ArrayList<>();
	private int page;
	private int perPage = 1;

	RecordingsScreen(Screen parent) {
		super(Component.literal("Recordings"));
		this.parent = parent;
		load();
	}

	/** Lists the folder again (after a rename or delete). */
	void reload() {
		load();
	}

	private void load() {
		files.clear();
		Path recording = Recorder.current();
		Path dir = Recorder.folder();
		if (!Files.isDirectory(dir)) return;
		try (Stream<Path> list = Files.list(dir)) {
			list.filter(p -> p.getFileName().toString().toLowerCase().endsWith(".mp4") && Files.isRegularFile(p))
					.filter(p -> !p.equals(recording)) // still being recorded
					.sorted(Comparator.comparing(RecordingsScreen::modified).reversed())
					.forEach(files::add);
		} catch (IOException e) {
			Recorder.LOG.warn("Couldn't list recordings", e);
		}
	}

	private static long modified(Path p) {
		try {
			return Files.getLastModifiedTime(p).toMillis();
		} catch (IOException e) {
			return 0;
		}
	}

	@Override
	protected void init() {
		perPage = Math.max(1, (this.height - TOP - 40) / ROW);
		int pages = Math.max(1, (files.size() + perPage - 1) / perPage);
		page = Math.min(page, pages - 1);
		int left = this.width / 2 - WIDTH / 2;
		for (int i = 0; i < perPage; i++) {
			int n = page * perPage + i;
			if (n >= files.size()) break;
			Path file = files.get(n);
			int y = TOP + i * ROW;
			int x = left + NAME_WIDTH + 4;
			addRenderableWidget(Button.builder(Component.literal("Play"), b -> Blaze3D.openPath(file))
					.bounds(x, y, 40, 20).build());
			Button design = Button.builder(Component.literal("Jace Design"),
					b -> Mc.setScreen(new JaceDesignScreen(this, file))).bounds(x + 44, y, 76, 20).build();
			design.setTooltip(Tooltip.create(Component.literal("Edit this recording in Jace Design")));
			addRenderableWidget(design);
			addRenderableWidget(Button.builder(Component.literal("Rename"),
					b -> Mc.setScreen(new RenameRecordingScreen(this, file))).bounds(x + 124, y, 54, 20).build());
			addRenderableWidget(Button.builder(Component.literal("Delete"), b -> confirmDelete(file))
					.bounds(x + 182, y, 50, 20).build());
		}
		int bottom = this.height - 28;
		addRenderableWidget(Button.builder(Component.literal("Open folder"), b -> {
			try {
				Files.createDirectories(Recorder.folder());
			} catch (IOException ignored) {
			}
			Blaze3D.openPath(Recorder.folder());
		}).bounds(this.width / 2 - 160, bottom, 100, 20).build());
		Button prev = addRenderableWidget(Button.builder(Component.literal("<"), b -> {
			page--;
			rebuildWidgets();
		}).bounds(this.width / 2 - 52, bottom, 20, 20).build());
		Button next = addRenderableWidget(Button.builder(Component.literal(">"), b -> {
			page++;
			rebuildWidgets();
		}).bounds(this.width / 2 + 32, bottom, 20, 20).build());
		prev.active = page > 0;
		next.active = page < pages - 1;
		addRenderableWidget(Button.builder(Component.literal("Done"), b -> onClose())
				.bounds(this.width / 2 + 60, bottom, 100, 20).build());
	}

	private void confirmDelete(Path file) {
		boolean linux = System.getProperty("os.name", "").toLowerCase().contains("linux");
		Mc.setScreen(new ConfirmScreen(yes -> {
			if (yes) {
				try {
					Trash.remove(file);
				} catch (IOException e) {
					Recorder.LOG.warn("Couldn't delete {}", file, e);
					Mc.toast("Couldn't delete it", e.getMessage());
				}
				load();
			}
			Mc.setScreen(this);
		}, Component.literal("Delete " + file.getFileName() + "?"),
				Component.literal(linux ? "It goes to the Trash, where you can bring it back." : "This can't be undone.")));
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
		graphics.centeredText(this.font, this.title, this.width / 2, 14, 0xFFFFFFFF);
		int left = this.width / 2 - WIDTH / 2;
		if (files.isEmpty()) {
			String key = JaceRecord.keyName(JaceRecord.recordKey).getString();
			graphics.centeredText(this.font, "No recordings yet. Press " + key + " in game to start one.",
					this.width / 2, TOP + 10, 0xFFAAAAAA);
		}
		for (int i = 0; i < perPage; i++) {
			int n = page * perPage + i;
			if (n >= files.size()) break;
			Path file = files.get(n);
			int y = TOP + i * ROW;
			String name = file.getFileName().toString();
			if (this.font.width(name) > NAME_WIDTH) name = this.font.plainSubstrByWidth(name, NAME_WIDTH - 8) + "…";
			graphics.text(this.font, name, left, y + 1, 0xFFFFFFFF);
			graphics.text(this.font, details(file), left, y + 11, 0xFF999999);
		}
		int pages = Math.max(1, (files.size() + perPage - 1) / perPage);
		graphics.centeredText(this.font, (page + 1) + " / " + pages, this.width / 2, this.height - 22, 0xFFAAAAAA);
	}

	private static String details(Path file) {
		try {
			long bytes = Files.size(file);
			LocalDateTime when = LocalDateTime.ofInstant(Files.getLastModifiedTime(file).toInstant(), ZoneId.systemDefault());
			return String.format("%.1f MB · %s", bytes / 1_048_576.0, when.format(WHEN));
		} catch (IOException e) {
			return "";
		}
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
