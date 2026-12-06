package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

/**
 * Карточка «сейчас играет»: обложка, название, транспорт, перемотка и звук.
 *
 * <p>Рисуется и поверх мира, и на экранах меню — там же её можно таскать мышью
 * в любое место экрана. Положение хранится долями экрана, поэтому не зависит
 * от разрешения и GUI scale.</p>
 *
 * <p>Раскладка как у карточки из референса: обложка почти во всю высоту слева,
 * справа крупное название и мельче исполнитель, под ними полоса на всю ширину
 * с круглым ползунком, ещё ниже — транспорт по центру и время по краям
 * (слева прошло, справа осталось с минусом). Справа сверху — столбики
 * эквалайзера: они дышат в такт и гаснут, когда звук выключен; нажатие по ним
 * включает и выключает звук.</p>
 *
 * <p>Вся геометрия считается от одного отступа {@link #PAD}, а позиции кнопок
 * и полосы задаются теми же функциями, что и зоны нажатия: нарисованное
 * и кликабельное не могут разъехаться.</p>
 */
final class HudCard {
	static final int WIDTH = 240;
	static final int HEIGHT = 58;

	/** Единый логический отступ карточки — от него считаются все остальные. */
	private static final int PAD = 4;
	/** Скругление карточки и обложки: у референса заметные мягкие углы. */
	private static final int RADIUS = 8;
	private static final int COVER_RADIUS = 6;
	/** Обложка — почти во всю высоту: карточка минус отступы сверху и снизу. */
	private static final int COVER = HEIGHT - PAD * 2;
	private static final int TEXT_X = PAD + COVER + 8;
	/** Название крупнее обычной строки; в пикселях шрифта считаем ту же ширину. */
	private static final float TITLE_SCALE = 1.3f;
	private static final int TITLE_Y = 4;
	/** Исполнитель — обычным шрифтом и приглушённым цветом. */
	private static final int ARTIST_Y = 21;
	/** Полоса на всю ширину справа от обложки. */
	private static final int BAR_Y = 34;
	private static final int BAR_H = 3;
	/** Кружок на полосе: радиус 3 px — видно, но не толще самой полосы. */
	private static final int KNOB = 3;
	private static final int TIME_Y = 42;
	/** Центр иконок транспорта — та же строка, что и время. */
	private static final int CONTROLS_Y = 46;
	/** Шаг кнопок: иконки мелкие, поэтому кнопки стоят плотнее и не «раздуты». */
	private static final int CONTROL_STEP = 19;
	/** Высота всех мелких иконок транспорта — одна и та же, 7 px. */
	private static final int ICON_SIZE = 8;
	/** Столбики эквалайзера в правом верхнем углу. */
	private static final int BARS = 4;
	private static final int BAR_W = 3;
	private static final int BAR_GAP = 2;
	private static final int LEVELS_W = BARS * BAR_W + (BARS - 1) * BAR_GAP;
	private static final int LEVELS_H = 14;
	private static final int LEVELS_Y = PAD + 1;
	/** Зона нажатия по столбикам — с запасом по краям. */
	private static final int LEVELS_ZONE = 4;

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
		if (inLevels(x, y, mouseX, mouseY)) {
			return MUTE;
		}
		// транспорт и время делят одну строку: кнопки — только в своём просвете
		if (mouseY >= y + CONTROLS_Y - 7 && mouseY < y + CONTROLS_Y + 7) {
			double relX = mouseX - (x + controlsX(0) - CONTROL_STEP / 2);
			if (relX >= 0 && relX < CONTROL_STEP * 3) {
				return switch ((int) relX / CONTROL_STEP) {
					case 0 -> PREVIOUS;
					case 1 -> PLAY;
					default -> NEXT;
				};
			}
		}
		if (mouseY >= y + BAR_Y - 4 && mouseY < y + BAR_Y + 8
				&& mouseX >= barLeft(x) && mouseX <= barRight(x)) {
			return PROGRESS;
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
		// карточка: мягкие углы, как у референса, при этом своя рамка пака
		rounded(graphics, x, y, WIDTH, HEIGHT, RADIUS, Theme.alpha(Theme.BORDER, alpha));
		rounded(graphics, x + 1, y + 1, WIDTH - 2, HEIGHT - 2, RADIUS - 1,
				Theme.alpha(Theme.HUD_BG, alpha));

		int coverX = x + PAD;
		int coverY = y + PAD;
		cover(graphics, CoverArt.cover(track), coverX, coverY,
				Theme.alpha(Theme.BORDER, alpha), Theme.alpha(0xFFFFFFFF, alpha),
				Theme.alpha(Theme.TEXT_FAINT, alpha));

		// название крупнее обычной строки, ширина — до столбиков эквалайзера
		int titleWidth = levelsX(x) - 6 - (x + TEXT_X);
		String title = Text.fit(font, track.title(), Math.round(titleWidth / TITLE_SCALE));
		Text.scaled(graphics, font, title, x + TEXT_X, y + TITLE_Y, TITLE_SCALE,
				Theme.alpha(Theme.TEXT, alpha), Theme.shadow());
		String artist = track.artists().isBlank() ? track.durationText() : track.artists();
		graphics.text(font, Text.fit(font, artist, WIDTH - PAD - TEXT_X), x + TEXT_X, y + ARTIST_Y,
				Theme.alpha(Theme.caption(Theme.TEXT_DIM), alpha));

		int hover = mouseX < 0 ? NONE : hit(x, y, mouseX, mouseY);
		int base = Theme.alpha(Theme.TEXT_DIM, alpha);
		int hot = Theme.alpha(Theme.ACCENT, alpha);
		int centerY = y + CONTROLS_Y;

		Icons.previousSmall(graphics, controlsX(x), centerY, hover == PREVIOUS ? hot : base);
		if (player.state() == PlayerController.State.PLAYING) {
			Icons.pause(graphics, controlsX(x) + CONTROL_STEP, centerY, ICON_SIZE,
					hover == PLAY ? hot : base);
		} else {
			Icons.play(graphics, controlsX(x) + CONTROL_STEP, centerY, ICON_SIZE,
					hover == PLAY ? hot : base);
		}
		Icons.nextSmall(graphics, controlsX(x) + CONTROL_STEP * 2, centerY,
				hover == NEXT ? hot : base);

		levels(graphics, x, y, player, alpha, hover == MUTE);

		graphics.text(font, Text.time(player.displayPositionSeconds()), x + TEXT_X, y + TIME_Y,
				Theme.alpha(Theme.caption(Theme.TEXT_FAINT), alpha));
		// справа — сколько осталось: так подпись честно «уходит» к нулю
		double left = Math.max(0, player.displayDurationSeconds() - player.displayPositionSeconds());
		String remaining = "-" + Text.time(left);
		graphics.text(font, remaining, x + WIDTH - PAD - font.width(remaining), y + TIME_Y,
				Theme.alpha(Theme.caption(Theme.TEXT_FAINT), alpha));

		double duration = player.displayDurationSeconds();
		float progress = duration <= 0 ? 0f
				: (float) Math.max(0.0, Math.min(1.0, player.displayPositionSeconds() / duration));
		progress(graphics, barLeft(x), y + BAR_Y, barRight(x) - barLeft(x), progress, alpha);
	}

	/** Перемотка по клику в карточке — по той же геометрии, что и отрисованная полоса. */
	static void seekAt(int cardX, double mouseX) {
		PlayerController player = PlayerController.get();
		double duration = player.displayDurationSeconds();
		if (duration <= 0) {
			return;
		}
		int width = barRight(cardX) - barLeft(cardX);
		float fraction = (float) Math.max(0.0, Math.min(1.0, (mouseX - barLeft(cardX)) / (double) width));
		player.seek(fraction * duration);
	}

	// ---------------------------------------------------------------- геометрия

	/** Центр первой кнопки транспорта: тройка стоит по центру карточки. */
	private static int controlsX(int cardX) {
		return cardX + WIDTH / 2 - CONTROL_STEP;
	}

	/** Левый край столбиков эквалайзера. */
	private static int levelsX(int cardX) {
		return cardX + WIDTH - PAD - LEVELS_W;
	}

	private static boolean inLevels(int cardX, int cardY, double mouseX, double mouseY) {
		int left = levelsX(cardX) - LEVELS_ZONE;
		int top = cardY + LEVELS_Y - LEVELS_ZONE;
		return mouseX >= left && mouseX < left + LEVELS_W + LEVELS_ZONE * 2
				&& mouseY >= top && mouseY < top + LEVELS_H + LEVELS_ZONE * 2;
	}

	private static int barLeft(int cardX) {
		return cardX + TEXT_X;
	}

	private static int barRight(int cardX) {
		return cardX + WIDTH - PAD;
	}

	// ---------------------------------------------------------------- рисование

	/** Скруглённый прямоугольник: ряды сужаются к углам по дуге радиуса. */
	private static void rounded(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int radius, int color) {
		if (w <= 0 || h <= 0) {
			return;
		}
		int r = Math.max(0, Math.min(radius, Math.min(w, h) / 2));
		for (int row = 0; row < h; row++) {
			int inset = 0;
			int edge = Math.min(row, h - 1 - row);
			if (edge < r) {
				int dx = r - edge;
				inset = r - (int) Math.round(Math.sqrt((double) r * r - (double) dx * dx));
			}
			graphics.fill(x + inset, y + row, x + w - inset, y + row + 1, color);
		}
	}

	/** Круг: ползунок на полосе и никакой больше геометрии не нужно. */
	private static void knob(GuiGraphicsExtractor graphics, int centerX, int centerY, int radius, int color) {
		for (int dy = -radius; dy <= radius; dy++) {
			int span = (int) Math.floor(Math.sqrt((double) radius * radius - (double) dy * dy));
			graphics.fill(centerX - span, centerY + dy, centerX + span + 1, centerY + dy + 1, color);
		}
	}

	/** Обложка в скруглённой рамке; без картинки — знак эквалайзера. */
	private static void cover(GuiGraphicsExtractor graphics, Identifier art, int x, int y,
			int border, int tint, int icon) {
		rounded(graphics, x, y, COVER, COVER, COVER_RADIUS, border);
		int inset = 2;
		int side = COVER - inset * 2;
		if (art != null) {
			graphics.blit(RenderPipelines.GUI_TEXTURED, art, x + inset, y + inset, 0f, 0f,
					side, side, side, side, tint);
		} else if (icon != 0) {
			Icons.equalizer(graphics, x + COVER / 2, y + COVER / 2, icon);
		}
	}

	/** Полоса прогресса: серая подложка, акцентная заливка и круглый ползунок. */
	private static void progress(GuiGraphicsExtractor graphics, int x, int y, int w, float fraction,
			float alpha) {
		// подложка чуть светлее карточки: иначе хвост полосы не видно на тёмной теме
		int track = Theme.alpha(Theme.mix(Theme.TRACK, Theme.TEXT, 0.22f), alpha);
		int fill = Theme.alpha(Theme.ACCENT, alpha);
		rounded(graphics, x, y - BAR_H / 2, w, BAR_H, BAR_H / 2 + 1, track);
		int filled = Math.round(w * fraction);
		if (filled > 0) {
			rounded(graphics, x, y - BAR_H / 2, Math.max(BAR_H, filled), BAR_H, BAR_H / 2 + 1, fill);
		}
		// тёмное кольцо вокруг ползунка, чтобы белый кружок читался на светлой заливке
		knob(graphics, x + filled, y, KNOB + 1, Theme.alpha(0x33000000, alpha));
		knob(graphics, x + filled, y, KNOB, Theme.alpha(0xFFFFFFFF, alpha));
	}

	/**
	 * Столбики эквалайзера: дышат в своём темпе, выше — если звук громче.
	 * При выключенном звуке опадают до точек. Клик по ним включает звук обратно.
	 */
	private static void levels(GuiGraphicsExtractor graphics, int x, int y, PlayerController player,
			float alpha, boolean hover) {
		float volume = player.muted() ? 0f : player.volume();
		int color = hover ? Theme.ACCENT : Theme.mix(Theme.ACCENT, 0xFFFFFFFF, 0.35f);
		double time = System.nanoTime() / 1.0e9;
		int left = levelsX(x);
		int top = y + LEVELS_Y;
		for (int index = 0; index < BARS; index++) {
			double wave = Math.sin(time * (2.0 + index * 0.65) + index * 1.7);
			// покой — не ноль: столбики должны читаться и на тихом треке,
			// иначе в паузе виджет выглядит как точки
			float level = (0.45f + 0.55f * (float) ((wave + 1) / 2)) * (0.4f + 0.6f * volume);
			int height = Math.max(2, Math.round(LEVELS_H * level));
			int bx = left + index * (BAR_W + BAR_GAP);
			rounded(graphics, bx, top + LEVELS_H - height, BAR_W, height, BAR_W / 2 + 1,
					Theme.alpha(color, alpha * (0.65f + 0.35f * volume)));
		}
	}
}
