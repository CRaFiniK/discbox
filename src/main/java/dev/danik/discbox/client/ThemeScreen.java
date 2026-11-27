package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.audio.AudioCache;
import dev.danik.discbox.config.DiscboxConfig;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.LinkedHashMap;
import java.util.List;

/**
 * Настройка цветов мода: слева список элементов палитры, справа ползунки R/G/B
 * выбранного цвета. Экран сам нарисован текущей темой, поэтому результат виден
 * сразу, без «применить».
 *
 * <p>Цвета хранятся в конфиге как RGB (без альфы): прозрачность полей задаёт
 * сам мод, иначе можно было бы сделать панель просвечивающей и сломать маску
 * кнопок. Изменения сохраняются при отпускании ползунка и при закрытии.</p>
 */
final class ThemeScreen extends Screen {
	private static final int PANEL_W = 372;
	private static final int PANEL_H = 250;
	private static final int PAD = 8;
	private static final int ROW_H = 15;
	private static final int LEFT_BUTTON = 1;
	private static final int SLIDER_H = 6;
	private static final int SLIDER_STEP = 22;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;

	private int listX;
	private int listY;
	private int listW;
	private int sliderX;
	private int sliderW;
	private int sliderTop;

	/** Индекс выбранного цвета в {@link Theme#names()}. */
	private int selected;
	/** Какая составляющая тянется мышью: 0 — R, 1 — G, 2 — B, -1 — ничего. */
	private int dragging = -1;
	/** Поле HEX: цвет можно вписать точно, а не только подобрать ползунками. */
	private EditBox hexField;
	/** Размер кэша: считается при открытии и после очистки, а не каждый кадр. */
	private int cacheFiles;
	private long cacheBytes;

	ThemeScreen() {
		super(Component.translatable("discbox.theme.title"));
	}

	@Override
	protected void init() {
		panelW = Math.min(PANEL_W, width - 8);
		panelH = Math.min(PANEL_H, height - 8);
		panelX = Math.max(4, (width - panelW) / 2);
		panelY = Math.max(4, (height - panelH) / 2);

		listX = panelX + PAD;
		listY = panelY + 30;
		listW = 150;

		sliderX = panelX + 190;
		// запас справа — под число 0..255 рядом с ползунком
		sliderW = Math.max(60, panelW - (sliderX - panelX) - PAD - 26);
		sliderTop = panelY + 92;

		addRenderableOnly(this::paint);

		hexField = new EditBox(font, sliderX + 42, panelY + 29, 76, 16,
				Component.translatable("discbox.theme.hex"));
		hexField.setMaxLength(7);
		hexField.setValue(Theme.hex(Theme.get(Theme.names().get(selected))));
		hexField.setResponder(text -> {
			if (text != null && (text.startsWith("#") ? text.length() == 7 : text.length() == 6)) {
				applyHex();
			}
		});
		addRenderableWidget(hexField);

		int buttonW = 80;
		int buttonY = panelY + panelH - PAD - 18;
		addRenderableWidget(IconButton.of(panelX + PAD, buttonY, buttonW, 18, IconButton.Glyph.NONE,
				Component.translatable("discbox.button.reset"), IconButton.Tone.SECONDARY, button -> reset()));
		addRenderableWidget(IconButton.of(panelX + PAD + buttonW + 6, buttonY, buttonW, 18,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.clearCache"),
				IconButton.Tone.SECONDARY, button -> clearCache()));
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - buttonW, buttonY, buttonW, 18,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.done"),
				IconButton.Tone.SECONDARY, button -> onClose()));

		// обход каталога кэша — не бесплатная операция, поэтому один раз на открытие
		refreshCacheInfo();
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		Theme.panel(graphics, panelX, panelY, panelW, panelH, Theme.BG, Theme.BORDER);
		Theme.divider(graphics, panelX, panelY + 24, panelW);

		graphics.text(font, Text.tr("discbox.theme.title"), panelX + PAD, panelY + 9, Theme.ACCENT, true);
		graphics.text(font, Text.tr("discbox.theme.hint"), panelX + PAD + 52, panelY + 11, Theme.TEXT_FAINT);

		drawList(graphics, mouseX, mouseY);
		drawEditor(graphics);

		// кэш треков: видно, сколько он занимает, и можно очистить
		graphics.text(font, Text.fit(font, cacheText(), panelW - PAD * 2), panelX + PAD,
				panelY + panelH - 40, Theme.TEXT_FAINT);
	}

	/** «Кэш треков: 12 файлов · 84.3 MB». */
	private String cacheText() {
		return Text.tr("discbox.cache.info", cacheFiles, Text.size(cacheBytes));
	}

	/** Очистка кэша: следующий запуск трека снова пойдёт в сеть. */
	private void clearCache() {
		AudioCache.get().clear();
		refreshCacheInfo();
	}

	private void refreshCacheInfo() {
		AudioCache cache = AudioCache.get();
		cacheFiles = cache.count();
		cacheBytes = cache.bytes();
	}

	private void drawList(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		List<String> names = Theme.names();
		for (int i = 0; i < names.size(); i++) {
			int rowY = listY + i * ROW_H;
			boolean hovered = inside(mouseX, mouseY, listX, rowY, listW, ROW_H - 1);
			boolean active = i == selected;
			if (active || hovered) {
				graphics.fill(listX - 2, rowY, listX + listW + 2, rowY + ROW_H - 1,
						active ? Theme.alpha(Theme.ACCENT, 0.16f) : Theme.ROW_HOVER);
			}
			int rgb = Theme.get(names.get(i));
			graphics.fill(listX + 1, rowY + 3, listX + 10, rowY + 12, 0x40000000 | rgb);
			graphics.text(font, Text.tr("discbox.theme." + names.get(i)), listX + 16, rowY + 3,
					active ? Theme.ACCENT : Theme.TEXT_DIM);
		}
	}

	private void drawEditor(GuiGraphicsExtractor graphics) {
		String name = Theme.names().get(selected);
		int rgb = Theme.get(name);

		// крупный образец цвета и его HEX: видно, что именно настраивается
		Theme.panel(graphics, sliderX, panelY + 28, 34, 34, 0xFF000000 | rgb, Theme.BORDER);
		graphics.text(font, Text.tr("discbox.theme." + name),
				sliderX + 42, panelY + 51, Theme.TEXT_FAINT);

		String[] labels = {"R", "G", "B"};
		int[] colors = {0xFFD05A5A, 0xFF62C462, 0xFF5A8AD0};
		for (int channel = 0; channel < 3; channel++) {
			int y = sliderTop + channel * SLIDER_STEP;
			int value = (rgb >> (16 - channel * 8)) & 0xFF;
			graphics.text(font, labels[channel], sliderX, y - 1, Theme.TEXT_FAINT);
			Theme.bar(graphics, sliderX + 12, y, sliderW, SLIDER_H, value / 255f,
					colors[channel], Theme.TRACK, true);
			String number = Integer.toString(value);
			graphics.text(font, number, sliderX + 14 + sliderW, y - 1, Theme.TEXT_DIM);
		}

		graphics.text(font, Text.tr("discbox.theme.preview"), sliderX, panelY + 150, Theme.TEXT_FAINT);
		drawPreview(graphics, sliderX, panelY + 162, sliderW + 20, 42);
	}

	/** Мини-плеер: показывает, как палитра выглядит в самом интерфейсе. */
	private void drawPreview(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		Theme.panel(graphics, x, y, w, h, Theme.BG, Theme.BORDER);
		graphics.text(font, "discbox", x + 6, y + 6, Theme.ACCENT, true);
		// обложка-заглушка в такой же рамке, как настоящие обложки
		Theme.panel(graphics, x + 6, y + 17, 18, 18, Theme.TRACK, Theme.alpha(Theme.BORDER, 0.6f));
		graphics.text(font, Text.fit(font, Text.tr("discbox.theme.preview.track"), w - 32),
				x + 28, y + 18, Theme.TEXT);
		graphics.text(font, Text.tr("discbox.theme.preview.artist"), x + 28, y + 28, Theme.TEXT_DIM);
		Theme.bar(graphics, x + 6, y + 34, w - 12, 4, 0.45f, Theme.ACCENT, Theme.TRACK, false);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}

		List<String> names = Theme.names();
		for (int i = 0; i < names.size(); i++) {
			int rowY = listY + i * ROW_H;
			if (inside(event.x(), event.y(), listX, rowY, listW, ROW_H - 1)) {
				selected = i;
				syncHex();
				return true;
			}
		}

		for (int channel = 0; channel < 3; channel++) {
			int y = sliderTop + channel * SLIDER_STEP;
			if (inside(event.x(), event.y(), sliderX, y - 6, sliderW + 20, SLIDER_H + 12)) {
				dragging = channel;
				applyChannel(event.x(), channel);
				return true;
			}
		}

		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (dragging >= 0) {
			applyChannel(event.x(), dragging);
			return true;
		}
		return super.mouseDragged(event, dragX, dragY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		if (dragging >= 0) {
			dragging = -1;
			save();
			return true;
		}
		return super.mouseReleased(event);
	}

	@Override
	public void onClose() {
		save();
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	// ---------------------------------------------------------------- действия

	private void applyChannel(double mouseX, int channel) {
		float fraction = (float) Math.max(0.0, Math.min(1.0, (mouseX - (sliderX + 12)) / (double) sliderW));
		int value = Math.round(fraction * 255f);
		String name = Theme.names().get(selected);
		int rgb = Theme.get(name);
		int r = (rgb >> 16) & 0xFF;
		int g = (rgb >> 8) & 0xFF;
		int b = rgb & 0xFF;
		switch (channel) {
			case 0 -> r = value;
			case 1 -> g = value;
			default -> b = value;
		}
		Theme.set(name, (r << 16) | (g << 8) | b);
		syncHex();
	}

	/** Применяет значение из поля HEX; мусор в поле оставляет цвет как был. */
	private void applyHex() {
		if (hexField == null) {
			return;
		}
		String name = Theme.names().get(selected);
		Theme.set(name, Theme.parseHex(hexField.getValue(), Theme.get(name)));
	}

	/** Показывает текущий цвет выбранного элемента в поле HEX. */
	private void syncHex() {
		if (hexField != null) {
			hexField.setValue(Theme.hex(Theme.get(Theme.names().get(selected))));
		}
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		if (hexField != null && hexField.isFocused() && event.key() == InputConstants.KEY_RETURN) {
			applyHex();
			save();
			syncHex();
			return true;
		}
		return super.keyPressed(event);
	}

	private void reset() {
		Theme.reset();
		syncHex();
		save();
	}

	private void save() {
		DiscboxConfig config = DiscboxConfig.get();
		config.theme = new LinkedHashMap<>(Theme.snapshot());
		config.save();
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
