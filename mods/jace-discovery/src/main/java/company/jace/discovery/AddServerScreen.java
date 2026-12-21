package company.jace.discovery;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/**
 * Add your own server to Server Discovery: a name, its address and a line about it. Jace Social
 * checks that it answers a server list ping before it goes in. One server per player (Jace can
 * add more, and his show under Popular).
 */
final class AddServerScreen extends Window {
	private final DiscoveryScreen list;
	private final boolean moderator;
	private EditBox name;
	private EditBox address;
	private EditBox about;
	private String problem;
	private boolean sending;

	AddServerScreen(DiscoveryScreen list, boolean moderator) {
		super("Add your server", list);
		this.list = list;
		this.moderator = moderator;
	}

	@Override
	protected void layout() {
		pw = Math.min(360, this.width - 24);
		ph = 210;
		left = this.width / 2 - pw / 2;
		top = Math.max(12, this.height / 2 - ph / 2);
	}

	private int boxY(int i) {
		return top + 58 + i * 36;
	}

	@Override
	protected void init() {
		super.init();
		String[] kept = {value(name), value(address), value(about)};
		int w = pw - PAD * 2;
		name = box(0, w, 40, "Like: Steve's Survival", kept[0]);
		address = box(1, w, 253, "Like: play.example.com", kept[1]);
		about = box(2, w, 200, "What players find there (you can leave this out)", kept[2]);
		setInitialFocus(name);
	}

	private static String value(EditBox box) {
		return box == null ? "" : box.getValue();
	}

	private EditBox box(int i, int w, int max, String hint, String value) {
		EditBox box = new EditBox(this.font, left + PAD, boxY(i), w, 18, Component.literal(hint));
		box.setMaxLength(max);
		box.setHint(Component.literal(hint));
		box.setValue(value);
		addRenderableWidget(box);
		return box;
	}

	@Override
	protected String subtitle() {
		return moderator ? "Yours show under Popular." : "It has to be online: Server Discovery checks that it answers.";
	}

	@Override
	protected void back(GuiGraphicsExtractor g, float in) {
		String[] labels = {"Name", "Address", "What's it like?"};
		for (int i = 0; i < labels.length; i++) {
			g.text(this.font, labels[i], left + PAD, boxY(i) - 11, Look.fade(Look.MUTED, in), false);
		}
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, float in) {
		int by = top + ph - 26;
		if (problem != null) {
			Look.wrapped(g, this.font, problem, left + PAD, boxY(3) - 10, pw - PAD * 2, Look.fade(Look.RED, in));
		}
		button(g, sending ? "Checking it…" : "Add it", left + PAD, by, 100, sending ? Look.OFF_KIND : Look.ACCENT_KIND, mx, my, in,
			this::send);
		button(g, "Cancel", left + PAD + 106, by, 80, Look.PLAIN_KIND, mx, my, in, this::onClose);
	}

	private void send() {
		if (sending) return;
		String n = name.getValue().strip();
		String a = address.getValue().strip();
		if (n.length() < 2) {
			problem = "Give your server a name (2 to 40 letters).";
			return;
		}
		if (a.isEmpty()) {
			problem = "Type the address players join with, like play.example.com.";
			return;
		}
		sending = true;
		problem = null;
		String d = about.getValue().strip();
		Api.later(() -> Api.add(n, a, d), server -> {
			sending = false;
			list.added(server);
			Mc.setScreen(list);
		}, why -> {
			sending = false;
			problem = why;
		});
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
		if (key.key() == InputConstants.KEY_RETURN || key.key() == InputConstants.KEY_NUMPADENTER) {
			send();
			return true;
		}
		return super.keyPressed(key);
	}
}
