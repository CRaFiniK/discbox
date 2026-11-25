package dev.danik.discbox.client;

import net.minecraft.client.gui.Font;

/** Общие мелочи текста: обрезка по ширине и время трека. */
final class Text {
	private Text() {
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

	/** Секунды в «м:сс». */
	static String time(double seconds) {
		long total = (long) Math.max(0, seconds);
		return String.format("%d:%02d", total / 60, total % 60);
	}
}
