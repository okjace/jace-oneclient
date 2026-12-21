package company.jace.discovery;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import com.mojang.blaze3d.platform.InputConstants;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

/** Report a server: why, and a few words if the player wants. The report goes to Jace. */
final class ReportScreen extends Window {
	private final DiscoveryScreen list;
	private final Api.Entry server;
	private final List<Map.Entry<String, String>> reasons;
	private String reason;
	private EditBox details;
	private String problem;
	private boolean sending;

	ReportScreen(DiscoveryScreen list, Api.Entry server, Map<String, String> reasons) {
		super("Report " + server.name(), list);
		this.list = list;
		this.server = server;
		this.reasons = new ArrayList<>(reasons.entrySet());
	}

	@Override
	protected void layout() {
		pw = Math.min(360, this.width - 24);
		int rows = (reasons.size() + 1) / 2;
		ph = 50 + 12 + rows * 22 + 16 + 18 + 30 + 34;
		left = this.width / 2 - pw / 2;
		top = Math.max(12, this.height / 2 - ph / 2);
	}

	private int reasonsY() {
		return top + 56;
	}

	private int detailsY() {
		return reasonsY() + (reasons.size() + 1) / 2 * 22 + 16;
	}

	@Override
	protected void init() {
		super.init();
		String kept = details == null ? "" : details.getValue();
		details = new EditBox(this.font, left + PAD, detailsY(), pw - PAD * 2, 18, Component.literal("More about it"));
		details.setMaxLength(300);
		details.setHint(Component.literal("Say more if you want (you can leave this out)"));
		details.setValue(kept);
		addRenderableWidget(details);
	}

	@Override
	protected String subtitle() {
		return server.address();
	}

	@Override
	protected void back(GuiGraphicsExtractor g, float in) {
		g.text(this.font, "Why are you reporting it?", left + PAD, reasonsY() - 12, Look.fade(Look.MUTED, in), false);
		g.text(this.font, "More about it", left + PAD, detailsY() - 11, Look.fade(Look.MUTED, in), false);
	}

	@Override
	protected void front(GuiGraphicsExtractor g, double mx, double my, float in) {
		int half = (pw - PAD * 2 - 6) / 2;
		for (int i = 0; i < reasons.size(); i++) {
			Map.Entry<String, String> r = reasons.get(i);
			int x = left + PAD + (i % 2) * (half + 6);
			int y = reasonsY() + (i / 2) * 22;
			boolean chosen = r.getKey().equals(reason);
			button(g, clip(r.getValue(), half - 8), x, y, half, chosen ? Look.CHOSEN_KIND : Look.PLAIN_KIND, mx, my, in,
				() -> reason = r.getKey());
		}
		int ny = detailsY() + 24;
		String note = problem != null ? problem : "Jace looks at every report and decides if the server stays.";
		Look.wrapped(g, this.font, note, left + PAD, ny, pw - PAD * 2, Look.fade(problem != null ? Look.RED : Look.DIM, in));
		int by = top + ph - 26;
		boolean ready = reason != null && !sending;
		button(g, sending ? "Sending…" : "Send report", left + PAD, by, 100, ready ? Look.ACCENT_KIND : Look.OFF_KIND, mx, my, in,
			this::send);
		button(g, "Cancel", left + PAD + 106, by, 80, Look.PLAIN_KIND, mx, my, in, this::onClose);
	}

	private void send() {
		if (sending || reason == null) return;
		sending = true;
		problem = null;
		String why = reason;
		String more = details.getValue().strip();
		Api.later(() -> {
			Api.report(server.id(), why, more);
			return true;
		}, ok -> {
			sending = false;
			list.reportedOne(server);
			Mc.setScreen(list);
		}, failed -> {
			sending = false;
			problem = failed;
		});
	}

	@Override
	public boolean keyPressed(KeyEvent key) {
		if ((key.key() == InputConstants.KEY_RETURN || key.key() == InputConstants.KEY_NUMPADENTER) && reason != null) {
			send();
			return true;
		}
		return super.keyPressed(key);
	}
}
