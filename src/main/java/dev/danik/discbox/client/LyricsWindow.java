package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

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
 * не хватило места, переносится по слову (до {@value #MAX_PART_ROWS} экранных
 * строк), а что не влезло и туда — обрезается многоточием. Строки выровнены по
 * центру. Заливка идёт по числу спетых символов, а не по доле ширины, и
 * продолжается на следующих строках. В долгом проигрыше без слов текущая
 * строка приглушается, чтобы не держать подсветку всю паузу.</p>
 *
 * <p>Текст можно поправить под запись: клавишами {@code [} и {@code ]} он
 * сдвигается на четверть секунды, сдвиг запоминается для трека в конфиге.
 * Клик по строке перематывает на её таймкод, а под курсором строка подсвечена.
 * Размер текста задаётся {@code lyricsScale}, положение блока в мире —
 * долями экрана {@code lyricsHudX}/{@code lyricsHudY}, как у карточки HUD.</p>
 *
 * <p>Окно можно убрать совсем — клавишей (см. {@code key.discbox.lyrics}) или
 * флагом {@code lyricsWindow} в {@code config/discbox.json}; тогда текст после
 * простоя мыши показывается прямо в списке плеера ({@link #renderList}).</p>
 */
final class LyricsWindow {
	private static final int MIN_WIDTH = 120;
	private static final int MAX_WIDTH = 320;
	private static final int PAD = 7;
	/** Высота экранной строки при масштабе 1. */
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
	/** Короче этого вступление — отсчёт только мигал бы. */
	private static final double COUNTDOWN_SHORTEST = 1.0;
	/** Последние доли секунды отсчёт гаснет, а не пропадает рывком. */
	private static final double COUNTDOWN_FADE = 0.3;
	/** Насколько приглушить строку в проигрыше. */
	private static final float SILENCE_DIM = 0.45f;
	/** Сколько экранных строк может занять одна строка текста. */
	private static final int MAX_PART_ROWS = 3;
	/** Сколько разбиений строк помним: они зависят только от шрифта и ширины. */
	private static final int PIECES_CACHE = 96;
	/** Шаг подстройки синхронизации клавишами {@code [} и {@code ]}. */
	private static final double OFFSET_STEP = 0.25;
	/** Дальше этого текст не сдвигаем: скорее всего, это уже не тот трек. */
	private static final double OFFSET_LIMIT = 10;
	private static final float MIN_SCALE = 0.8f;
	private static final float MAX_SCALE = 1.6f;

	private static MusicTrack track;
	private static List<LyricsProvider.Line> lines = List.of();
	/** Текст запрошен, но ещё не пришёл: окно показывает «Ищу текст…». */
	private static boolean loading;
	/** База сказала, что петь тут нечего. */
	private static boolean instrumental;
	private static float visibility;
	/** Анимированная позиция в тексте: к ней же привязаны прозрачность строк. */
	private static float linePosition;
	/** Номер запроса: ответ по прошлому треку не должен подменить текст. */
	private static int request;
	/** Ширина самой длинной строки трека в пикселях — по ней выбирается окно. */
	private static int contentWidth;
	/** Сдвиг текста для текущего трека в секундах, из конфига. */
	private static double offset;
	/** Строка под курсором (индекс в {@link #lines}) или -1. */
	private static int hovered = -1;
	/** Номер кадра: по нему отличить свежую раскладку от прошлой вкладки. */
	private static int frame;
	/** Где текст нарисован в последнем кадре — по этим прямоугольникам идут клики. */
	private static Place windowPlace;
	private static Place tabPlace;
	private static Place listPlace;
	/** Разбиение строк по ширине: пересчитывать его каждый кадр незачем. */
	private static final Map<String, Piece[]> PIECES = new LinkedHashMap<>(32, 0.75f, true) {
		@Override
		protected boolean removeEldestEntry(Map.Entry<String, Piece[]> eldest) {
			return size() > PIECES_CACHE;
		}
	};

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
			loading = false;
			instrumental = false;
		} else if (!shown.equals(track)) {
			load(shown);
		}
		DiscboxConfig config = DiscboxConfig.get();
		boolean wanted = config.lyricsWindow && !config.hudHidden
				&& (!lines.isEmpty() || loading) && player.state() != PlayerController.State.IDLE;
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
		loading = true;
		instrumental = false;
		hovered = -1;
		offset = DiscboxConfig.get().lyricsOffset.getOrDefault(LyricsProvider.keyOf(shown), 0.0);
		int id = ++request;
		LyricsProvider.fetch(shown).whenComplete((result, error) -> Minecraft.getInstance().execute(() -> {
			if (id != request || !shown.equals(track)) {
				return; // трек уже сменился — результат не нужен
			}
			lines = result == null ? List.of() : result;
			loading = false;
			instrumental = LyricsProvider.instrumental(shown);
			Font font = Minecraft.getInstance().font;
			int widest = 0;
			for (LyricsProvider.Line line : lines) {
				widest = Math.max(widest, font.width(line.text()));
			}
			contentWidth = widest;
			linePosition = currentIndex(PlayerController.get().displayPositionSeconds() - offset);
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
		int wanted = contentWidth <= 0 ? MAX_WIDTH : Math.round(contentWidth * scale()) + PAD * 2;
		int cap = Math.min(MAX_WIDTH, space(panelRight, guiWidth));
		return Math.max(MIN_WIDTH, Math.min(cap, wanted));
	}

	/** Сколько строк влезает по высоте: 3 на низком экране, 7 на высоком. */
	private static int rows(int guiHeight) {
		int room = (guiHeight - MARGIN * 2 - PAD * 2) / rowH();
		return Math.max(MIN_ROWS, Math.min(MAX_ROWS, room));
	}

	/** Масштаб текста из настроек: 1 — как раньше. */
	private static float scale() {
		float value = DiscboxConfig.get().lyricsScale;
		if (!(value > 0f)) {
			return 1f;
		}
		return Math.max(MIN_SCALE, Math.min(MAX_SCALE, value));
	}

	/** Высота экранной строки в текущем масштабе. */
	private static int rowH() {
		return Math.round(ROW_H * scale());
	}

	private static int blockHeight(int rows) {
		return PAD * 2 + rows * rowH();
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
		if (visibility <= 0.02f) {
			windowPlace = null;
			return;
		}
		int width = width(guiWidth, panelRight);
		int rows = rows(guiHeight);
		int height = blockHeight(rows);
		Font font = Minecraft.getInstance().font;
		float alpha = visibility;
		// появление — сдвиг от края к месту, уход — обратно
		int x = x(guiWidth, width) + Math.round((1f - visibility) * 10f);
		int y = y(guiHeight, height);
		Theme.panel(graphics, x, y, width, height,
				Theme.alpha(Theme.HUD_BG, alpha), Theme.alpha(Theme.BORDER, alpha));

		if (lines.isEmpty()) {
			windowPlace = null;
			drawHint(graphics, font, x, y, width, height, emptyHint());
			return;
		}
		double position = position();
		int current = currentIndex(position);
		linePosition += (current - linePosition) * SLIDE_STEP;
		// перемотка через пол-альбома: не листаем строки по одной
		if (Math.abs(current - linePosition) > rows) {
			linePosition = current;
		}
		int sungChars = sungChars(position, current);
		// в долгом проигрыше строка уже спета — гасим её, чтобы не «горела» в тишине
		float currentAlpha = inSilence(position, current) ? SILENCE_DIM : 1f;

		int textWidth = width - PAD * 2;
		int left = x + PAD;
		int centerY = y + height / 2 + Math.round((current - linePosition) * rowH());
		float half = rows / 2f;
		// окно вокруг текущей строки: только то, что влезает экранными строками
		int[] range = visibleRows(font, current, textWidth, rows);
		int from = range[0];
		int to = range[1];
		Piece[][] parts = pieces(font, from, to, textWidth);
		int[] tops = rowTops(parts, current - from, centerY);
		fit(tops, parts, y + 2, y + height - 2);
		float[] alphas = new float[parts.length];
		for (int index = 0; index < parts.length; index++) {
			// к краям строки гаснут: видно, что текст продолжается за рамкой
			float distance = Math.abs(from + index - linePosition);
			alphas[index] = distance > half ? 0f : alpha * (1f - distance / (half + 1f));
		}
		windowPlace = new Place(frame, x, y + 2, width, height - 4, left, textWidth, centerY,
				from, to, current);

		graphics.enableScissor(left, y + 2, left + textWidth, y + height - 2);
		drawRows(graphics, font, parts, tops, from, current, left, textWidth, sungChars,
				currentAlpha, alphas, false, hovered);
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
			listPlace = null;
			return;
		}
		Font font = Minecraft.getInstance().font;
		int textWidth = Math.max(20, width - PAD * 2);
		int left = x + PAD;
		// столько строк текст занимает в списке: перенос на две тоже учитывается
		int rows = Math.max(1, (height - PAD) / rowH());
		double position = position();
		int current = currentIndex(position);
		int[] range = visibleRows(font, current, textWidth, rows);
		int from = range[0];
		int to = range[1];
		Piece[][] parts = pieces(font, from, to, textWidth);
		int centerY = y + height / 2;
		int[] tops = rowTops(parts, current - from, centerY);
		fit(tops, parts, y + 2, y + height - 2);
		float[] alphas = new float[parts.length];
		Arrays.fill(alphas, alpha);
		listPlace = new Place(frame, x, y, width, height, left, textWidth, centerY, from, to, current);
		graphics.enableScissor(left, y + 2, left + textWidth, y + height - 2);
		float currentAlpha = inSilence(position, current) ? SILENCE_DIM : 1f;
		drawRows(graphics, font, parts, tops, from, current, left, textWidth,
				sungChars(position, current), currentAlpha, alphas, false, hovered);
		graphics.disableScissor();
		drawCountdown(graphics, font, left + textWidth / 2, tops[0], alpha * currentAlpha, position);
	}

	/**
	 * Вкладка «Текст» в плеере: тот же караоке, но на всю область списка —
	 * крупнее, с названием трека сверху и подсказкой, когда петь нечего.
	 */
	static void renderTab(GuiGraphicsExtractor graphics, int x, int y, int width, int height) {
		Font font = Minecraft.getInstance().font;
		PlayerController player = PlayerController.get();
		MusicTrack shown = player.displayTrack();
		if (shown == null || lines.isEmpty()) {
			tabPlace = null;
			drawHint(graphics, font, x, y, width, height, emptyHint());
			return;
		}
		graphics.text(font, Text.fit(font, shown.displayLine(), width), x, y, Theme.TEXT, Theme.shadow());
		graphics.text(font, Text.fit(font, hint(), width), x, y + 12, Theme.caption(Theme.TEXT_FAINT));
		int top = y + 28;
		int body = Math.max(rowH() * 2, height - 28);
		int textWidth = Math.max(40, width - PAD * 2);
		int left = x + PAD;
		int rows = Math.max(1, (body - PAD) / rowH());
		double position = position();
		int current = currentIndex(position);
		int[] range = visibleRows(font, current, textWidth, rows);
		int from = range[0];
		int to = range[1];
		Piece[][] parts = pieces(font, from, to, textWidth);
		int centerY = top + body / 2;
		int[] tops = rowTops(parts, current - from, centerY);
		fit(tops, parts, top, top + body);
		float[] alphas = new float[parts.length];
		Arrays.fill(alphas, 1f);
		float currentAlpha = inSilence(position, current) ? SILENCE_DIM : 1f;
		tabPlace = new Place(frame, x, top, width, body, left, textWidth, centerY, from, to, current);
		graphics.enableScissor(left, top, left + textWidth, top + body);
		drawRows(graphics, font, parts, tops, from, current, left, textWidth,
				sungChars(position, current), currentAlpha, alphas, false, hovered);
		graphics.disableScissor();
		drawCountdown(graphics, font, left + textWidth / 2, tops[0], currentAlpha, position);
	}

	/**
	 * Текст песни поверх мира: без плашки, по правому краю прямо над хотбаром —
	 * текущая строка и по одной соседней, чтобы видеть, что поётся дальше.
	 * Положение блока задаётся долями экрана в конфиге.
	 */
	static void renderHud(GuiGraphicsExtractor graphics) {
		if (visibility <= 0.02f || lines.isEmpty()) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int guiWidth = graphics.guiWidth();
		int guiHeight = graphics.guiHeight();
		int width = Math.max(MIN_WIDTH, Math.min(MAX_WIDTH, guiWidth / 2));
		DiscboxConfig config = DiscboxConfig.get();
		double position = position();
		int current = currentIndex(position);
		int from = Math.max(0, current - 1);
		int to = Math.min(lines.size() - 1, current + 1);
		Piece[][] parts = pieces(font, from, to, width);
		int[] tops = rowTops(parts, current - from, 0);
		int bottom = tops[parts.length - 1] + parts[parts.length - 1].length * rowH();
		int span = bottom - tops[0];
		// 1 — правый край над хотбаром (как раньше), 0 — левый верхний угол
		int maxLeft = Math.max(MARGIN, guiWidth - width - MARGIN);
		int left = (int) Math.round(MARGIN + (maxLeft - MARGIN) * clamp01(config.lyricsHudX));
		int maxBottom = guiHeight - HOTBAR_GAP;
		int room = Math.max(0, maxBottom - MARGIN - span);
		int shiftY = MARGIN + span + (int) Math.round(room * clamp01(config.lyricsHudY)) - bottom;
		float[] alphas = new float[parts.length];
		for (int index = 0; index < parts.length; index++) {
			tops[index] += shiftY;
			// соседние строки видны, но не спорят с текущей
			alphas[index] = visibility * (from + index == current ? 1f : 0.7f);
		}
		float currentAlpha = inSilence(position, current) ? SILENCE_DIM : 1f;
		int blockBottom = tops[parts.length - 1] + parts[parts.length - 1].length * rowH();
		graphics.enableScissor(left, tops[0], left + width, blockBottom);
		drawRows(graphics, font, parts, tops, from, current, left, width,
				sungChars(position, current), currentAlpha, alphas, false, -1);
		graphics.disableScissor();
		drawCountdown(graphics, font, left + width / 2, tops[0], visibility * currentAlpha, position);
	}

	// ---------------------------------------------------------------- мышь и сдвиг

	/**
	 * Строка под курсором в экранных координатах (уже поделённых на масштаб
	 * окна): по ней строка подсвечивается. Зовётся раз в кадр до отрисовки.
	 */
	static void hover(double mouseX, double mouseY) {
		// раскладка прошлого кадра, а номер кадра — уже для новой отрисовки
		hovered = lineAt(mouseX, mouseY);
		frame++;
	}

	/** Клик по строке: перемотка на её таймкод. false — попали не в текст. */
	static boolean click(double mouseX, double mouseY) {
		int index = lineAt(mouseX, mouseY);
		if (index < 0 || index >= lines.size() || lines.get(index).seconds() < 0) {
			return false;
		}
		PlayerController.get().seek(lines.get(index).seconds() + offset);
		return true;
	}

	/**
	 * Сдвиг текста: +1 — текст позже, -1 — раньше. Запоминается для трека,
	 * поэтому кривой таймкод правится один раз и остаётся исправленным.
	 */
	static boolean shiftOffset(int direction) {
		if (track == null) {
			return false;
		}
		String key = LyricsProvider.keyOf(track);
		if (key.isEmpty()) {
			return false;
		}
		double next = Math.round((offset + direction * OFFSET_STEP) / OFFSET_STEP) * OFFSET_STEP;
		offset = Math.max(-OFFSET_LIMIT, Math.min(OFFSET_LIMIT, next));
		DiscboxConfig config = DiscboxConfig.get();
		config.lyricsOffset.put(key, offset);
		config.save();
		return true;
	}

	/** Текущий сдвиг текста в секундах — для строки состояния. */
	static double offset() {
		return offset;
	}

	/** Позиция для отрисовки: сдвиг текста уже учтён. */
	private static double position() {
		return PlayerController.get().displayPositionSeconds() - offset;
	}

	private static int lineAt(double mouseX, double mouseY) {
		int index = placeAt(windowPlace, mouseX, mouseY);
		if (index < 0) {
			index = placeAt(tabPlace, mouseX, mouseY);
		}
		return index < 0 ? placeAt(listPlace, mouseX, mouseY) : index;
	}

	/** Попадание в блок текста: раскладка та же, что была при отрисовке. */
	private static int placeAt(Place place, double mouseX, double mouseY) {
		if (place == null || place.frame() != frame || lines.isEmpty()) {
			return -1;
		}
		if (mouseX < place.x() || mouseX >= place.x() + place.width()
				|| mouseY < place.y() || mouseY >= place.y() + place.height()) {
			return -1;
		}
		Font font = Minecraft.getInstance().font;
		Piece[][] parts = pieces(font, place.from(), place.to(), place.textWidth());
		int[] tops = rowTops(parts, place.current() - place.from(), place.centerY());
		for (int index = 0; index < parts.length; index++) {
			int top = tops[index];
			if (mouseY >= top && mouseY < top + parts[index].length * rowH()) {
				return place.from() + index;
			}
		}
		return -1;
	}

	// ---------------------------------------------------------------- отсчёт

	/**
	 * Сколько секунд осталось до первых слов песни; 0 — отсчёт не нужен: слова
	 * уже звучат, до них далеко, вступление совсем короткое или у текста нет
	 * таймкодов. Перед каждой строкой счётчик мешал бы читать текст.
	 */
	private static int countdown(double position) {
		if (lines.isEmpty()) {
			return 0;
		}
		double first = lines.get(0).seconds();
		double left = first - position;
		if (first < COUNTDOWN_SHORTEST || left <= 0 || left > COUNTDOWN_MIN) {
			return 0;
		}
		return (int) Math.ceil(left);
	}

	/**
	 * Отсчёт над первой строкой: только цифры, без плашки, цветом самой строки
	 * и чуть меньше её кегля — висит по центру над словами, которые вот-вот
	 * начнут петь, и гаснет на последней доле секунды.
	 */
	private static void drawCountdown(GuiGraphicsExtractor graphics, Font font, int centerX, int lineTop,
			float alpha, double position) {
		int seconds = countdown(position);
		if (seconds <= 0) {
			return;
		}
		double left = lines.get(0).seconds() - position;
		float fade = (float) Math.min(1, left / COUNTDOWN_FADE);
		float scale = 1.5f * scale();
		String label = Integer.toString(seconds);
		int y = lineTop - Math.round(font.lineHeight * scale) - Math.round(6 * scale());
		// ширина цифры, а не подписи: центр не прыгает между 3, 2 и 1
		int box = Math.round(font.width("8") * scale);
		int color = Theme.readable(Theme.caption(Theme.TEXT_DIM), Theme.BG);
		Text.scaled(graphics, font, label, centerX - box / 2, y, scale, Theme.alpha(color, alpha * fade));
	}

	private static String emptyHint() {
		if (loading) {
			return Text.tr("discbox.lyrics.loading");
		}
		if (instrumental) {
			return Text.tr("discbox.lyrics.instrumental");
		}
		return Text.tr("discbox.tab.lyrics.empty");
	}

	/** Подсказка на всю область: подпись по центру. */
	private static void drawHint(GuiGraphicsExtractor graphics, Font font, int x, int y, int width,
			int height, String text) {
		int textWidth = width - PAD * 2;
		String fitted = Text.fit(font, text, textWidth);
		graphics.text(font, fitted, x + PAD + Math.max(0, (textWidth - font.width(fitted)) / 2),
				y + height / 2 - 4, Theme.caption(Theme.TEXT_FAINT));
	}

	private static String hint() {
		return Text.tr(lines.get(0).seconds() < 0
				? "discbox.tab.lyrics.unsynced"
				: "discbox.tab.lyrics.hint");
	}

	/** Сколько символов текущей строки уже спето — от этого идёт заливка. */
	private static int sungChars(double position, int current) {
		return (int) Math.round(lines.get(current).text().length() * lineProgress(position, current));
	}

	/**
	 * Границы видимых строк: от текущей наружу, пока их экранные строки (с
	 * учётом переноса) влезают в {@code screenRows}. Иначе длинная строка
	 * выпирала бы за рамку и её срезало бы границей окна.
	 */
	private static int[] visibleRows(Font font, int current, int textWidth, int screenRows) {
		int budget = Math.max(1, screenRows);
		int used = pieces(font, lines.get(current).text(), textWidth).length;
		int from = current;
		int to = current;
		boolean above = true;
		int stall = 0;
		// берём строки по очереди сверху и снизу, пока влезают все
		while (stall < 2) {
			boolean grown = false;
			if (above ? from > 0 : to + 1 < lines.size()) {
				int need = pieces(font,
						lines.get(above ? from - 1 : to + 1).text(), textWidth).length;
				if (used + need <= budget) {
					used += need;
					if (above) {
						from--;
					} else {
						to++;
					}
					grown = true;
				}
			}
			above = !above;
			stall = grown ? 0 : stall + 1;
		}
		return new int[]{from, to};
	}

	/** Экранные строки строк с {@code from} по {@code to}: один расчёт на кадр. */
	private static Piece[][] pieces(Font font, int from, int to, int textWidth) {
		Piece[][] parts = new Piece[to - from + 1][];
		for (int index = 0; index < parts.length; index++) {
			parts[index] = pieces(font, lines.get(from + index).text(), textWidth);
		}
		return parts;
	}

	/**
	 * Ставит блок строк внутрь области: центр по содержимому, а если оно выше
	 * области — прижимает к её краю. Без этого при переносе блок съезжал
	 * вверх, и верхняя строка попадала под обрез.
	 */
	private static void fit(int[] tops, Piece[][] parts, int top, int bottom) {
		int first = tops[0];
		int last = tops[parts.length - 1] + parts[parts.length - 1].length * rowH();
		int shift = (top + bottom) / 2 - (first + last) / 2;
		if (first + shift < top) {
			shift = top - first;
		}
		if (last + shift > bottom) {
			shift = bottom - last;
		}
		for (int index = 0; index < tops.length; index++) {
			tops[index] += shift;
		}
	}

	/** Верх каждой строки: текущая по центру, остальные — стопкой над и под ней. */
	private static int[] rowTops(Piece[][] parts, int cur, int centerY) {
		int rowH = rowH();
		int[] tops = new int[parts.length];
		tops[cur] = centerY - parts[cur].length * rowH / 2;
		for (int index = cur + 1; index < parts.length; index++) {
			tops[index] = tops[index - 1] + parts[index - 1].length * rowH;
		}
		for (int index = cur - 1; index >= 0; index--) {
			tops[index] = tops[index + 1] - parts[index].length * rowH;
		}
		return tops;
	}

	/**
	 * Рисует готовые экранные строки. Соседние идут с прозрачностью из
	 * {@code alphas}, текущая заливается по спетым символам, строка под курсором
	 * ({@code highlight}) чуть светлее соседей.
	 */
	private static void drawRows(GuiGraphicsExtractor graphics, Font font, Piece[][] parts, int[] tops,
			int from, int current, int left, int textWidth, int sungChars, float currentAlpha,
			float[] alphas, boolean right, int highlight) {
		float scale = scale();
		int rowH = rowH();
		for (int index = 0; index < parts.length; index++) {
			float rowAlpha = alphas == null ? 1f : alphas[index];
			if (rowAlpha <= 0f) {
				continue;
			}
			boolean isCurrent = from + index == current;
			// прошедшие строки чуть темнее будущих: видно, где идёт песня
			int color = from + index < current
					? Theme.caption(Theme.TEXT_DIM) : Theme.caption(Theme.TEXT_FAINT);
			if (from + index == highlight && !isCurrent) {
				color = Theme.caption(Theme.TEXT_DIM);
			}
			Piece[] line = parts[index];
			for (int row = 0; row < line.length; row++) {
				Piece piece = line[row];
				int textY = tops[index] + row * rowH + Math.round(rowH / 2f - 4 * scale);
				int pieceWidth = Math.round(font.width(piece.text()) * scale);
				int textX = right ? left + textWidth - pieceWidth
						: left + Math.max(0, (textWidth - pieceWidth) / 2);
				if (!isCurrent) {
					Text.scaled(graphics, font, piece.text(), textX, textY, scale,
							Theme.alpha(color, rowAlpha));
					continue;
				}
				// у текущей строки от соседей отличается только заливка
				Text.scaled(graphics, font, piece.text(), textX, textY, scale,
						Theme.alpha(Theme.caption(Theme.TEXT_DIM), rowAlpha * currentAlpha), Theme.shadow());
				int filled = sungWidth(font, piece, sungChars);
				if (filled > 0) {
					graphics.enableScissor(textX, textY - 1, textX + filled, textY + rowH - 2);
					Text.scaled(graphics, font, piece.text(), textX, textY, scale,
							Theme.alpha(Theme.ACCENT, rowAlpha * currentAlpha), Theme.shadow());
					graphics.disableScissor();
				}
			}
		}
	}

	/**
	 * Экранные строки одной строки текста в ширину {@code width} (экранные
	 * пиксели): обычно одна, длинная — до {@value #MAX_PART_ROWS}. Переносим по
	 * последнему пробелу, который влезает; остаток, которому не хватило и
	 * последней строки, обрезаем многоточием.
	 */
	private static Piece[] pieces(Font font, String text, int width) {
		int budget = Math.max(1, Math.round(width / scale()));
		String key = budget + "|" + text;
		synchronized (PIECES) {
			Piece[] cached = PIECES.get(key);
			if (cached != null) {
				return cached;
			}
		}
		Piece[] pieces = split(font, text, budget);
		synchronized (PIECES) {
			PIECES.put(key, pieces);
		}
		return pieces;
	}

	private static Piece[] split(Font font, String text, int width) {
		if (text.isEmpty() || font.width(text) <= width) {
			return new Piece[]{new Piece(text, 0)};
		}
		List<Piece> parts = new ArrayList<>(MAX_PART_ROWS);
		int start = 0;
		while (start < text.length() && parts.size() < MAX_PART_ROWS) {
			String rest = text.substring(start);
			boolean last = parts.size() == MAX_PART_ROWS - 1;
			if (last || font.width(rest) <= width) {
				parts.add(new Piece(last ? Text.fit(font, rest, width) : rest, start));
				break;
			}
			int cut = cut(font, rest, width);
			parts.add(new Piece(rest.substring(0, cut).stripTrailing(), start));
			start += cut;
			while (start < text.length() && text.charAt(start) == ' ') {
				start++;
			}
		}
		return parts.toArray(new Piece[0]);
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
		return chars <= 0 ? 0 : Math.round(font.width(piece.text().substring(0, chars)) * scale());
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

	/** Где текст нарисован в последнем кадре: по этому считаются клик и наведение. */
	private record Place(int frame, int x, int y, int width, int height, int left, int textWidth,
			int centerY, int from, int to, int current) {
	}

	/** Кусок строки на экране и номер его первого символа в исходной строке. */
	private record Piece(String text, int from) {
	}
}
