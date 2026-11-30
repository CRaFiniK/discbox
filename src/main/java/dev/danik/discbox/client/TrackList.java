package dev.danik.discbox.client;

import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Прокручиваемый список треков: подложка, строки с мини-обложкой, сердечком и
 * длительностью, бегунок и подсказка для пустого списка.
 *
 * <p>Вынесен из {@link DiscboxScreen}, чтобы правки списка (строки, попадания
 * мыши, прокрутка) не трогали транспорт и шапку экрана.</p>
 */
final class TrackList {
	/**
	 * Строка 24 px: обложка, название и автор в две строки. Было 20 px, и
	 * подписи жались к краям, а исполнитель терялся в длинном названии.
	 */
	static final int ROW_H = 24;
	private static final int ROW_COVER = 16;
	/** Отступ контента строки от правого края, когда показан бегунок. */
	private static final int SCROLLBAR_GUTTER = 10;
	/** Обычный отступ контента строки от правого края списка. */
	private static final int ROW_RIGHT_PAD = 4;
	/**
	 * Отступ строк от рамки списка: рамка панели — 1 px контура и 1 px тёмной
	 * грани, поэтому содержимое начинается глубже, иначе первая строка ложится
	 * на саму рамку.
	 */
	private static final int INSET = 3;

	private int x;
	private int y;
	private int w;
	private int h;
	private int visibleRows;
	private int scroll;
	/** Строка «Показать ещё» под списком: её место резервируется при раскладке. */
	private int footerY;
	private boolean footer;
	/** Тёмная подложка списка: в меню IntegrationMod её нет, строки лежат на фоне. */
	private boolean well = true;
	/** Тонкая рамка вокруг списка без заливки: держит треки в общем блоке. */
	private boolean frame;

	/** Подложка включается и выключается без пересоздания списка. */
	void setWell(boolean value) {
		this.well = value;
	}

	void setFrame(boolean value) {
		this.frame = value;
	}

	/** Раскладывает список в заданном прямоугольнике и подгоняет число строк. */
	void layout(int x, int y, int w, int availableHeight) {
		layout(x, y, w, availableHeight, false);
	}

	/**
	 * То же, но с местом под строку «Показать ещё»: она занимает одну строку
	 * списка, поэтому треки не наезжают на неё при прокрутке.
	 */
	void layout(int x, int y, int w, int availableHeight, boolean withFooter) {
		this.x = x;
		this.y = y;
		this.w = w;
		this.footer = withFooter;
		int rows = Math.max(1, (availableHeight - INSET * 2) / ROW_H);
		this.visibleRows = Math.max(1, withFooter ? rows - 1 : rows);
		// подложка тянется до низа отведённого места, а не обрывается на
		// последней целой строке: иначе под списком оставалась дыра в строку
		this.h = withFooter ? availableHeight - ROW_H : availableHeight;
		this.footerY = y + h;
	}

	/** Попал ли курсор в строку «Показать ещё». */
	boolean footerHit(double mouseX, double mouseY) {
		return footer && mouseX >= x && mouseX < x + w
				&& mouseY >= footerY && mouseY < footerY + ROW_H;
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
		return contentTop() + (row - scroll) * ROW_H;
	}

	/** Верх содержимого списка — внутри рамки, а не по её краю. */
	private int contentTop() {
		return y + INSET;
	}

	/** Индекс трека под курсором или -1. */
	int rowAt(double mouseX, double mouseY, int size) {
		if (mouseX < x || mouseX >= x + w || mouseY < y || mouseY >= y + h) {
			return -1;
		}
		int index = scroll + (int) ((mouseY - contentTop()) / ROW_H);
		return index >= 0 && index < size ? index : -1;
	}

	void draw(GuiGraphicsExtractor graphics, Font font, List<MusicTrack> tracks, MusicTrack current,
			double mouseX, double mouseY, String emptyText) {
		scroll = clamp(scroll, tracks.size());
		// тёмный «слот» пака: тело списка утоплено в панель
		if (well) {
			Theme.well(graphics, x, y, w, h);
		} else if (frame) {
			// только контур: фон остаётся фоном меню, без чёрной заливки
			graphics.fill(x, y, x + w, y + 1, Theme.BORDER);
			graphics.fill(x, y + h - 1, x + w, y + h, Theme.BORDER);
			graphics.fill(x, y, x + 1, y + h, Theme.BORDER);
			graphics.fill(x + w - 1, y, x + w, y + h, Theme.BORDER);
		}
		boolean scrollable = tracks.size() > visibleRows;
		// справа оставляем полосу под бегунок: иначе он ложится на время и сердечко
		int contentRight = contentRight(tracks.size());

		graphics.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
		for (int row = 0; row < visibleRows; row++) {
			int index = scroll + row;
			if (index < 0 || index >= tracks.size()) {
				break;
			}
			MusicTrack track = tracks.get(index);
			int rowY = rowY(index);
			boolean hovered = mouseX >= x && mouseX < x + w && mouseY >= rowY && mouseY < rowY + ROW_H;
			boolean playing = track.equals(current);

			// подсветка от края до края: у IntegrationMod строки плоские
			if (playing) {
				Theme.row(graphics, x, rowY, w, ROW_H, Theme.ROW_PLAYING);
				// метка играющего трека — короткая полоска целиком внутри подсветки
				graphics.fill(x + 4, rowY + 4, x + 6, rowY + ROW_H - 5, Theme.ACCENT);
			} else if (hovered) {
				Theme.row(graphics, x, rowY, w, ROW_H, Theme.ROW_HOVER);
			}

			int durationWidth = font.width(track.durationText());
			boolean liked = Favorites.contains(track);
			int durationX = contentRight - durationWidth;
			int heartX = durationX - 10;

			// мини-обложка трека внутри подложки: картинка лежит на 1 px отступа,
			// поэтому её квадратные углы не выходят на рамку. Левый край один для
			// всех строк — иначе у играющего трека колонка рваная
			int coverX = x + 5;
			int coverY = rowY + (ROW_H - ROW_COVER) / 2;
			Theme.cover(graphics, CoverArt.thumb(track), coverX, coverY, ROW_COVER,
					Theme.alpha(Theme.BORDER, 0.4f), Theme.TRACK, 0);

			int textX = coverX + ROW_COVER + 6;
			// ширину считаем от сердечка, а не от края списка: иначе на узкой панели
			// длинное название заезжало под сердечко
			int textWidth = Math.max(20, heartX - 8 - textX);
			// название и автор — в две строки: на 24 px помещаются оба, и строка
			// читается как карточка трека, а не как одна длинная подпись
			boolean hasArtist = !track.artists().isBlank();
			int titleY = rowY + (hasArtist ? 4 : (ROW_H - 8) / 2);
			graphics.text(font, Text.fit(font, track.title(), textWidth), textX, titleY,
					playing ? Theme.ACCENT : Theme.TEXT);
			if (hasArtist) {
				graphics.text(font, Text.fit(font, track.artists(), textWidth), textX, rowY + 13,
						Theme.caption(Theme.TEXT_DIM));
			}
			graphics.text(font, track.durationText(), durationX, titleY, Theme.caption(Theme.TEXT_WELL));
			Icons.heart(graphics, heartX, rowY + ROW_H / 2 - 1,
					liked ? Theme.ACCENT : (hovered ? Theme.TEXT_DIM : Theme.TEXT_FAINT));
		}
		graphics.disableScissor();

		if (tracks.isEmpty()) {
			graphics.text(font, emptyText, x + 6, contentTop() + (ROW_H - 8) / 2, Theme.TEXT_WELL);
		}

		if (scrollable) {
			// бегунок держим внутри поля списка, а не у самого края
			int barHeight = Math.max(12, (h - INSET * 3) * visibleRows / tracks.size());
			int barY = contentTop() + 1 + (int) Math.round((h - INSET * 3 - barHeight)
					* scroll / (double) Math.max(1, tracks.size() - visibleRows));
			graphics.fill(x + w - 6, barY, x + w - 3, barY + barHeight, Theme.alpha(Theme.BORDER, 0.75f));
		}
	}

	/** Строка «Показать ещё»: подсказка, что тот же запрос можно повторить. */
	void drawFooter(GuiGraphicsExtractor graphics, Font font, String label, double mouseX, double mouseY) {
		if (!footer) {
			return;
		}
		boolean hovered = footerHit(mouseX, mouseY);
		if (hovered) {
			Theme.row(graphics, x, footerY, w, ROW_H, Theme.ROW_HOVER);
		}
		graphics.text(font, Text.fit(font, label, w - 12), x + 6, footerY + (ROW_H - 8) / 2,
				hovered ? Theme.TEXT : Theme.TEXT_WELL);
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
