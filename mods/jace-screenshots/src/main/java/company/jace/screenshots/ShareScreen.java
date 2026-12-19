package company.jace.screenshots;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/**
 * Pick a Jace Social chat to share the screenshot to. The launcher sends the picture
 * (POST /social/share {chat, file}). A launcher without that yet gets the picture copied, to
 * paste into the chat in Jace OneClient or on Jace Social.
 */
final class ShareScreen extends Screen {
	private static final int PER_PAGE = 6;

	private final Screen parent;
	private final Path file;
	private final List<String[]> chats = new ArrayList<>(); // id, name
	private String message = "Loading your chats…";
	private int page;

	ShareScreen(Screen parent, Path file) {
		super(Component.literal("Share to Jace Social"));
		this.parent = parent;
		this.file = file;
		Actions.run("Jace Screenshots: chats", this::loadChats, problem -> {
			message = problem;
			rebuildWidgets();
		});
	}

	/** Off the game's thread: the chats, or why there are none. */
	private String loadChats() {
		try {
			JsonObject json = Link.get("/social");
			JsonObject names = json.has("names") && json.get("names").isJsonObject() ? json.getAsJsonObject("names") : new JsonObject();
			String self = Link.str(json, "self");
			List<String[]> found = new ArrayList<>();
			if (json.has("chats") && json.get("chats").isJsonArray()) {
				for (JsonElement e : json.getAsJsonArray("chats")) {
					if (!e.isJsonObject()) continue;
					JsonObject chat = e.getAsJsonObject();
					String name = Link.str(chat, "name");
					if (name.isEmpty() && chat.has("members") && chat.get("members").isJsonArray()) {
						List<String> people = new ArrayList<>();
						for (JsonElement m : chat.getAsJsonArray("members")) {
							String id = m.getAsString();
							if (!id.equals(self) && !Link.str(names, id).isEmpty()) people.add(Link.str(names, id));
						}
						name = String.join(", ", people);
					}
					found.add(new String[] {Link.str(chat, "id"), name.isEmpty() ? "A chat" : name});
				}
			}
			synchronized (chats) {
				chats.clear();
				chats.addAll(found);
			}
			return found.isEmpty() ? "No chats yet. Start one in Jace OneClient." : null;
		} catch (Link.Failure e) {
			return e.getMessage();
		}
	}

	@Override
	protected void init() {
		int y = 40;
		List<String[]> list;
		synchronized (chats) {
			list = new ArrayList<>(chats);
		}
		int pages = Math.max(1, (list.size() + PER_PAGE - 1) / PER_PAGE);
		page = Math.min(page, pages - 1);
		for (int i = page * PER_PAGE; i < Math.min(list.size(), (page + 1) * PER_PAGE); i++) {
			String[] chat = list.get(i);
			addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(chat[1], 190)), b -> share(chat))
				.bounds(this.width / 2 - 100, y, 200, 20).build());
			y += 24;
		}
		if (pages > 1) {
			addRenderableWidget(Button.builder(Component.literal("<"), b -> {
				page = (page + pages - 1) % pages;
				rebuildWidgets();
			}).bounds(this.width / 2 - 100, y, 20, 20).build());
			addRenderableWidget(Button.builder(Component.literal(">"), b -> {
				page = (page + 1) % pages;
				rebuildWidgets();
			}).bounds(this.width / 2 + 80, y, 20, 20).build());
		}
		addRenderableWidget(Button.builder(Component.literal("Copy the picture instead"), b -> Actions.copy(file, text -> message = text + ": paste it into any chat"))
			.bounds(this.width / 2 - 100, this.height - 52, 200, 20).build());
		addRenderableWidget(Button.builder(Component.literal("Back"), b -> onClose())
			.bounds(this.width / 2 - 100, this.height - 28, 200, 20).build());
	}

	private void share(String[] chat) {
		message = "Sharing to " + chat[1] + "…";
		Actions.run("Jace Screenshots: share", () -> {
			JsonObject body = new JsonObject();
			body.addProperty("chat", Long.parseLong(chat[0]));
			body.addProperty("file", file.toAbsolutePath().toString());
			body.addProperty("content", "");
			try {
				Link.post("/social/share", body);
				return "Shared to " + chat[1];
			} catch (Link.Failure e) {
				if (e.status != 404) return e.getMessage();
				// this Jace OneClient can't send pictures yet: the picture is copied to paste in
				boolean copied = Actions.copyNow(file);
				return copied ? "Copied: paste it into " + chat[1] + " in Jace OneClient"
					: "This Jace OneClient can't send pictures yet";
			}
		}, result -> {
			message = result;
			ShotToast.status(result.startsWith("Shared") ? "Shared" : "Copied");
		});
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
		graphics.centeredText(this.font, this.title, this.width / 2, 12, 0xFFFFFFFF);
		graphics.centeredText(this.font, file.getFileName().toString(), this.width / 2, 24, 0xFFAAAAAA);
		if (message != null) {
			graphics.centeredText(this.font, message, this.width / 2, this.height - 66, 0xFF8AB4FF);
		}
	}

	@Override
	public void onClose() {
		Mc.setScreen(parent);
	}
}
