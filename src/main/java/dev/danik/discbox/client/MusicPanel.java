package dev.danik.discbox.client;

import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.player.Repeat;
import dev.danik.discbox.provider.MusicTrack;
import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.List;

/**
 * Музыка внутри меню IntegrationMod: своя вкладка с очередью, транспортом,
 * громкостью и часами трека.
 *
 * <p>Панель без виджетов: экран чужой, поэтому всё рисуется и попадается здесь
 * же, в прямоугольнике их контента. Кнопка «Плеер» открывает полное окно с
 * поиском и настройками.</p>
 */
public final class MusicPanel {
	private static final int HEADER_H = 22;
	/** Нижний блок: трек, полоса, транспорт и громкость. */
	private static final int BOTTOM_H = 72;
	private static final int BTN_H = 22;
	private static final int GAP = 5;

	private final TrackList list = new TrackList();

	private int x;
	private int y;
	private int w;
	private int h;
	private int contentBottom;

	private int seekX;
	private int seekY;
	private int seekW;
	private int prevX;
	private int playX;
	private int nextX;
	private int transportY;
	private int shuffleX;
	private int repeatX;
	private int volumeIconX;
	private int volumeX;
	private int volumeY;
	private int volumeW;
	/** Громкость тянут зажатой мышью, как в полном окне. */
	private boolean draggingVolume;
	private int partyX;
	private int partyW;
	private int openX;
	private int openY;
	private int openW;
	private int openH;

	public void draw(GuiGraphicsExtractor graphics, Font font, int x, int y, int w, int h,
			double mouseX, double mouseY) {
		this.x = x;
		this.y = y;
		this.w = w;
		this.h = h;
		PlayerController player = PlayerController.get();
		List<MusicTrack> queue = player.queue();
		contentBottom = y + h - BOTTOM_H;

		// шапка: заголовок, счётчик очереди, совместная прослушка и полное окно
		// шапка как у их разделов: заголовок в 1.5×, счётчик и кнопки справа
		Text.title(graphics, font, Text.tr("discbox.integration.music"), x, y + 2, Theme.TEXT);
		openW = 84;
		openH = 18;
		openX = x + w - openW;
		openY = y + 1;
		partyW = 18;
		partyX = openX - 6 - partyW;
		boolean partyHover = inside(mouseX, mouseY, partyX, openY, partyW, openH);
		Theme.panel(graphics, partyX, openY, partyW, openH, partyHover ? Theme.BTN_HOVER : Theme.BTN,
				partyHover ? Theme.ACCENT : Theme.EDGE);
		Icons.people(graphics, partyX + partyW / 2, openY + openH / 2,
				partyHover ? Theme.ACCENT : Theme.TEXT_DIM);
		String count = Text.tr("discbox.integration.count", queue.size());
		int countX = partyX - 10 - font.width(count);
		graphics.text(font, count, countX, y + 6, Theme.caption(Theme.TEXT_FAINT));
		boolean openHover = inside(mouseX, mouseY, openX, openY, openW, openH);
		Theme.panel(graphics, openX, openY, openW, openH, openHover ? Theme.BTN_HOVER : Theme.BTN,
				openHover ? Theme.ACCENT : Theme.EDGE);
		String openLabel = Text.tr("discbox.integration.open");
		graphics.text(font, openLabel, openX + (openW - font.width(openLabel)) / 2, openY + 5,
				openHover ? Theme.TEXT : Theme.TEXT_DIM);

		// очередь: строки, прокрутка и попадания — из общего списка плеера
		int listY = y + HEADER_H;
		list.setWell(false);
		list.layout(x, listY, w, Math.max(TrackList.ROW_H * 2, contentBottom - listY - 4));
		list.draw(graphics, font, queue, player.displayTrack(), mouseX, mouseY,
				Text.tr("discbox.queue.empty"));

		drawNowPlaying(graphics, font, player, mouseX, mouseY);
	}

	private void drawNowPlaying(GuiGraphicsExtractor graphics, Font font, PlayerController player,
			double mouseX, double mouseY) {
		MusicTrack current = player.displayTrack();
		int coverSize = 28;
		int textX = x;
		if (current != null) {
			Theme.cover(graphics, CoverArt.cover(current), x, contentBottom, coverSize,
					Theme.BORDER, Theme.TRACK, Theme.TEXT_FAINT);
			textX = x + coverSize + 8;
		}
		double duration = player.displayDurationSeconds();
		double position = player.displayPositionSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, position / duration);
		int timeRight = x + w;
		String time = Text.time(position) + " / " + Text.time(duration);
		graphics.text(font, time, timeRight - font.width(time), contentBottom + 2, Theme.caption(Theme.TEXT_FAINT));

		int textW = Math.max(30, timeRight - 60 - textX);
		if (current == null) {
			graphics.text(font, Text.tr("discbox.now.nothing"), textX, contentBottom + 2, Theme.TEXT_FAINT);
		} else {
			// название крупнее, автор — обычной строкой под ним, как в окне плеера
			Text.scaled(graphics, font, Text.fit(font, current.title(), (int) (textW / 1.25f)),
					textX, contentBottom + 2, 1.25f, Theme.TEXT);
			graphics.text(font, Text.fit(font, current.artists(), textW), textX, contentBottom + 14,
					Theme.caption(Theme.TEXT_DIM));
		}

		seekX = x;
		seekY = contentBottom + 33;
		seekW = w;
		// дорожка тонкая, как у их ползунков
		Theme.bar(graphics, seekX, seekY, seekW, 3, progress, Theme.ACCENT, Theme.TRACK, true);

		// транспорт по центру, режимы по бокам, громкость слева — как в окне плеера
		transportY = contentBottom + 42;
		int prevW = 28;
		int playW = 38;
		int nextW = 28;
		int groupW = prevW + GAP + playW + GAP + nextW;
		int groupX = x + (w - groupW) / 2;
		prevX = groupX;
		playX = prevX + prevW + GAP;
		nextX = playX + playW + GAP;
		boolean playing = player.state() == PlayerController.State.PLAYING;

		button(graphics, prevX, transportY, prevW, BTN_H, mouseX, mouseY);
		Icons.previous(graphics, prevX + prevW / 2, transportY + BTN_H / 2, Theme.TEXT);
		button(graphics, playX, transportY, playW, BTN_H, mouseX, mouseY);
		if (playing) {
			Icons.pause(graphics, playX + playW / 2, transportY + BTN_H / 2, 10, Theme.TEXT);
		} else {
			Icons.play(graphics, playX + playW / 2, transportY + BTN_H / 2, 10, Theme.TEXT);
		}
		button(graphics, nextX, transportY, nextW, BTN_H, mouseX, mouseY);
		Icons.next(graphics, nextX + nextW / 2, transportY + BTN_H / 2, Theme.TEXT);

		int modeY = transportY + (BTN_H - 18) / 2;
		shuffleX = prevX - 10 - 18;
		repeatX = nextX + nextW + 10;
		mode(graphics, shuffleX, modeY, Icons::shuffle, player.shuffle(), mouseX, mouseY);
		mode(graphics, repeatX, modeY, Icons::repeat, player.repeat() != Repeat.OFF,
				mouseX, mouseY);

		// громкость слева: значок, затем шкала, как в полном окне
		volumeIconX = x;
		volumeX = volumeIconX + 16;
		// полоса и значок — на одной осевой линии транспорта
		volumeY = transportY + BTN_H / 2 - 1;
		volumeW = Math.max(24, shuffleX - 12 - volumeX);
		boolean volumeHover = overVolume(mouseX, mouseY);
		Icons.speaker(graphics, volumeIconX, transportY + BTN_H / 2 - 6, player.volume(),
				volumeHover || draggingVolume ? Theme.ACCENT : Theme.TEXT_DIM);
		Theme.bar(graphics, volumeX, volumeY, volumeW, 3, player.volume(),
				volumeHover || draggingVolume ? Theme.ACCENT : Theme.TEXT_DIM, Theme.TRACK,
				volumeHover || draggingVolume);
	}

	private void button(GuiGraphicsExtractor graphics, int bx, int by, int bw, int bh, double mouseX, double mouseY) {
		boolean hover = inside(mouseX, mouseY, bx, by, bw, bh);
		Theme.panel(graphics, bx, by, bw, bh, hover ? Theme.BTN_HOVER : Theme.BTN,
				hover ? Theme.ACCENT : Theme.EDGE);
	}

	/** Мелкая кнопка режима: иконка без плашки, активная — акцентом. */
	private void mode(GuiGraphicsExtractor graphics, int mx, int my, ModeIcon icon, boolean on,
			double mouseX, double mouseY) {
		// плашка у режима есть всегда: без неё значки висели в воздухе
		boolean hover = inside(mouseX, mouseY, mx, my, 18, 18);
		Theme.panel(graphics, mx, my, 18, 18, hover ? Theme.BTN_HOVER : Theme.BTN,
				on ? Theme.ACCENT : (hover ? Theme.ACCENT : Theme.EDGE));
		int color = on ? Theme.ACCENT : (hover ? Theme.TEXT : Theme.TEXT_DIM);
		icon.draw(graphics, mx + 9, my + 9, color);
	}

	private interface ModeIcon {
		void draw(GuiGraphicsExtractor graphics, int centerX, int centerY, int color);
	}

	/** Клик внутри нашей панели; true — событие забрали. */
	public boolean click(double mouseX, double mouseY, int button) {
		PlayerController player = PlayerController.get();
		if (!inside(mouseX, mouseY, x, y, w, h)) {
			return false;
		}
		// новое нажатие заканчивает прежнее перетаскивание громкости
		draggingVolume = false;
		if (inside(mouseX, mouseY, partyX, openY, partyW, openH)) {
			Minecraft.getInstance().setScreenAndShow(new PartyScreen());
			return true;
		}
		if (inside(mouseX, mouseY, openX, openY, openW, openH)) {
			DiscboxClient.openFullPlayer();
			return true;
		}
		if (inside(mouseX, mouseY, playX, transportY, 38, BTN_H)) {
			player.togglePause();
			return true;
		}
		if (inside(mouseX, mouseY, prevX, transportY, 28, BTN_H)) {
			player.previous();
			return true;
		}
		if (inside(mouseX, mouseY, nextX, transportY, 28, BTN_H)) {
			player.next();
			return true;
		}
		if (inside(mouseX, mouseY, shuffleX, transportY + (BTN_H - 18) / 2, 18, 18)) {
			player.toggleShuffle();
			return true;
		}
		if (inside(mouseX, mouseY, repeatX, transportY + (BTN_H - 18) / 2, 18, 18)) {
			player.cycleRepeat();
			return true;
		}
		if (overVolume(mouseX, mouseY)) {
			if (inside(mouseX, mouseY, volumeX, transportY, volumeW + 6, BTN_H)) {
				draggingVolume = true;
				applyVolumeAt(mouseX);
			} else {
				player.toggleMute();
			}
			return true;
		}
		if (inside(mouseX, mouseY, seekX, seekY - 4, seekW, 13)) {
			double fraction = Math.max(0.0, Math.min(1.0, (mouseX - seekX) / (double) seekW));
			player.seek(fraction * player.displayDurationSeconds());
			return true;
		}
		List<MusicTrack> queue = player.queue();
		int row = list.rowAt(mouseX, mouseY, queue.size());
		if (row >= 0) {
			player.playQueue(queue, row, player.endless());
			return true;
		}
		return true;
	}

	/** Зажатая громкость тянется за курсором, как в полном окне. */
	public boolean drag(double mouseX, double mouseY) {
		if (!draggingVolume) {
			return false;
		}
		applyVolumeAt(mouseX);
		return true;
	}

	/** Отпущенная мышь больше не тянет громкость. */
	public void releaseDrag() {
		draggingVolume = false;
	}

	private void applyVolumeAt(double mouseX) {
		float volume = (float) Math.max(0.0, Math.min(1.0, (mouseX - volumeX) / (double) volumeW));
		PlayerController.get().setVolume(volume);
	}

	private boolean overVolume(double mouseX, double mouseY) {
		return inside(mouseX, mouseY, volumeIconX - 3, transportY,
				volumeX + volumeW - volumeIconX + 3, BTN_H);
	}

	/** Колесо над очередью: список листается, как в их меню. */
	public void scroll(double vertical) {
		list.scrollBy(-(int) Math.signum(vertical), PlayerController.get().queue().size());
	}

	/** Пробел и стрелки работают, как в полном окне. */
	public boolean key(int key) {
		PlayerController player = PlayerController.get();
		if (key == InputConstants.KEY_SPACE) {
			player.togglePause();
			return true;
		}
		if (key == InputConstants.KEY_LEFT) {
			player.previous();
			return true;
		}
		if (key == InputConstants.KEY_RIGHT) {
			player.next();
			return true;
		}
		return false;
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
