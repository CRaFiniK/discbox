package dev.danik.discbox.util;

import net.minecraft.util.Util;

import java.awt.Desktop;
import java.io.IOException;
import java.net.URI;

/**
 * Открывает ссылку в системном браузере. Нужно для входа в Spotify: OAuth
 * по PKCE требует, чтобы пользователь сам разрешил доступ на сайте сервиса.
 */
public final class Browser {
	private Browser() {
	}

	public static void open(String url) throws IOException {
		if (url == null || url.isBlank()) {
			return;
		}
		// сначала штатное AWT: на Windows и Linux оно само зовёт системный обработчик
		if (Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.BROWSE)) {
			try {
				Desktop.getDesktop().browse(URI.create(url));
				return;
			} catch (Exception unsupported) {
				// в игре AWT иногда недоступен — тогда пробуем системную команду
			}
		}
		ProcessBuilder builder = switch (Util.getPlatform()) {
			case WINDOWS -> new ProcessBuilder("rundll32", "url.dll,FileProtocolHandler", url);
			case OSX -> new ProcessBuilder("open", url);
			default -> new ProcessBuilder("xdg-open", url);
		};
		builder.redirectErrorStream(true);
		builder.redirectOutput(ProcessBuilder.Redirect.DISCARD);
		builder.start();
	}
}
