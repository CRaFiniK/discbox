package dev.danik.discbox.client;

import dev.danik.discbox.audio.Equalizer;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/**
 * Эквалайзер: три полосы, ±12 дБ, готовые пресеты и кроссфейд. Значение
 * ползунка сразу применяется к звуку (слышно, не отпуская мышь), а в конфиг
 * пишется при отпускании — иначе перетаскивание сохраняло бы файл на каждый
 * пиксель.
 *
 * <p>Центр полосы — 0 дБ: при нуле фильтры не включаются вовсе.</p>
 */
final class EqualizerScreen extends Screen {
	private static final int PANEL_W = 344;
	private static final int PANEL_H = 212;
	private static final int PAD = 10;
	private static final int ROW_H = 26;
	private static final int BAR_H = 4;
	private static final int LEFT_BUTTON = 1;
	/** Шаг ползунка: полдБ — иначе значение дрожит под мышью. */
	private static final float STEP = 0.5f;
	/** Предел кроссфейда: больше пяти секунд перекрытия уже мешает. */
	private static final float CROSSFADE_MAX = 5f;
	/** Кнопка пресета: низкая, но по ней всё равно нужно попадать. */
	private static final int PRESET_H = 16;
	private static final int PRESET_GAP = 4;

	/**
	 * Готовый набор полос: три ползунка вручную выставлять долго, а типовых
	 * сценариев всего четыре.
	 */
	private record Preset(String labelKey, float low, float mid, float high) {
	}

	private static final List<Preset> PRESETS = List.of(
			new Preset("discbox.eq.preset.flat", 0f, 0f, 0f),
			new Preset("discbox.eq.preset.bass", 6f, 1f, -2f),
			new Preset("discbox.eq.preset.vocal", -2f, 5f, 2f),
			new Preset("discbox.eq.preset.treble", -2f, 0f, 6f));

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;
	private int sliderX;
	private int sliderW;
	private int sliderTop;

	private final float[] bands = new float[3];
	/** Кроссфейд в секундах: 0 — треки сменяются как раньше, без перекрытия. */
	private float crossfade;
	/** Какая полоса тянется мышью: -1 — ни одна. */
	private int dragging = -1;

	EqualizerScreen() {
		super(Component.translatable("discbox.eq.title"));
		DiscboxConfig config = DiscboxConfig.get();
		bands[0] = config.eqLowDb;
		bands[1] = config.eqMidDb;
		bands[2] = config.eqHighDb;
		crossfade = config.crossfadeSeconds;
	}

	@Override
	protected void init() {
		panelW = Layout.panelW(PANEL_W, width);
		panelH = Layout.panelH(PANEL_H, height);
		panelX = Layout.panelX(panelW, width);
		panelY = Layout.panelY(panelH, height);

		sliderX = panelX + 122;
		// справа остаётся место под значение «+12.0 dB»
		sliderW = Math.max(60, panelW - (sliderX - panelX) - PAD - 54);
		sliderTop = panelY + 58;

		addRenderableOnly(this::paint);

		// пресеты — над полосами: сначала выбирают характер звука, потом доводят
		int contentW = panelW - PAD * 2;
		int presetW = Math.max(36, (contentW - PRESET_GAP * (PRESETS.size() - 1)) / PRESETS.size());
		int presetY = panelY + 28;
		for (int i = 0; i < PRESETS.size(); i++) {
			Preset preset = PRESETS.get(i);
			addRenderableWidget(IconButton.of(panelX + PAD + i * (presetW + PRESET_GAP), presetY,
					presetW, PRESET_H, IconButton.Glyph.NONE, Component.translatable(preset.labelKey()),
					IconButton.Tone.SECONDARY, button -> applyPreset(preset)));
		}

		int buttonW = 80;
		int buttonY = panelY + panelH - PAD - 18;
		addRenderableWidget(IconButton.of(panelX + PAD, buttonY, buttonW, 18, IconButton.Glyph.NONE,
				Component.translatable("discbox.button.reset"), IconButton.Tone.SECONDARY,
				button -> reset()));
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - buttonW, buttonY, buttonW, 18,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.done"),
				IconButton.Tone.SECONDARY, button -> onClose()));
		// экран открыли — сразу отдаём в звук то, что было сохранено
		apply();
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		Theme.panel(graphics, panelX, panelY, panelW, panelH, Theme.BG, Theme.BORDER);
		Theme.divider(graphics, panelX, panelY + 24, panelW);
		graphics.text(font, Text.tr("discbox.eq.title"), panelX + PAD, panelY + 9, Theme.TITLE, Theme.shadow());
		graphics.text(font, Text.tr("discbox.eq.presets"), panelX + PAD + 84, panelY + 11, Theme.TEXT_FAINT);

		String[] labels = {
				Text.tr("discbox.eq.low"),
				Text.tr("discbox.eq.mid"),
				Text.tr("discbox.eq.high")
		};
		for (int band = 0; band < bands.length; band++) {
			int y = sliderTop + band * ROW_H;
			boolean hovered = dragging == band
					|| inside(mouseX, mouseY, sliderX - 6, y - 8, sliderW + 12, BAR_H + 16);
			graphics.text(font, labels[band], panelX + PAD, y - 3, hovered ? Theme.TEXT : Theme.TEXT_DIM);

			graphics.fill(sliderX, y, sliderX + sliderW, y + BAR_H, Theme.TRACK);
			int center = sliderX + sliderW / 2;
			int valueX = sliderX + Math.round((bands[band] + Equalizer.MAX_DB)
					/ (2 * Equalizer.MAX_DB) * sliderW);
			// заливка идёт от нуля, а не от левого края: видно, где ноль
			graphics.fill(Math.min(center, valueX), y, Math.max(center, valueX), y + BAR_H, Theme.ACCENT);
			graphics.fill(center, y - 2, center + 1, y + BAR_H + 2,
					Theme.alpha(Theme.TEXT_FAINT, 0.8f));
			Theme.marker(graphics, valueX, y - 3, y + BAR_H + 3, hovered ? Theme.ACCENT : Theme.KNOB);

			String value = String.format("%+.1f dB", bands[band]);
			graphics.text(font, value, sliderX + sliderW + 8, y - 3, Theme.TEXT_FAINT);
		}

		// кроссфейд — не полоса эквалайзера, а время перекрытия треков
		int y = sliderTop + 3 * ROW_H;
		boolean hovered = dragging == 3
				|| inside(mouseX, mouseY, sliderX - 6, y - 8, sliderW + 12, BAR_H + 16);
		graphics.text(font, Text.tr("discbox.eq.crossfade"), panelX + PAD, y - 3,
				hovered ? Theme.TEXT : Theme.TEXT_DIM);
		graphics.fill(sliderX, y, sliderX + sliderW, y + BAR_H, Theme.TRACK);
		int valueX = sliderX + Math.round(crossfade / CROSSFADE_MAX * sliderW);
		graphics.fill(sliderX, y, valueX, y + BAR_H, Theme.ACCENT);
		Theme.marker(graphics, valueX, y - 3, y + BAR_H + 3, hovered ? Theme.ACCENT : Theme.KNOB);
		String time = crossfade <= 0.05f ? Text.tr("discbox.eq.off") : String.format("%.1f s", crossfade);
		graphics.text(font, time, sliderX + sliderW + 8, y - 3, Theme.TEXT_FAINT);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}
		for (int band = 0; band < bands.length; band++) {
			int y = sliderTop + band * ROW_H;
			if (inside(event.x(), event.y(), sliderX - 6, y - 8, sliderW + 12, BAR_H + 16)) {
				dragging = band;
				drag(event.x(), band);
				return true;
			}
		}
		int crossfadeY = sliderTop + 3 * ROW_H;
		if (inside(event.x(), event.y(), sliderX - 6, crossfadeY - 8, sliderW + 12, BAR_H + 16)) {
			dragging = 3;
			dragCrossfade(event.x());
			return true;
		}
		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (dragging == 3) {
			dragCrossfade(event.x());
			return true;
		}
		if (dragging >= 0) {
			drag(event.x(), dragging);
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

	private void drag(double mouseX, int band) {
		float fraction = (float) Math.max(0.0, Math.min(1.0, (mouseX - sliderX) / (double) sliderW));
		float value = (fraction * 2 - 1) * Equalizer.MAX_DB;
		bands[band] = Math.round(value / STEP) * STEP;
		apply();
	}

	/** Кроссфейд тянется от 0 до 5 секунд с шагом полсекунды. */
	private void dragCrossfade(double mouseX) {
		float fraction = (float) Math.max(0.0, Math.min(1.0, (mouseX - sliderX) / (double) sliderW));
		crossfade = Math.round(fraction * CROSSFADE_MAX * 2) / 2f;
	}

	private void apply() {
		PlayerController.get().setEqualizer(bands[0], bands[1], bands[2]);
	}

	private void save() {
		// saveEqualizer пишет весь конфиг, поэтому кроссфейд выставляем до него
		DiscboxConfig.get().crossfadeSeconds = crossfade;
		PlayerController.get().saveEqualizer();
	}

	/** Пресет — это выбор целиком, поэтому сразу и звук, и конфиг. */
	private void applyPreset(Preset preset) {
		bands[0] = preset.low();
		bands[1] = preset.mid();
		bands[2] = preset.high();
		apply();
		save();
	}

	private void reset() {
		bands[0] = 0f;
		bands[1] = 0f;
		bands[2] = 0f;
		crossfade = 0f;
		apply();
		save();
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
