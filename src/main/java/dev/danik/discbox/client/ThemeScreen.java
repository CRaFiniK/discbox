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
 * Настройка цветов мода: слева готовые палитры и список пяти настраиваемых
 * цветов, справа образец, HEX и ползунки R/G/B. Экран сам нарисован текущей
 * темой, поэтому результат виден сразу, без «применить».
 *
 * <p>Остальные цвета интерфейса выводятся из этих пяти правилами
 * {@link Theme}, поэтому подбирать одиннадцать оттенков вручную не нужно:
 * достаточно фона, акцента, кнопок и текста — рамки, дорожки и шапка подстроятся
 * сами, а фон светлее середины включает светлую палитру.</p>
 */
final class ThemeScreen extends Screen {
	private static final int PANEL_W = 470;
	private static final int PANEL_H = 300;
	private static final int PAD = 8;
	private static final int ROW_H = 16;
	/** Плитка темы — как в их настройках: образец интерфейса и название. */
	private static final int TILE_H = 40;
	private static final int TILE_GAP = 6;
	/** Ширина колонки со списком цветов. */
	private static final int LEFT_W = 146;
	private static final int SLIDER_H = 6;
	private static final int SLIDER_STEP = 20;
	private static final int LEFT_BUTTON = 1;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;

	private int listX;
	private int listY;
	private int listW;
	private int top;

	private int editorX;
	private int editorW;
	private int sliderX;
	private int sliderW;
	private int sliderTop;
	private int previewY;
	private int previewH;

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

		top = panelY + 30;
		int buttonsY = panelY + panelH - PAD - 18;
		int contentBottom = buttonsY - 6;

		addRenderableOnly(this::paint);

		// --- сверху: четыре темы IntegrationMod во всю ширину, как у них
		listX = panelX + PAD;
		listW = Math.min(LEFT_W, (panelW - PAD * 3) / 2);
		// под плитками — список настраиваемых цветов
		listY = top + TILE_H + 10;

		// --- справа: образец и HEX выбранного цвета, под ним — каналы
		editorX = listX + listW + 12;
		editorW = panelX + panelW - PAD - editorX;
		int hexX = editorX + 22 + 8;
		int hexW = Math.max(50, Math.min(80, panelX + panelW - PAD - hexX));
		hexField = new EditBox(font, hexX, listY + 6, hexW, 16,
				Component.translatable("discbox.theme.hex"));
		hexField.setMaxLength(7);
		hexField.setValue(Theme.hex(Theme.get(Theme.names().get(selected))));
		hexField.setResponder(text -> {
			if (text != null && (text.startsWith("#") ? text.length() == 7 : text.length() == 6)) {
				applyHex();
			}
		});
		addRenderableWidget(hexField);

		sliderX = editorX + 9;
		sliderW = Math.max(40, editorW - 9 - 24);
		sliderTop = listY + 34;
		// предпросмотр занимает остаток правой колонки, но не больше высоты мини-карточки
		previewY = sliderTop + 3 * SLIDER_STEP + 10;
		previewH = Math.max(24, Math.min(56, contentBottom - previewY));

		// --- низ: сброс, кэш и выход
		int buttonW = Math.min(120, (panelW - PAD * 2 - 12) / 3);
		addRenderableWidget(IconButton.of(panelX + PAD, buttonsY, buttonW, 18, IconButton.Glyph.NONE,
				Component.translatable("discbox.button.reset"), IconButton.Tone.SECONDARY, button -> reset()));
		addRenderableWidget(IconButton.of(panelX + PAD + buttonW + 6, buttonsY, buttonW, 18,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.clearCache"),
				IconButton.Tone.SECONDARY, button -> clearCache()));
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - buttonW, buttonsY, buttonW, 18,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.done"),
				IconButton.Tone.SECONDARY, button -> onClose()));

		// обход каталога кэша — не бесплатная операция, поэтому один раз на открытие
		refreshCacheInfo();
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		Theme.panel(graphics, panelX, panelY, panelW, panelH, Theme.BG, Theme.BORDER);
		Theme.divider(graphics, panelX, panelY + 24, panelW);
		Text.title(graphics, font, Text.tr("discbox.theme.title"), panelX + PAD, panelY + 6, Theme.TITLE);
		graphics.text(font, Text.tr("discbox.theme.hint"), panelX + PAD + 44, panelY + 11, Theme.TEXT_FAINT);

		drawPresets(graphics);
		drawList(graphics, mouseX, mouseY);
		drawEditor(graphics);
	}

	/** Ширина одной плитки темы. */
	private int tileW() {
		return (panelW - PAD * 2 - TILE_GAP * 3) / 4;
	}

	private int tileX(int index) {
		return panelX + PAD + index * (tileW() + TILE_GAP);
	}

	private int tileAt(double mouseX, double mouseY) {
		if (mouseY < top || mouseY >= top + TILE_H) {
			return -1;
		}
		for (int i = 0; i < Theme.presets().size(); i++) {
			if (mouseX >= tileX(i) && mouseX < tileX(i) + tileW()) {
				return i;
			}
		}
		return -1;
	}

	/**
	 * Плитки тем — ровно как переключение тем в настройках IntegrationMod:
	 * карточка с мини-интерфейсом (шапка, боковая колонка, фон и акцентная
	 * полоска), у выбранной — акцентная рамка снаружи, название — цветом текста
	 * самой темы.
	 */
	private void drawPresets(GuiGraphicsExtractor graphics) {
		List<String> ids = Theme.presets();
		String active = Theme.presetId();
		for (int i = 0; i < ids.size(); i++) {
			String id = ids.get(i);
			int[] c = Theme.presetColors(id);
			int tx = tileX(i);
			int tw = tileW();
			boolean on = id.equals(active);
			int body = Theme.mix(c[1], c[3], 0.06f);
			int line = Theme.mix(c[1], c[3], 0.14f);
			int line2 = Theme.mix(c[1], c[3], 0.24f);
			Theme.panel(graphics, tx, top, tw, TILE_H, body, on ? c[0] : line);
			if (on) {
				// внешний контур, как их outline: видно, какая тема включена
				graphics.fill(tx - 1, top - 1, tx + tw + 1, top, c[0]);
				graphics.fill(tx - 1, top + TILE_H, tx + tw + 1, top + TILE_H + 1, c[0]);
				graphics.fill(tx - 1, top, tx, top + TILE_H, c[0]);
				graphics.fill(tx + tw, top, tx + tw + 1, top + TILE_H, c[0]);
			}
			int inner = tw - 10;
			int split = tx + 5 + inner * 3 / 10;
			graphics.fill(tx + 4, top + 4, tx + tw - 4, top + 26, line2);
			graphics.fill(tx + 5, top + 5, split, top + 25, c[2]);
			graphics.fill(split, top + 5, tx + tw - 5, top + 25, 0xFF000000 | c[1]);
			graphics.fill(tx + 9 + inner * 3 / 10, top + 19, tx + 31 + inner * 3 / 10,
					top + 22, c[0]);
			graphics.text(font, Text.fit(font, Text.tr("discbox.theme." + id), tw - 10),
					tx + 5, top + 29, c[3]);
		}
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
			// образец цвета — в такой же рамке, как обложки, чтобы светлый цвет
			// не сливался с фоном панели
			Theme.panel(graphics, listX, rowY + 2, 11, 11, 0xFF000000 | rgb, Theme.alpha(Theme.BORDER, 0.7f));
			graphics.text(font, Text.fit(font, Text.tr("discbox.theme." + names.get(i)), listW - 18),
					listX + 17, rowY + 4, active ? Theme.ACCENT : Theme.TEXT_DIM);
		}

		// размер кэша — под списком, чтобы не спорить с образцом цвета
		int cacheY = listY + names.size() * ROW_H + 8;
		graphics.text(font, Text.fit(font, cacheText(), listW), listX, cacheY, Theme.TEXT_FAINT);
	}

	private void drawEditor(GuiGraphicsExtractor graphics) {
		String name = Theme.names().get(selected);
		int rgb = Theme.get(name);

		// крупный образец цвета: видно, что именно настраивается
		Theme.panel(graphics, editorX, listY + 3, 22, 22, 0xFF000000 | rgb, Theme.BORDER);
		graphics.text(font, Text.fit(font, Text.tr("discbox.theme." + name), editorW),
				editorX, listY + 30, Theme.TEXT_DIM);

		String[] labels = {"R", "G", "B"};
		int[] colors = {0xFFD05A5A, 0xFF62C462, 0xFF5A8AD0};
		for (int channel = 0; channel < 3; channel++) {
			int y = sliderTop + channel * SLIDER_STEP;
			int value = (rgb >> (16 - channel * 8)) & 0xFF;
			graphics.text(font, labels[channel], editorX, y - 1, Theme.TEXT_FAINT);
			Theme.bar(graphics, sliderX, y, sliderW, SLIDER_H, value / 255f,
					colors[channel], Theme.TRACK, true);
			String number = Integer.toString(value);
			graphics.text(font, number, editorX + editorW - font.width(number), y - 1, Theme.TEXT_DIM);
		}

		graphics.text(font, Text.tr("discbox.theme.preview"), editorX, previewY - 11, Theme.TEXT_FAINT);
		drawPreview(graphics, editorX, previewY, editorW, previewH);
	}

	/** Мини-карточка «сейчас играет»: подсказка, как палитра выглядит в плеере. */
	private void drawPreview(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		Theme.panel(graphics, x, y, w, h, Theme.BG, Theme.BORDER);
		Text.title(graphics, font, "discbox", x + 5, y + 3, Theme.TITLE);

		// под заголовком «discbox» нужен воздух: обложка начиналась вплотную к буквам
		int cover = Math.min(18, Math.max(10, h - 30));
		int coverY = y + 16;
		Theme.panel(graphics, x + 5, coverY, cover, cover, Theme.TRACK, Theme.alpha(Theme.BORDER, 0.6f));
		int textX = x + 5 + cover + 6;
		int textW = Math.max(20, x + w - 5 - textX);
		graphics.text(font, Text.fit(font, Text.tr("discbox.theme.preview.track"), textW),
				textX, coverY + 1, Theme.TEXT);
		graphics.text(font, Text.fit(font, Text.tr("discbox.theme.preview.artist"), textW),
				textX, coverY + 10, Theme.TEXT_DIM);

		int barY = y + h - 9;
		if (barY > coverY + cover) {
			Theme.bar(graphics, x + 5, barY, w - 10, 4, 0.45f, Theme.ACCENT, Theme.TRACK, false);
		}
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}

		int tile = tileAt(event.x(), event.y());
		if (tile >= 0) {
			applyPreset(Theme.presets().get(tile));
			return true;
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
			if (inside(event.x(), event.y(), sliderX - 6, y - 6, sliderW + 20, SLIDER_H + 12)) {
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
	public boolean keyPressed(KeyEvent event) {
		if (hexField != null && hexField.isFocused() && event.key() == InputConstants.KEY_RETURN) {
			applyHex();
			save();
			syncHex();
			return true;
		}
		return super.keyPressed(event);
	}

	@Override
	public void onClose() {
		save();
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	// ---------------------------------------------------------------- действия

	private void applyChannel(double mouseX, int channel) {
		float fraction = (float) Math.max(0.0, Math.min(1.0, (mouseX - sliderX) / (double) sliderW));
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

	/** Готовая тема IntegrationMod целиком, с сохранением. */
	private void applyPreset(String id) {
		Theme.usePreset(id);
		syncHex();
		save();
	}

	/** Сброс к исходной тёмной палитре. */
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
