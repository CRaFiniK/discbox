package dev.danik.discbox.client;

import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.resources.Identifier;

import java.util.List;

/**
 * Прокручиваемый список треков: подложка, строки с мини-обложкой, сердечком и
 * длительностью, бегунок и подсказка для пустого списка.
 *
 * <p>Вынесен из {@link DiscboxScreen}, чтобы правки списка (строки, попадания
 * мыши, прокрутка) не трогали транспорт и шапку экрана.</p>
 */
final class TrackList {
	static final int ROW_H = 15;
	private static final int ROW_COVER = 11;
	/** Отступ контента строки от правого края, когда показан бегунок. */
	private static final int SCROLLBAR_GUTTER = 10;
	/** Обычный отступ контента строки от правого края списка. */
	private static final int ROW_RIGHT_PAD = 4;

	private int x;
	private int y;
	private int w;
	private int h;
	private int visibleRows;
	private int scroll;

	/** Раскладывает список в заданном прямоугольнике и подгоняет число строк. */
	void layout(int x, int y, int w, int availableHeight) {
		this.x = x;
		this.y = y;
		this.w = w;
		this.visibleRows = Math.max(2, availableHeight / ROW_H);
		this.h = visibleRows * ROW_H;
	}

	int x() {
		return x;
	}

	int y() {
		return y;
	}

	int width() {
		return w;
	}

	int height() {
		return h;
	}

	int scroll() {
		return scroll;
	}

	void scrollTo(int value, int size) {
		scroll = clamp(value, size);
	}

	void scrollBy(int delta, int size) {
		scroll = clamp(scroll + delta, size);
	}

	/** Экранная Y строки видимого диапазона. */
	int rowY(int row) {
		return y + (row - scroll) * ROW_H;
	}

	/** Индекс трека под курсором или -1. */
	int rowAt(double mouseX, double mouseY, int size) {
		if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) {
			return -1;
		}
		int index = scroll + (int) ((mouseY - y) / ROW_H);
		return index >= 0 && index < size ? index : -1;
	}

	void draw(GuiGraphicsExtractor graphics, Font font, List<MusicTrack> tracks, MusicTrack current,
			double mouseX, double mouseY, String emptyText) {
		scroll = clamp(scroll, tracks.size());
		// тёмный «слот» пака: тело списка утоплено в панель на 1 px рамки
		Theme.panel(graphics, x, y, w, h, Theme.TRACK, Theme.SHADOW);
		boolean scrollable = tracks.size() > visibleRows;
		// справа оставляем полосу под бегунок: иначе он ложится на время и сердечко
		int contentRight = contentRight(tracks.size());

		graphics.enableScissor(x, y, x + w, y + h);
		for (int row = 0; row < visibleRows; row++) {
			int index = scroll + row;
			if (index < 0 || index >= tracks.size()) {
				break;
			}
			MusicTrack track = tracks.get(index);
			int rowY = rowY(index);
			boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= rowY && mouseY < rowY + ROW_H - 2;
			boolean playing = track.equals(current);

			// подсветка строки — тоже со скруглением и отступом от края списка: прямоугольная
			// плашка на первой/последней строке вылезала углами за скруглённый фон
			if (playing) {
				Theme.rounded(graphics, x + 2, rowY + 1, w - 4, ROW_H - 3, Theme.ROW_PLAYING);
				// метка играющего трека — короткая полоска целиком внутри подсветки
				Theme.rounded(graphics, x + 4, rowY + 4, 2, ROW_H - 9, Theme.ACCENT);
			} else if (hovered) {
				Theme.rounded(graphics, x + 2, rowY + 1, w - 4, ROW_H - 3, Theme.ROW_HOVER);
			}

			int durationWidth = font.width(track.durationText());
			boolean liked = Favorites.contains(track);
			int durationX = contentRight - durationWidth;
			int heartX = durationX - 10;

			// мини-обложка трека внутри скруглённой подложки: картинка лежит на
			// 1 px отступа, поэтому её квадратные углы не выходят на скругление.
			// Левый край один для всех строк — иначе у играющего трека колонка рваная
			int coverX = x + 5;
			int coverY = rowY + 1;
			// мини-обложка в такой же рамке, как слоты пака: светлый контур и тёмное поле
			Theme.rounded(graphics, coverX, coverY, ROW_COVER, ROW_COVER, Theme.alpha(Theme.BORDER, 0.4f));
			graphics.fill(coverX + 1, coverY + 1, coverX + ROW_COVER - 1, coverY + ROW_COVER - 1, Theme.TRACK);
			Identifier art = CoverArt.thumb(track);
			if (art != null) {
				graphics.blit(art, coverX + 1, coverY + 1, coverX + ROW_COVER - 1, coverY + ROW_COVER - 1,
						0f, 1f, 0f, 1f);
			}

			int textX = coverX + ROW_COVER + 4;
			// ширину считаем от сердечка, а не от края списка: иначе на узкой панели
			// длинное название заезжало под сердечко
			int textWidth = Math.max(20, heartX - 8 - textX);
			graphics.text(font, Text.fit(font, track.displayLine(), textWidth), textX, rowY + 3,
					playing ? Theme.ACCENT : Theme.TEXT);
			graphics.text(font, track.durationText(), durationX, rowY + 3, Theme.TEXT_FAINT);
			Icons.heart(graphics, heartX, rowY + ROW_H / 2 - 1,
					liked ? Theme.ACCENT : (hovered ? Theme.TEXT_DIM : Theme.TEXT_FAINT));
		}
		graphics.disableScissor();

		if (tracks.isEmpty()) {
			graphics.text(font, emptyText, x + 6, y + 4, Theme.TEXT_FAINT);
		}

		if (scrollable) {
			// бегунок держим внутри скруглённого фона списка, а не у самого края
			int barHeight = Math.max(12, (h - 8) * visibleRows / tracks.size());
			int barY = y + 4 + (int) Math.round((h - 8 - barHeight)
					* scroll / (double) Math.max(1, tracks.size() - visibleRows));
			Theme.rounded(graphics, x + w - 6, barY, 3, barHeight, Theme.alpha(Theme.BORDER, 0.75f));
		}
	}

	/** Правый край текста строки: с запасом под бегунок, когда список прокручивается. */
	private int contentRight(int size) {
		return x + w - (size > visibleRows ? SCROLLBAR_GUTTER : ROW_RIGHT_PAD);
	}

	/** Левый край зоны клика по сердечку — по той же геометрии, что и отрисовка. */
	int heartZoneX(int durationWidth, int size) {
		return contentRight(size) - durationWidth - 15;
	}

	private int clamp(int value, int size) {
		return Math.max(0, Math.min(value, Math.max(0, size - visibleRows)));
	}
}
