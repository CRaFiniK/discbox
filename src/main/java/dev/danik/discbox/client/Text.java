package dev.danik.discbox.client;

import dev.danik.discbox.provider.MusicProvider;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.resources.language.I18n;

/** Общие мелочи текста: локализация, обрезка по ширине и время трека. */
final class Text {
	private Text() {
	}

	/** Локализованная строка по ключу — для текста, который рисуем вручную. */
	static String tr(String key, Object... args) {
		return I18n.get(key, args);
	}

	/** Локализованное название сервиса для шапки и списка выбора. */
	static String provider(MusicProvider provider) {
		return provider == null ? "" : tr(provider.displayKey());
	}

	/**
	 * Заголовок блока как у IntegrationMod: тот же шрифт в 1.5×, без тени.
	 * Масштаб тот же, поэтому шапки наших экранов читаются их шапками.
	 */
	static void title(GuiGraphicsExtractor graphics, Font font, String text, int x, int y, int color) {
		scaled(graphics, font, text, x, y, 1.5f, color);
	}

	/**
	 * Текст в заданном масштабе от левого верхнего угла. Ширина строки тоже
	 * растёт, поэтому обрезать её надо по {@code maxWidth / scale}.
	 */
	static void scaled(GuiGraphicsExtractor graphics, Font font, String text, int x, int y,
			float scale, int color) {
		scaled(graphics, font, text, x, y, scale, color, false);
	}

	/** То же, но с тенью: заливка караоке рисуется с ней, подложка — без. */
	static void scaled(GuiGraphicsExtractor graphics, Font font, String text, int x, int y,
			float scale, int color, boolean shadow) {
		graphics.pose().pushMatrix();
		graphics.pose().translate(x, y);
		graphics.pose().scale(scale, scale);
		graphics.text(font, text, 0, 0, color, shadow);
		graphics.pose().popMatrix();
	}

	/** Обрезает строку по ширине и добавляет «…», если она не влезла. */
	static String fit(Font font, String text, int maxWidth) {
		if (text == null || text.isEmpty() || maxWidth <= 0) {
			return text == null ? "" : text;
		}
		if (font.width(text) <= maxWidth) {
			return text;
		}
		int end = text.length();
		while (end > 1 && font.width(text.substring(0, end) + "…") > maxWidth) {
			end--;
		}
		return text.substring(0, end) + "…";
	}

	/** Размер в «12.4 MB» — для строки кэша. */
	static String size(long bytes) {
		if (bytes < 1024) {
			return bytes + " B";
		}
		double kilobytes = bytes / 1024.0;
		if (kilobytes < 1024) {
			return String.format("%.0f KB", kilobytes);
		}
		return String.format("%.1f MB", kilobytes / 1024.0);
	}

	/** Секунды в «м:сс». */
	static String time(double seconds) {
		long total = (long) Math.max(0, seconds);
		return String.format("%d:%02d", total / 60, total % 60);
	}
}
