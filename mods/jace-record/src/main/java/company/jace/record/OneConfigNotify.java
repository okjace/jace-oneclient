package company.jace.record;

import org.polyfrost.oneconfig.api.notifications.v1.NotificationType;
import org.polyfrost.oneconfig.api.notifications.v1.Notifications;

/** OneConfig's notifications; only loaded when OneConfig is there (see OneConfigPage). */
final class OneConfigNotify {
	private OneConfigNotify() {}

	static void send(String title, String text, boolean problem, String[] labels, Runnable[] actions) {
		Notifications.Builder b = new Notifications.Builder(title, text)
				.type(problem ? NotificationType.ERROR : actions != null && actions.length > 0 ? NotificationType.SUCCESS : NotificationType.INFO)
				.duration(problem ? 7000L : actions != null && actions.length > 0 ? 6000L : 4000L);
		if (actions != null) {
			for (int i = 0; i < actions.length; i++) b.action(labels[i], OneConfigPage.onGame(actions[i]));
		}
		b.send();
	}
}
