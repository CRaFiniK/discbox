package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Карточка «сейчас играет»: обложка, название, транспорт, перемотка и звук.
 *
 * <p>Рисуется на экранах меню — там же её можно таскать мышью в любое место
 * экрана; в мире вместо неё идёт текстовый HUD ({@link #renderCompact}).
 * Положение хранится долями экрана, поэтому не зависит от разрешения и GUI
 * scale.</p>
 *
 * <p>Вся геометрия считается от одного отступа {@link #PAD}, а позиции кнопок
 * и полосы задаются теми же функциями, что и зоны нажатия: нарисованное
 * и кликабельное не могут разъехаться.</p>
 */
final class HudCard {
	static final int WIDTH = 196;
	static final int HEIGHT = 58;

	/** Единый логический отступ карточки — от него считаются все остальные. */
	private static final int PAD = 7;
	private static final int COVER = 30;
	private static final int TEXT_X = PAD + COVER + 8;
	/**
	 * Транспорт выровнен по тексту, а не по обложке: группа кнопок сдвинута
	 * влево на 4 px, чтобы иконки стояли под строками заголовка и исполнителя.
	 */
	private static final int CONTROLS_X = TEXT_X - 4;
	/**
	 * Строки текста выровнены по обложке (она занимает {@code PAD..PAD+COVER}), а
	 * не начинаются выше её верхнего края: заголовок на 2 px ниже рамки, чтобы
	 * колонка «заголовок — исполнитель — транспорт» вставала по центру обложки.
	 */
	private static final int TITLE_Y = 9;
	/** Строки идут с обычным шагом шрифта (9 px): исполнитель ближе к названию. */
	private static final int ARTIST_Y = 18;
	/** Центр иконок транспорта: ниже исполнителя, чтобы кнопки не липли к тексту. */
	private static final int ICONS_Y = 35;
	/** Шаг кнопок: иконки мелкие, поэтому кнопки стоят плотнее и не «раздуты». */
	private static final int CONTROL_STEP = 17;
	/** Высота зоны нажатия транспорта (иконки мельче, зона — с запасом). */
	private static final int CONTROL_ZONE_H = 14;
	/** Высота всех мелких иконок транспорта — одна и та же, 7 px. */
	private static final int ICON_SIZE = 7;
	private static final int PROGRESS_Y = 45;
	private static final int PROGRESS_H = 3;
	/** Ширина иконки динамика вместе с «волнами». */
	private static final int SPEAKER_W = 12;
	/** Центр иконки звука — в верхнем правом углу карточки. */
	private static final int SPEAKER_Y = PAD + 4;
	/** Зона нажатия динамика (с запасом по краям иконки). */
	private static final int SPEAKER_ZONE_W = SPEAKER_W + 8;
	private static final int SPEAKER_ZONE_H = 14;
	private static final int SPEAKER_ZONE_TOP = SPEAKER_Y - SPEAKER_ZONE_H / 2;
	/** Минимальная ширина полосы, чтобы по ней можно было попасть. */
	private static final int PROGRESS_MIN_W = 24;
	/** Текстовый HUD в мире: строки по 10 px у правого края над хотбаром. */
	private static final int HUD_LINE = 10;
	private static final int HUD_RIGHT = 8;
	/** Высота хотбара: текст стоит сразу над ним, а не в его полосе. */
	private static final int HOTBAR_H = 22;
	private static final int HUD_GAP = 4;

	static final int NONE = 0;
	static final int BODY = 1;
	static final int PREVIOUS = 2;
	static final int PLAY = 3;
	static final int NEXT = 4;
	static final int MUTE = 5;
	static final int PROGRESS = 6;

	private HudCard() {
	}

	/** Есть ли что показывать (и не выключен ли HUD). */
	static boolean visible() {
		return !DiscboxConfig.get().hudHidden && PlayerController.get().current() != null;
	}

	static int x(int guiWidth) {
		int max = Math.max(0, guiWidth - WIDTH);
		return Math.max(0, Math.min(max, Math.round(DiscboxConfig.get().hudX * max)));
	}

	static int y(int guiHeight) {
		int max = Math.max(0, guiHeight - HEIGHT);
		return Math.max(0, Math.min(max, Math.round(DiscboxConfig.get().hudY * max)));
	}

	/** Запоминает положение после перетаскивания. */
	static void moveTo(int left, int top, int guiWidth, int guiHeight) {
		int maxX = Math.max(0, guiWidth - WIDTH);
		int maxY = Math.max(0, guiHeight - HEIGHT);
		int clampedX = Math.max(0, Math.min(maxX, left));
		int clampedY = Math.max(0, Math.min(maxY, top));
		DiscboxConfig config = DiscboxConfig.get();
		config.hudX = maxX == 0 ? 0f : clampedX / (float) maxX;
		config.hudY = maxY == 0 ? 0f : clampedY / (float) maxY;
	}

	/** Куда попал курсор: BODY — тащить карточку, остальное — действие. */
	static int hit(int x, int y, double mouseX, double mouseY) {
		if (mouseX < x || mouseX >= x + WIDTH || mouseY < y || mouseY >= y + HEIGHT) {
			return NONE;
		}
		if (inSpeaker(x, y, mouseX, mouseY)) {
			return MUTE;
		}
		if (mouseY >= y + PROGRESS_Y - 5) {
			return PROGRESS;
		}

		int controlsTop = y + ICONS_Y - CONTROL_ZONE_H / 2;
		if (mouseY >= controlsTop && mouseY < controlsTop + CONTROL_ZONE_H) {
			double relX = mouseX - (x + CONTROLS_X);
			if (relX >= 0 && relX < CONTROL_STEP * 3) {
				return switch ((int) relX / CONTROL_STEP) {
					case 0 -> PREVIOUS;
					case 1 -> PLAY;
					default -> NEXT;
				};
			}
		}
		return BODY;
	}

	static void render(GuiGraphicsExtractor graphics, int x, int y, int mouseX, int mouseY, float alpha) {
		PlayerController player = PlayerController.get();
		MusicTrack track = player.displayTrack();
		if (track == null || alpha <= 0.02f) {
			return;
		}

		Font font = Minecraft.getInstance().font;
		Theme.panel(graphics, x, y, WIDTH, HEIGHT,
				Theme.alpha(Theme.HUD_BG, alpha), Theme.alpha(Theme.BORDER, alpha));

		// обложка в рамке пака; картинка лежит внутри тёмной грани
		int coverX = x + PAD;
		int coverY = y + PAD;
		Theme.cover(graphics, CoverArt.cover(track), coverX, coverY, COVER,
				Theme.alpha(Theme.BORDER, alpha), Theme.alpha(Theme.TRACK, alpha),
				Theme.alpha(Theme.TEXT_FAINT, alpha), Theme.alpha(0xFFFFFFFF, alpha));

		// название короче: справа в той же строке стоит иконка звука
		int titleWidth = speakerX(x) - 6 - (x + TEXT_X);
		graphics.text(font, Text.fit(font, track.title(), titleWidth), x + TEXT_X, y + TITLE_Y,
				Theme.alpha(Theme.TEXT, alpha), Theme.shadow());
		String artist = track.artists().isBlank() ? track.durationText() : track.artists();
		graphics.text(font, Text.fit(font, artist, WIDTH - PAD - TEXT_X), x + TEXT_X, y + ARTIST_Y,
				Theme.alpha(Theme.caption(Theme.TEXT_DIM), alpha));

		int hover = mouseX < 0 ? NONE : hit(x, y, mouseX, mouseY);
		int base = Theme.alpha(Theme.TEXT_DIM, alpha);
		int hot = Theme.alpha(Theme.ACCENT, alpha);
		int centerY = y + ICONS_Y;

		Icons.previousSmall(graphics, transportX(x, 0), centerY, hover == PREVIOUS ? hot : base);
		if (player.state() == PlayerController.State.PLAYING) {
			Icons.pause(graphics, transportX(x, 1), centerY, ICON_SIZE, hover == PLAY ? hot : base);
		} else {
			Icons.play(graphics, transportX(x, 1), centerY, ICON_SIZE, hover == PLAY ? hot : base);
		}
		Icons.nextSmall(graphics, transportX(x, 2), centerY, hover == NEXT ? hot : base);
		Icons.speakerSmall(graphics, speakerX(x), y + SPEAKER_Y - 4, player.volume(),
				player.muted() || hover == MUTE ? hot : base);

		// время — в правом углу прямо у полосы, сама полоса занимает остаток строки
		String time = timeText(player);
		graphics.text(font, time, x + WIDTH - PAD - font.width(time), y + PROGRESS_Y - 3,
				Theme.alpha(Theme.caption(Theme.TEXT_FAINT), alpha));

		double duration = player.displayDurationSeconds();
		float progress = duration <= 0 ? 0f
				: (float) Math.max(0.0, Math.min(1.0, player.displayPositionSeconds() / duration));
		Theme.bar(graphics, barLeft(x), y + PROGRESS_Y, barWidth(player, font), PROGRESS_H, progress,
				Theme.alpha(Theme.ACCENT, alpha), Theme.alpha(Theme.TRACK, alpha), false);
	}

	/**
	 * HUD в мире без плашки: только название, исполнитель и время по правому
	 * краю, сразу над хотбаром. Обложка и кнопки остаются в карточке меню —
	 * в мире по ним всё равно не попасть мышью.
	 */
	static void renderCompact(GuiGraphicsExtractor graphics, float alpha) {
		PlayerController player = PlayerController.get();
		MusicTrack track = player.displayTrack();
		if (track == null || alpha <= 0.02f) {
			return;
		}
		Font font = Minecraft.getInstance().font;
		int right = graphics.guiWidth() - HUD_RIGHT;
		int maxWidth = Math.max(60, Math.min(200, graphics.guiWidth() / 3));
		String title = Text.fit(font, track.title(), maxWidth);
		String artist = Text.fit(font,
				track.artists().isBlank() ? track.durationText() : track.artists(), maxWidth);
		String time = Text.time(player.displayPositionSeconds()) + " / "
				+ Text.time(player.displayDurationSeconds());
		int top = graphics.guiHeight() - HOTBAR_H - HUD_GAP - HUD_LINE * 3;
		// тень — как у названия мода: в светлой теме её нет, там она грязнит буквы
		graphics.text(font, title, right - font.width(title), top,
				Theme.alpha(Theme.TEXT, alpha), Theme.shadow());
		graphics.text(font, artist, right - font.width(artist), top + HUD_LINE,
				Theme.alpha(Theme.caption(Theme.TEXT_DIM), alpha), Theme.shadow());
		graphics.text(font, time, right - font.width(time), top + HUD_LINE * 2,
				Theme.alpha(Theme.caption(Theme.TEXT_FAINT), alpha), Theme.shadow());
	}

	/** Перемотка по клику в карточке — по той же геометрии, что и отрисованная полоса. */
	static void seekAt(int cardX, double mouseX) {
		PlayerController player = PlayerController.get();
		double duration = player.displayDurationSeconds();
		if (duration <= 0) {
			return;
		}
		float fraction = (float) Math.max(0.0, Math.min(1.0,
				(mouseX - barLeft(cardX)) / (double) barWidth(player, Minecraft.getInstance().font)));
		player.seek(fraction * duration);
	}

	/** Центр кнопки транспорта: 0 — «предыдущая», 1 — play, 2 — «следующая». */
	private static int transportX(int cardX, int button) {
		return cardX + CONTROLS_X + CONTROL_STEP / 2 + button * CONTROL_STEP;
	}

	/** Левый край иконки динамика. */
	private static int speakerX(int cardX) {
		return cardX + WIDTH - PAD - SPEAKER_W;
	}

	/** Попал ли курсор в зону иконки звука. */
	private static boolean inSpeaker(int cardX, int cardY, double mouseX, double mouseY) {
		int left = speakerX(cardX) - (SPEAKER_ZONE_W - SPEAKER_W) / 2;
		return mouseX >= left && mouseX < left + SPEAKER_ZONE_W
				&& mouseY >= cardY + SPEAKER_ZONE_TOP && mouseY < cardY + SPEAKER_ZONE_TOP + SPEAKER_ZONE_H;
	}

	/** Левый край полосы прогресса. */
	private static int barLeft(int cardX) {
		return cardX + PAD;
	}

	/** Полоса занимает строку без места под время справа. */
	private static int barWidth(PlayerController player, Font font) {
		return Math.max(PROGRESS_MIN_W, WIDTH - PAD * 2 - font.width(timeText(player)) - 8);
	}

	private static String timeText(PlayerController player) {
		return Text.time(player.displayPositionSeconds()) + " / " + Text.time(player.displayDurationSeconds());
	}
}
