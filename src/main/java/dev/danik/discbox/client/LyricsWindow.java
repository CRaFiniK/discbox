package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Текст песни — отдельным окном справа на экране: список треков он больше не
 * занимает и карточке «сейчас играет» не мешает.
 *
 * <p>Строки приходят из LRCLIB с таймкодами, поэтому видно, какая строка
 * звучит: она держится по центру окна, подсвечена акцентом, и по ней бежит
 * заливка — ровно до того места, которое уже спето. Соседние строки гаснут к
 * краям, а при смене строки текст плавно подкручивается.</p>
 *
 * <p>Нет текста — нет окна: панель уезжает вправо и гаснет, а когда текст
 * загрузится, так же плавно появляется.</p>
 */
final class LyricsWindow {
	private static final int WIDTH = 168;
	private static final int PAD = 7;
	private static final int ROW_H = 12;
	/** Сколько строк помещается в окне: текущая в середине, края гаснут. */
	private static final int ROWS = 5;
	private static final int HEIGHT = PAD * 2 + ROWS * ROW_H;
	/** Отступ от края экрана: окно прижато к правой стороне. */
	private static final int MARGIN = 8;
	/** Шаг появления и ухода за тик: около 12 тиков (0.6 с), как у карточки HUD. */
	private static final float FADE_STEP = 0.08f;
	/** Доля пути к текущей строке за тик — плавная подкрутка при смене строки. */
	private static final float SLIDE_STEP = 0.25f;

	private static MusicTrack track;
	private static List<LyricsProvider.Line> lines = List.of();
	private static float visibility;
	/** Анимированная позиция в тексте: к ней же привязаны и подсветка, и прокрутка. */
	private static float linePosition;
	private static boolean wanted;

	private LyricsWindow() {
	}

	/** Тик клиента: следит за треком, подтягивает текст и двигает появление. */
	static void tick() {
		PlayerController player = PlayerController.get();
		MusicTrack current = player.current();
		if (current == null) {
			track = null;
			lines = List.of();
		} else if (!current.equals(track)) {
			load(current);
		}
		wanted = !lines.isEmpty() && !DiscboxConfig.get().hudHidden
				&& player.state() != PlayerController.State.IDLE;
		visibility = Math.max(0f, Math.min(1f, visibility + (wanted ? FADE_STEP : -FADE_STEP)));
	}

	/** Запрос текста; ответ приходит в сетевом потоке, поэтому возвращаемся в клиент. */
	private static void load(MusicTrack current) {
		track = current;
		lines = List.of();
		linePosition = 0f;
		LyricsProvider.fetch(current).whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
			if (!current.equals(track)) {
				return; // трек уже сменился — результат не нужен
			}
			lines = result == null ? List.of() : result;
			linePosition = currentIndex(PlayerController.get().displayPositionSeconds());
			if (lines.isEmpty()) {
				visibility = 0f; // слов нет — окно не показываем даже краем
			}
		}));
	}

	/** Поместится ли окно справа от панели плеера, не перекрыв её. */
	static boolean fits(int panelRight, int guiWidth) {
		return x(guiWidth) >= panelRight + MARGIN;
	}

	static int x(int guiWidth) {
		return Math.max(MARGIN, guiWidth - WIDTH - MARGIN);
	}

	static int y(int guiHeight) {
		return Math.max(MARGIN, (guiHeight - HEIGHT) / 2);
	}

	static void render(GuiGraphicsExtractor graphics) {
		if (visibility <= 0.02f || lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		float alpha = visibility;
		// появление — сдвиг от края экрана вместе с проявлением, уход — обратно
		int x = x(graphics.guiWidth()) + Math.round((1f - visibility) * 10f);
		int y = y(graphics.guiHeight());
		Theme.panel(graphics, x, y, WIDTH, HEIGHT,
				Theme.alpha(Theme.HUD_BG, alpha), Theme.alpha(Theme.BORDER, alpha));

		double position = PlayerController.get().displayPositionSeconds();
		int current = currentIndex(position);
		linePosition += (current - linePosition) * SLIDE_STEP;
		double sung = lineProgress(position, current);

		int left = x + PAD;
		int width = WIDTH - PAD * 2;
		int centerY = y + HEIGHT / 2;
		graphics.enableScissor(left, y + 2, left + width, y + HEIGHT - 2);
		for (int index = 0; index < lines.size(); index++) {
			float distance = Math.abs(index - linePosition);
			if (distance > ROWS / 2f) {
				continue;
			}
			// к краям строки гаснут: видно, что текст продолжается за рамкой
			float rowAlpha = alpha * (1f - distance / (ROWS / 2f + 1f));
			int textY = Math.round(centerY + (index - linePosition) * ROW_H) - 4;
			String text = Text.fit(font, lines.get(index).text(), width);
			if (index != current) {
				int color = index < current ? Theme.TEXT_DIM : Theme.TEXT_FAINT;
				graphics.text(font, text, left, textY, Theme.alpha(color, rowAlpha));
				continue;
			}
			// текущая строка: приглушённая основа, поверх — заливка по спетому
			graphics.text(font, text, left, textY, Theme.alpha(Theme.TEXT_DIM, rowAlpha));
			int sungWidth = Math.round(font.width(text) * (float) sung);
			if (sungWidth > 0) {
				graphics.enableScissor(left, textY - 1, left + sungWidth, textY + 10);
				graphics.text(font, text, left, textY, Theme.alpha(Theme.ACCENT, rowAlpha), Theme.shadow());
				graphics.disableScissor();
			}
		}
		graphics.disableScissor();
	}

	/** Строка, которая звучит сейчас; у текста без таймкодов — по доле трека. */
	private static int currentIndex(double position) {
		if (lines.isEmpty()) {
			return 0;
		}
		if (lines.get(0).seconds() < 0) {
			double duration = PlayerController.get().displayDurationSeconds();
			if (duration <= 0) {
				return 0;
			}
			int index = (int) (position / duration * lines.size());
			return Math.max(0, Math.min(lines.size() - 1, index));
		}
		int found = 0;
		for (int i = 0; i < lines.size(); i++) {
			if (lines.get(i).seconds() <= position) {
				found = i;
			} else {
				break;
			}
		}
		return found;
	}

	/** Какая доля текущей строки уже спета — от неё зависит заливка. */
	private static double lineProgress(double position, int index) {
		if (index < 0 || index >= lines.size()) {
			return 0;
		}
		double from = lines.get(index).seconds();
		if (from < 0) {
			double duration = PlayerController.get().displayDurationSeconds();
			if (duration <= 0) {
				return 0;
			}
			double per = duration / lines.size();
			return clamp01((position - index * per) / per);
		}
		// последняя строка звучит, пока трек не кончится: условные 4 секунды
		double to = index + 1 < lines.size() ? lines.get(index + 1).seconds() : from + 4;
		return to <= from ? 1 : clamp01((position - from) / (to - from));
	}

	private static double clamp01(double value) {
		return Math.max(0, Math.min(1, value));
	}
}
