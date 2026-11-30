package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Текст песни — отдельным окном справа от плеера (и у правого края в мире).
 *
 * <p>Строки приходят из LRCLIB с таймкодами, поэтому видно не весь текст сразу,
 * а окно вокруг текущей строки: она подсвечивается по спетой доле, соседние
 * гаснут. Окно проявляется при появлении текста и исчезает, когда текста нет,
 * плеер на паузе в простое или HUD скрыт.</p>
 *
 * <p>Ширина окна берётся по самой длинной строке трека (не уже
 * {@value #MIN_WIDTH}, не шире {@value #MAX_WIDTH} и свободного места справа),
 * поэтому короткие тексты не растягиваются на пустую карточку, а длинные не
 * обрезаются, пока хватает места. Строки выровнены по центру. Заливка текущей
 * строки считается по числу спетых символов, а не по доле ширины: на разных по
 * длине строках подсветка идёт ровнее. В долгом проигрыше без слов текущая
 * строка приглушается, чтобы не держать подсветку всю паузу.</p>
 *
 * <p>Окно можно убрать совсем — клавишей (см. {@code key.discbox.lyrics}) или
 * флагом {@code lyricsWindow} в {@code config/discbox.json}.</p>
 */
final class LyricsWindow {
	private static final int MIN_WIDTH = 120;
	private static final int MAX_WIDTH = 320;
	private static final int PAD = 7;
	private static final int ROW_H = 12;
	private static final int MIN_ROWS = 3;
	private static final int MAX_ROWS = 7;
	/** Отступ от края экрана: окно не прижимается к самой кромке. */
	private static final int MARGIN = 8;
	/** Шаг проявления и ухода за тик: около 12 тиков (0.6 с), как у карточки HUD. */
	private static final float FADE_STEP = 0.08f;
	/** Доля пути к текущей строке за тик — плавная прокрутка при смене строки. */
	private static final float SLIDE_STEP = 0.25f;
	/** Сколько строке «звучать» максимум: дальше считаем, что начался проигрыш. */
	private static final double LINE_MAX_SPAN = 4.0;
	/** Через сколько секунд тишины после строки её подсветку приглушать. */
	private static final double SILENCE_AFTER = 2.5;
	/** Насколько приглушить строку в проигрыше. */
	private static final float SILENCE_DIM = 0.45f;

	private static MusicTrack track;
	private static List<LyricsProvider.Line> lines = List.of();
	private static float visibility;
	/** Анимированная позиция в тексте: к ней же привязаны прозрачность строк. */
	private static float linePosition;
	private static boolean wanted;
	/** Номер запроса: ответ по прошлому треку не должен подменить текст. */
	private static int request;
	/** Ширина самой длинной строки трека в пикселях — по ней выбирается окно. */
	private static int contentWidth;

	private LyricsWindow() {
	}

	/**
	 * Тик клиента: следит за треком, подгружает текст и двигает проявление.
	 *
	 * <p>Берём именно витринный трек ({@link PlayerController#displayTrack()}):
	 * во время кроссфейда звучит уже следующий, но на экране ещё догорает
	 * предыдущий — текст должен совпадать с тем, что видит игрок, иначе строки
	 * перескакивают на чужой трек за несколько секунд до перехода.</p>
	 */
	static void tick() {
		PlayerController player = PlayerController.get();
		MusicTrack shown = player.displayTrack();
		if (shown == null) {
			track = null;
			lines = List.of();
			contentWidth = 0;
		} else if (!shown.equals(track)) {
			load(shown);
		}
		DiscboxConfig config = DiscboxConfig.get();
		wanted = config.lyricsWindow && !config.hudHidden && !lines.isEmpty()
				&& player.state() != PlayerController.State.IDLE;
		visibility = Math.max(0f, Math.min(1f, visibility + (wanted ? FADE_STEP : -FADE_STEP)));
	}

	/** Показывает окно обратно, если его убрали: вызывается переключателем. */
	static void refresh() {
		visibility = Math.min(visibility, 0.02f);
	}

	/** Запрос текста; ответ применяется, только если трек всё ещё тот же. */
	private static void load(MusicTrack shown) {
		track = shown;
		lines = List.of();
		contentWidth = 0;
		linePosition = 0f;
		int id = ++request;
		LyricsProvider.fetch(shown).whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
			if (id != request || !shown.equals(track)) {
				return; // трек уже сменился — результат не нужен
			}
			lines = result == null ? List.of() : result;
			Font font = Minecraft.getInstance().font;
			int widest = 0;
			for (LyricsProvider.Line line : lines) {
				widest = Math.max(widest, font.width(line.text()));
			}
			contentWidth = widest;
			linePosition = currentIndex(PlayerController.get().displayPositionSeconds());
			if (lines.isEmpty()) {
				visibility = 0f; // слов нет — окно не показываем даже краем
			}
		}));
	}

	/** Хватает ли справа места: иначе окно наехало бы на панель плеера. */
	static boolean fits(int panelRight, int guiWidth) {
		return space(panelRight, guiWidth) >= MIN_WIDTH;
	}

	/** Свободная ширина справа от панели (для HUD панели нет — считаем от края). */
	private static int space(int panelRight, int guiWidth) {
		int from = Math.max(MARGIN, panelRight + MARGIN);
		return guiWidth - MARGIN - from;
	}

	/**
	 * Ширина окна: по самой длинной строке трека, но не уже {@value #MIN_WIDTH},
	 * не шире {@value #MAX_WIDTH} и не шире свободного места справа.
	 */
	private static int width(int guiWidth, int panelRight) {
		int wanted = contentWidth <= 0 ? MAX_WIDTH : contentWidth + PAD * 2;
		int cap = Math.min(MAX_WIDTH, space(panelRight, guiWidth));
		return Math.max(MIN_WIDTH, Math.min(cap, wanted));
	}

	/** Сколько строк влезает по высоте: 3 на низком экране, 7 на высоком. */
	private static int rows(int guiHeight) {
		int room = (guiHeight - MARGIN * 2 - PAD * 2) / ROW_H;
		return Math.max(MIN_ROWS, Math.min(MAX_ROWS, room));
	}

	private static int x(int guiWidth, int width) {
		return Math.max(MARGIN, guiWidth - width - MARGIN);
	}

	private static int y(int guiHeight, int height) {
		return Math.max(MARGIN, (guiHeight - height) / 2);
	}

	/**
	 * Рисует окно текста.
	 *
	 * @param panelRight правый край панели плеера; в мире и в меню передаётся 0,
	 *                   чтобы окно встало к краю экрана
	 */
	static void render(GuiGraphicsExtractor graphics, int panelRight) {
		if (visibility <= 0.02f || lines.isEmpty()) {
			return;
		}
		int guiWidth = graphics.guiWidth();
		int guiHeight = graphics.guiHeight();
		int width = width(guiWidth, panelRight);
		int rows = rows(guiHeight);
		int height = PAD * 2 + rows * ROW_H;
		Font font = Minecraft.getInstance().font;
		float alpha = visibility;
		// появление — сдвиг от края к месту, уход — обратно
		int x = x(guiWidth, width) + Math.round((1f - visibility) * 10f);
		int y = y(guiHeight, height);
		Theme.panel(graphics, x, y, width, height,
				Theme.alpha(Theme.HUD_BG, alpha), Theme.alpha(Theme.BORDER, alpha));

		double position = PlayerController.get().displayPositionSeconds();
		int current = currentIndex(position);
		linePosition += (current - linePosition) * SLIDE_STEP;
		double sung = lineProgress(position, current);
		boolean silence = inSilence(position, current);

		int left = x + PAD;
		int textWidth = width - PAD * 2;
		int centerY = y + height / 2;
		float half = rows / 2f;
		graphics.enableScissor(left, y + 2, left + textWidth, y + height - 2);
		for (int index = 0; index < lines.size(); index++) {
			float distance = Math.abs(index - linePosition);
			if (distance > half) {
				continue;
			}
			// к краям строки гаснут: видно, что текст продолжается за рамкой
			float rowAlpha = alpha * (1f - distance / (half + 1f));
			int textY = Math.round(centerY + (index - linePosition) * ROW_H) - 4;
			String text = Text.fit(font, lines.get(index).text(), textWidth);
			// по центру окна: карточка читается ровнее, чем прижатая влево
			int textX = left + Math.max(0, (textWidth - font.width(text)) / 2);
			if (index != current) {
				int color = index < current ? Theme.TEXT_DIM : Theme.TEXT_FAINT;
				graphics.text(font, text, textX, textY, Theme.alpha(color, rowAlpha));
				continue;
			}
			// в долгом проигрыше строка уже спета — гасим её, чтобы не «горела» в тишине
			float currentAlpha = silence ? rowAlpha * SILENCE_DIM : rowAlpha;
			graphics.text(font, text, textX, textY, Theme.alpha(Theme.TEXT_DIM, currentAlpha));
			int sungWidth = sungWidth(font, text, sung);
			if (sungWidth > 0) {
				graphics.enableScissor(textX, textY - 1, textX + sungWidth, textY + 10);
				graphics.text(font, text, textX, textY, Theme.alpha(Theme.ACCENT, currentAlpha), Theme.shadow());
				graphics.disableScissor();
			}
		}
		graphics.disableScissor();
	}

	/** Ширина спетой части по числу символов: ровнее, чем доля всей ширины. */
	private static int sungWidth(Font font, String text, double sung) {
		if (sung <= 0) {
			return 0;
		}
		if (sung >= 1) {
			return font.width(text);
		}
		int chars = (int) Math.round(text.length() * sung);
		if (chars <= 0) {
			return 0;
		}
		return font.width(text.substring(0, Math.min(chars, text.length())));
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
		// строки отсортированы по времени: ищем последнюю, чей таймкод уже наступил
		int low = 0;
		int high = lines.size() - 1;
		int found = 0;
		while (low <= high) {
			int mid = (low + high) >>> 1;
			if (lines.get(mid).seconds() <= position) {
				found = mid;
				low = mid + 1;
			} else {
				high = mid - 1;
			}
		}
		return found;
	}

	/** Сколько секунд отводим строке: не больше {@value #LINE_MAX_SPAN}. */
	private static double lineSpan(int index) {
		double from = lines.get(index).seconds();
		double to = index + 1 < lines.size() ? lines.get(index + 1).seconds() : from + LINE_MAX_SPAN;
		return Math.min(to - from, LINE_MAX_SPAN);
	}

	/** Какая доля текущей строки уже спета — от неё заливка текста. */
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
		double span = lineSpan(index);
		// короткий промежуток до следующей строки заливка проходит целиком;
		// долгий проигрыш не растягивает подсветку на всю паузу
		return span <= 0 ? 1 : clamp01((position - from) / span);
	}

	/** Тишина после спетой строки: подсветку пора приглушить. */
	private static boolean inSilence(double position, int index) {
		if (index < 0 || index >= lines.size() || lines.get(index).seconds() < 0) {
			return false;
		}
		double from = lines.get(index).seconds();
		return position > from + lineSpan(index) + SILENCE_AFTER;
	}

	private static double clamp01(double value) {
		return Math.max(0, Math.min(1, value));
	}
}
