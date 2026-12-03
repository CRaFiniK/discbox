package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Arrays;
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
 * поэтому короткие тексты не растягиваются на пустую карточку. Строка, которой
 * не хватило места, переносится на вторую (по слову), а не обрезается; что не
 * влезло и в две — обрезается многоточием. Строки выровнены по центру. Заливка
 * идёт по числу спетых символов, а не по доле ширины, и продолжается на второй
 * строке. В долгом проигрыше без слов текущая строка приглушается, чтобы не
 * держать подсветку всю паузу.</p>
 *
 * <p>Окно можно убрать совсем — клавишей (см. {@code key.discbox.lyrics}) или
 * флагом {@code lyricsWindow} в {@code config/discbox.json}; тогда текст после
 * простоя мыши показывается прямо в списке плеера ({@link #renderList}).</p>
 */
final class LyricsWindow {
	private static final int MIN_WIDTH = 120;
	private static final int MAX_WIDTH = 320;
	private static final int PAD = 7;
	private static final int ROW_H = 12;
	private static final int MIN_ROWS = 3;
	private static final int MAX_ROWS = 7;
	/** Сколько пикселей оставить снизу экрана под хотбар и отступ от него. */
	private static final int HOTBAR_GAP = 26;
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
	/** Отсчёт до слов — только на вступлении, последние три секунды. */
	private static final double COUNTDOWN_MIN = 3.0;
	/** Насколько приглушить строку в проигрыше. */
	private static final float SILENCE_DIM = 0.45f;

	private static MusicTrack track;
	private static List<LyricsProvider.Line> lines = List.of();
	private static float visibility;
	/** Анимированная позиция в тексте: к ней же привязаны прозрачность строк. */
	private static float linePosition;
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
		boolean wanted = config.lyricsWindow && !config.hudHidden && !lines.isEmpty()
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
		render(graphics, panelRight, graphics.guiWidth(), graphics.guiHeight());
	}

	/**
	 * Окно в координатах панели: при масштабе окна плеера размеры экрана тоже
	 * делятся на него, иначе окно уезжало бы вправо за край.
	 */
	static void render(GuiGraphicsExtractor graphics, int panelRight, int guiWidth, int guiHeight) {
		if (visibility <= 0.02f || lines.isEmpty()) {
			return;
		}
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
		int sungChars = sungChars(position, current);
		// в долгом проигрыше строка уже спета — гасим её, чтобы не «горела» в тишине
		float currentAlpha = inSilence(position, current) ? SILENCE_DIM : 1f;

		int textWidth = width - PAD * 2;
		int left = x + PAD;
		int centerY = y + height / 2;
		float half = rows / 2f;
		// окно вокруг текущей строки; запас в строку — под перенос и плавный сдвиг
		int reach = (int) Math.ceil(half) + 1;
		int from = Math.max(0, current - reach);
		int to = Math.min(lines.size() - 1, current + reach);
		Piece[][] parts = pieces(font, from, to, textWidth);
		// текущая строка по центру, остальные — над и под ней; пока linePosition
		// догоняет current, весь блок ещё сдвинут на долю пути
		int[] tops = rowTops(parts, current - from,
				centerY + Math.round((current - linePosition) * ROW_H));
		float[] alphas = new float[parts.length];
		for (int index = 0; index < parts.length; index++) {
			// к краям строки гаснут: видно, что текст продолжается за рамкой
			float distance = Math.abs(from + index - linePosition);
			alphas[index] = distance > half ? 0f : alpha * (1f - distance / (half + 1f));
		}

		graphics.enableScissor(left, y + 2, left + textWidth, y + height - 2);
		drawRows(graphics, font, parts, tops, from, current, left, textWidth, sungChars,
				currentAlpha, alphas, false);
		graphics.disableScissor();
		// отсчёт висит над первой строкой, пока она ещё не началась
		drawCountdown(graphics, font, left + textWidth / 2, tops[0], alpha * currentAlpha, position);
	}

	/** Есть ли уже строки: по этому экран решает, показывать текст вместо списка. */
	static boolean hasLines() {
		return !lines.isEmpty();
	}

	/**
	 * Текст песни в области списка плеера: тот же караоке, но без плашки и без
	 * появления — экран зовёт его сам, когда мышь давно стоит на месте.
	 */
	static void renderList(GuiGraphicsExtractor graphics, int x, int y, int width, int height,
			float alpha) {
		if (lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int textWidth = Math.max(20, width - PAD * 2);
		int left = x + PAD;
		// столько строк текст занимает в списке: перенос на две тоже учитывается
		int rows = Math.max(1, (height - PAD) / ROW_H);
		double position = PlayerController.get().displayPositionSeconds();
		int current = currentIndex(position);
		int from = Math.max(0, current - rows / 2);
		int to = Math.min(lines.size() - 1, from + rows - 1);
		from = Math.max(0, to - rows + 1);
		Piece[][] parts = pieces(font, from, to, textWidth);
		int[] tops = rowTops(parts, current - from, y + height / 2);
		float[] alphas = new float[parts.length];
		Arrays.fill(alphas, alpha);
		graphics.enableScissor(left, y + 2, left + textWidth, y + height - 2);
		drawRows(graphics, font, parts, tops, from, current, left, textWidth,
				sungChars(position, current), inSilence(position, current) ? SILENCE_DIM : 1f, alphas, false);
		graphics.disableScissor();
	}

	/**
	 * Вкладка «Текст» в плеере: тот же караоке, но на всю область списка —
	 * крупнее, с названием трека сверху и подсказкой, когда петь нечего.
	 */
	static void renderTab(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
		Font font = Minecraft.getInstance().font;
		PlayerController player = PlayerController.get();
		MusicTrack track = player.displayTrack();
		if (track == null || lines.isEmpty()) {
			String hint = Text.tr("discbox.tab.lyrics.empty");
			graphics.text(font, Text.fit(font, hint, width), x + Math.max(0, (width - font.width(hint)) / 2),
					y + height / 2 - 4, Theme.caption(Theme.TEXT_FAINT));
			return;
		}
		graphics.text(font, Text.fit(font, track.displayLine(), width), x, y, Theme.TEXT, Theme.shadow());
		graphics.text(font, Text.tr("discbox.tab.lyrics.hint"), x, y + 12, Theme.caption(Theme.TEXT_FAINT));
		int top = y + 28;
		int body = Math.max(ROW_H * 2, height - 28);
		int textWidth = Math.max(40, width - PAD * 2);
		int left = x + PAD;
		int rows = Math.max(1, (body - PAD) / ROW_H);
		double position = player.displayPositionSeconds();
		int current = currentIndex(position);
		int from = Math.max(0, current - rows / 2);
		int to = Math.min(lines.size() - 1, from + rows - 1);
		from = Math.max(0, to - rows + 1);
		Piece[][] parts = pieces(font, from, to, textWidth);
		int[] tops = rowTops(parts, current - from, top + body / 2);
		float[] alphas = new float[parts.length];
		Arrays.fill(alphas, 1f);
		graphics.enableScissor(left, top, left + textWidth, top + body);
		drawRows(graphics, font, parts, tops, from, current, left, textWidth,
				sungChars(position, current), inSilence(position, current) ? SILENCE_DIM : 1f, alphas, false);
		graphics.disableScissor();
		drawCountdown(graphics, font, left + textWidth / 2, tops[0],
				inSilence(position, current) ? SILENCE_DIM : 1f, position);
	}

	/**
	 * Текст песни поверх мира: без плашки, по правому краю прямо над хотбаром —
	 * текущая строка и по одной соседней, чтобы видеть, что поётся дальше.
	 */
	static void renderHud(GuiGraphicsExtractor graphics) {
		if (visibility <= 0.02f || lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int guiWidth = graphics.guiWidth();
		int guiHeight = graphics.guiHeight();
		int width = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, guiWidth / 2));
		int left = Math.max(MARGIN, guiWidth - width - MARGIN);
		double position = PlayerController.get().displayPositionSeconds();
		int current = currentIndex(position);
		int from = Math.max(0, current - 1);
		int to = Math.min(lines.size() - 1, current + 1);
		Piece[][] parts = pieces(font, from, to, width);
		int[] tops = rowTops(parts, current - from, 0);
		int bottom = tops[parts.length - 1] + parts[parts.length - 1].length * ROW_H;
		// блок прижат к полосе инвентаря: выше неё, но не вровень с ней
		int shift = guiHeight - HOTBAR_GAP - bottom;
		float[] alphas = new float[parts.length];
		for (int index = 0; index < parts.length; index++) {
			tops[index] += shift;
			// соседние строки видны, но не спорят с текущей
			alphas[index] = visibility * (from + index == current ? 1f : 0.7f);
		}
		graphics.enableScissor(left, tops[0], left + width, bottom + shift);
		drawRows(graphics, font, parts, tops, from, current, left, width,
				sungChars(position, current), inSilence(position, current) ? SILENCE_DIM : 1f, alphas, true);
		graphics.disableScissor();
	}

	/** Индекс ближайшей ещё не спетой строки или -1. */
	private static int nextIndex(double position) {
		if (lines.isEmpty() || lines.get(0).seconds() < 0) {
			return -1; // текст без таймкодов: считать нечего
		}
		for (int index = 0; index < lines.size(); index++) {
			if (lines.get(index).seconds() > position) {
				return index;
			}
		}
		return -1;
	}

	/**
	 * Сколько секунд осталось до первых слов песни; 0 — до них ещё далеко или
	 * они уже звучат. Отсчёт нужен только на вступлении: перед каждой строкой
	 * счётчик мешал бы читать текст.
	 */
	private static int countdown(double position) {
		if (nextIndex(position) != 0) {
			return 0; // песня уже началась
		}
		double remaining = lines.get(0).seconds() - position;
		if (remaining > COUNTDOWN_MIN) {
			return 0; // до слов ещё далеко
		}
		return (int) Math.ceil(remaining);
	}

	/**
	 * Отсчёт над первой строкой: без плашки, цветом самой строки и чуть меньше
	 * её кегля — висит по центру над словами, которые вот-вот начнут петь.
	 */
	private static void drawCountdown(GuiGraphicsExtractor graphics, Font font, int centerX, int lineTop,
			float alpha, double position) {
		int seconds = countdown(position);
		if (seconds <= 0) {
			return;
		}
		String label = Text.tr("discbox.lyrics.countdown", seconds);
		float scale = 1.5f;
		int width = Math.round(font.width(label) * scale);
		int y = lineTop - Math.round(font.lineHeight * scale) - 2;
		Text.scaled(graphics, font, label, centerX - width / 2, y, scale,
				Theme.alpha(Theme.caption(Theme.TEXT_DIM), alpha));
	}

	/** Сколько символов текущей строки уже спето — от этого идёт заливка. */
	private static int sungChars(double position, int current) {
		return (int) Math.round(lines.get(current).text().length() * lineProgress(position, current));
	}

	/** Экранные строки строк с {@code from} по {@code to}: один расчёт на кадр. */
	private static Piece[][] pieces(Font font, int from, int to, int textWidth) {
		Piece[][] parts = new Piece[to - from + 1][];
		for (int index = 0; index < parts.length; index++) {
			parts[index] = pieces(font, lines.get(from + index).text(), textWidth);
		}
		return parts;
	}

	/** Верх каждой строки: текущая по центру, остальные — стопкой над и под ней. */
	private static int[] rowTops(Piece[][] parts, int cur, int centerY) {
		int[] tops = new int[parts.length];
		tops[cur] = centerY - parts[cur].length * ROW_H / 2;
		for (int index = cur + 1; index < parts.length; index++) {
			tops[index] = tops[index - 1] + parts[index - 1].length * ROW_H;
		}
		for (int index = cur - 1; index >= 0; index--) {
			tops[index] = tops[index + 1] - parts[index].length * ROW_H;
		}
		return tops;
	}

	/**
	 * Рисует готовые экранные строки. Соседние идут с прозрачностью из
	 * {@code alphas} ({@code null} — целиком), текущая заливается по спетым символам.
	 */
	private static void drawRows(GuiGraphicsExtractor graphics, Font font, Piece[][] parts, int[] tops,
			int from, int current, int left, int textWidth, int sungChars, float currentAlpha,
			float[] alphas, boolean right) {
		for (int index = 0; index < parts.length; index++) {
			float rowAlpha = alphas == null ? 1f : alphas[index];
			if (rowAlpha <= 0f) {
				continue;
			}
			boolean isCurrent = from + index == current;
			// прошедшие строки чуть темнее будущих: видно, где идёт песня
			int color = from + index < current
					? Theme.caption(Theme.TEXT_DIM) : Theme.caption(Theme.TEXT_FAINT);
			Piece[] line = parts[index];
			for (int row = 0; row < line.length; row++) {
				Piece piece = line[row];
				int textY = tops[index] + row * ROW_H + ROW_H / 2 - 4;
				int textX = right ? left + textWidth - font.width(piece.text())
						: left + Math.max(0, (textWidth - font.width(piece.text())) / 2);
				if (!isCurrent) {
					graphics.text(font, piece.text(), textX, textY, Theme.alpha(color, rowAlpha));
					continue;
				}
				// у текущей строки от соседей отличается только заливка
				graphics.text(font, piece.text(), textX, textY,
						Theme.alpha(Theme.caption(Theme.TEXT_DIM), rowAlpha * currentAlpha));
				int filled = sungWidth(font, piece, sungChars);
				if (filled > 0) {
					graphics.enableScissor(textX, textY - 1, textX + filled, textY + ROW_H - 2);
					graphics.text(font, piece.text(), textX, textY,
							Theme.alpha(Theme.ACCENT, rowAlpha * currentAlpha), Theme.shadow());
					graphics.disableScissor();
				}
			}
		}
	}

	/**
	 * Экранные строки одной строки текста: обычно одна, длинная — две.
	 * Переносим по последнему пробелу, который влезает; остаток, которому не
	 * хватило и второй строки, обрезаем многоточием.
	 */
	private static Piece[] pieces(Font font, String text, int width) {
		if (text.isEmpty() || font.width(text) <= width) {
			return new Piece[]{new Piece(text, 0)};
		}
		int cut = cut(font, text, width);
		int start = cut;
		while (start < text.length() && text.charAt(start) == ' ') {
			start++;
		}
		Piece first = new Piece(text.substring(0, cut).stripTrailing(), 0);
		if (start >= text.length()) {
			return new Piece[]{first};
		}
		return new Piece[]{first, new Piece(Text.fit(font, text.substring(start), width), start)};
	}

	/** Последний индекс, до которого текст влезает в ширину: по слову, если можно. */
	private static int cut(Font font, String text, int width) {
		int used = 0;
		int end = 0;
		for (int i = 0; i < text.length(); i++) {
			used += font.width(String.valueOf(text.charAt(i)));
			if (used > width) {
				break;
			}
			end = i + 1;
		}
		int space = text.lastIndexOf(' ', Math.max(0, end - 1));
		return space > 0 ? space : Math.max(1, end);
	}

	/** Ширина спетой части куска: заливка идёт по числу прозвучавших символов. */
	private static int sungWidth(Font font, Piece piece, int sungChars) {
		int chars = Math.min(Math.max(sungChars - piece.from(), 0), piece.text().length());
		return chars <= 0 ? 0 : font.width(piece.text().substring(0, chars));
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
		double from = lines.get(index).seconds();
		if (from < 0) {
			double duration = PlayerController.get().displayDurationSeconds();
			if (duration <= 0) {
				return 0;
			}
			double per = duration / lines.size();
			return clamp01((position - index * per) / per);
		}
		// короткий промежуток до следующей строки заливка проходит целиком;
		// долгий проигрыш не растягивает подсветку на всю паузу
		double span = lineSpan(index);
		return span <= 0 ? 1 : clamp01((position - from) / span);
	}

	/** Тишина после спетой строки: подсветку пора приглушить. */
	private static boolean inSilence(double position, int index) {
		if (lines.get(index).seconds() < 0) {
			return false;
		}
		double from = lines.get(index).seconds();
		return position > from + lineSpan(index) + SILENCE_AFTER;
	}

	private static double clamp01(double value) {
		return Math.max(0, Math.min(1, value));
	}

	/** Кусок строки на экране и номер его первого символа в исходной строке. */
	private record Piece(String text, int from) {
	}
}
