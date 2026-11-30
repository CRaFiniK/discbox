package dev.danik.discbox.client;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Выпадающее меню: подписи с действиями, подсветка под курсором и закрытие по
 * клику мимо.
 *
 * <p>Один класс на все меню экрана — сервис, настройки и правый клик по треку:
 * геометрия, попадание мыши и отрисовка больше не дублируются по экрану.</p>
 */
final class ContextMenu {
	/** Пункт 20 px — как строки их списков. */
	private static final int ROW_H = 20;
	/** Отступ пунктов от рамки меню: текст не лежит на контуре. */
	private static final int PAD = 2;
	private static final int MIN_W = 96;

	/** Пункт меню: подпись и что выполнить. */
	record Item(String label, Runnable action) {
	}

	private List<Item> items = List.of();
	private int x;
	private int y;
	private int w;
	private int h;
	private boolean open;
	/** Выделенный пункт (текущий сервис, играющий трек) или -1. */
	private int highlight = -1;

	boolean isOpen() {
		return open;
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

	/**
	 * Открывает меню: ширина — по самой длинной подписи, но не уже {@code minWidth}
	 * и не шире {@code maxWidth} (панель, к которой меню прижато).
	 */
	void open(Font font, int x, int y, List<Item> items, int highlight, int minWidth, int maxWidth) {
		this.items = items;
		this.highlight = highlight;
		int width = Math.max(MIN_W, minWidth);
		for (Item item : items) {
			width = Math.max(width, font.width(item.label()) + 16);
		}
		this.w = Math.min(width, Math.max(MIN_W, maxWidth));
		this.h = items.size() * ROW_H + PAD * 2;
		this.x = x;
		this.y = y;
		this.open = !items.isEmpty();
	}

	/** Двигает уже открытое меню: ширина известна только после раскладки подписей. */
	void placeAt(int x, int y) {
		this.x = x;
		this.y = y;
	}

	void close() {
		open = false;
	}

	void paint(GuiGraphicsExtractor graphics, Font font, int mouseX, int mouseY) {
		if (!open) {
			return;
		}
		// как их выпадашка: ровная рамка и плоское тело
		Theme.panel(graphics, x, y, w, h, Theme.HEADER, Theme.EDGE);
		for (int i = 0; i < items.size(); i++) {
			int rowY = y + PAD + i * ROW_H;
			boolean hovered = inside(mouseX, mouseY, x + 2, rowY, w - 4, ROW_H);
			if (hovered) {
				Theme.row(graphics, x + 1, rowY, w - 2, ROW_H, Theme.ROW_HOVER);
			}
			int color = i == highlight ? Theme.ACCENT : (hovered ? Theme.TEXT : Theme.TEXT_DIM);
			graphics.text(font, Text.fit(font, items.get(i).label(), w - 14), x + 7, rowY + (ROW_H - 8) / 2, color);
		}
	}

	int rowAt(double mouseX, double mouseY) {
		if (!open || !inside(mouseX, mouseY, x, y, w, h)) {
			return -1;
		}
		int index = (int) ((mouseY - y - PAD) / ROW_H);
		return index >= 0 && index < items.size() ? index : -1;
	}

	/** Клик: пункт выполняется, меню закрывается; клик мимо — просто закрывает. */
	boolean handleClick(double mouseX, double mouseY) {
		if (!open) {
			return false;
		}
		int row = rowAt(mouseX, mouseY);
		Item item = row < 0 ? null : items.get(row);
		open = false;
		if (item != null) {
			item.action().run();
		}
		return true;
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
