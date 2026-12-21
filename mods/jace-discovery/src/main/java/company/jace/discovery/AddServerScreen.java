package company.jace.discovery;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;

/**
 * Add your own server to Server Discovery: a name, its address and a line about it. Jace Social
 * checks that it answers a server list ping before it goes in. One server per player (Jace can
 * add more, under Featured or From players). Jace also edits servers here (editing: which one).
 */
final class AddServerScreen extends Window {
	private final DiscoveryScreen list;
	private final boolean moderator;
	/** The server Jace is changing, or null when adding one. */
	private final Api.Entry editing;
	/** Jace's choice: Featured or From players. */
	private boolean popular;
	private EditBox name;
	private EditBox address;
	private EditBox about;
	private String problem;
	private boolean sending;

	AddServerScreen(DiscoveryScreen list, boolean moderator) {
		this(list, moderator, null);
	}

	AddServerScreen(DiscoveryScreen list, boolean moderator, Api.Entry editing) {
		super(editing != null ? "Edit " + editing.name() : moderator ? "Add a server" : "Add your server", list);
		this.list = list;
		this.moderator = moderator;
		this.editing = editing;
		this.popular = editing == null || editing.popular();
	}

	@Override
	protected void layout() {
		pw = Math.min(360, vw - 24);
		ph = moderator ? 254 : 220;
		left = vw / 2 - pw / 2;
		top = Math.max(12, vh / 2 - ph / 2);
	}

	private int boxY(int i) {
		return top + 60 + i * 38;
	}

	@Override
	protected void init() {
		super.init();
		String[] kept = name != null ? new String[] {value(name), value(address), value(about)}
			: editing != null ? new String[] {editing.name(), editing.address(), editing.description()}
			: new String[] {"", "", ""};
		int w = pw - PAD * 2;
		name = field(left + PAD, boxY(0), w, 40, "Like: Steve's Survival", kept[0]);
		address = field(left + PAD, boxY(1), w, 253, "Like: play.example.com", kept[1]);
		about = field(left + PAD, boxY(2), w, 200, "What players find there (you can leave this out)", kept[2]);
		setInitialFocus(name);
	}

	private static String value(EditBox box) {
		return box == null ? "" : box.getValue();
	}

	@Override
	protected String subtitle() {
		if (editing != null) return "A new address has to answer, like a new server.";
		return moderator ? "Pick where it shows. It has to be online." : "It has to be online: Server Discovery checks that it answers.";
	}

	@Override
	protected void back(GuiGraphicsExtractor g, float in) {
		String[] labels = {"Name", "Address", "What's it like?"};
		for (int i = 0; i < labels.length; i++) {
			Look.text(g, this.font, labels[i], left + PAD, boxY(i) - 12, Look.fade(Look.MUTED, in), Look.BOLD);
		}
		if (moderator) Look.text(g, this.font, "Where it shows", left + PAD, boxY(3) - 12, Look.fade(Look.MUTED, in), Look.BOLD);
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, float in) {
		int by = top + ph - 26;
		if (moderator) {
			// like the lobby's pills: the chosen one lit
			int px = left + PAD;
			button(g, "Featured", px, boxY(3), 80, popular ? Look.CHOSEN_KIND : Look.PLAIN_KIND, mx, my, in, () -> popular = true);
			button(g, "From players", px + 86, boxY(3), 96, popular ? Look.PLAIN_KIND : Look.CHOSEN_KIND, mx, my, in, () -> popular = false);
		}
		if (problem != null) {
			Look.wrapped(g, this.font, problem, left + PAD, boxY(moderator ? 4 : 3) - 10, pw - PAD * 2, Look.fade(Look.RED, in));
		}
		String go = editing != null ? (sending ? "Saving…" : "Save") : (sending ? "Checking it…" : "Add it");
		button(g, go, left + PAD, by, 100, sending ? Look.OFF_KIND : Look.ACCENT_KIND, mx, my, in, this::send);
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
		Boolean where = moderator ? popular : null;
		if (editing != null) {
			// only what changed goes, so an unchanged address isn't pinged again
			String id = editing.id();
			String newName = n.equals(editing.name()) ? null : n;
			String newAddress = a.equalsIgnoreCase(editing.address()) ? null : a;
			String newAbout = d.equals(editing.description()) ? null : d;
			Boolean newPopular = popular == editing.popular() ? null : popular;
			Api.later(() -> Api.edit(id, newName, newAddress, newAbout, newPopular), server -> {
				sending = false;
				list.edited(server);
				Mc.setScreen(list);
			}, why -> {
				sending = false;
				problem = why;
			});
			return;
		}
		Api.later(() -> Api.add(n, a, d, where), server -> {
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
