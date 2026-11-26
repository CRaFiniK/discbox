package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Все кнопки мода — на ванильном {@link Button}: нажатия, звук клика, фокус и
 * навигация с клавиатуры обрабатываются игрой, а рисуем мы сами — тёмный фон,
 * векторную иконку и подпись вместо стандартного спрайта.
 */
final class IconButton extends Button {
	/** Что нарисовать слева от подписи. */
	enum Glyph {
		NONE,
		PREVIOUS,
		PLAYBACK,
		NEXT,
		ENTER,
		SEARCH,
		EQUALIZER,
		HEART,
		CARD,
		LIST,
		CLOSE
	}

	/** Как выглядит кнопка. */
	enum Tone {
		/** Акцентная (главная) — play/pause. */
		PRIMARY,
		/** Обычная тёмная. */
		SECONDARY,
		/** Активная вкладка сервиса. */
		TAB_ACTIVE,
		/** Неактивная вкладка сервиса. */
		TAB_INACTIVE
	}

	/** Ширина блока иконки в кнопке с подписью: иконки мельче, блок — с запасом. */
	private static final int ICON_BLOCK = 12;
	/** Зазор между иконкой и подписью. */
	private static final int ICON_GAP = 4;

	private final Glyph glyph;
	private final Tone tone;
	/** Подпись рисуем только у кнопок с текстом; у иконочных она нужна для навигации. */
	private final boolean showLabel;

	private IconButton(int x, int y, int width, int height, Glyph glyph, Component label, Tone tone,
			boolean showLabel, OnPress onPress) {
		super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
		this.glyph = glyph;
		this.tone = tone;
		this.showLabel = showLabel;
	}

	static IconButton of(int x, int y, int width, int height, Glyph glyph, Tone tone, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, Component.empty(), tone, true, onPress);
	}

	static IconButton of(int x, int y, int width, int height, Glyph glyph, Component label, Tone tone, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, label, tone, true, onPress);
	}

	/** Кнопка только с иконкой; {@code narration} читается озвучкой, но не рисуется. */
	static IconButton icon(int x, int y, int width, int height, Glyph glyph, Tone tone, Component narration,
			OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, narration, tone, false, onPress);
	}

	static IconButton tab(int x, int y, int width, int height, Component label, boolean active, OnPress onPress) {
		return new IconButton(x, y, width, height, Glyph.NONE, label,
				active ? Tone.TAB_ACTIVE : Tone.TAB_INACTIVE, true, onPress);
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = getX();
		int y = getY();
		int width = getWidth();
		int height = getHeight();
		boolean hovered = isHovered();
		boolean ready = PlayerController.get().current() != null;
		boolean tab = tone == Tone.TAB_ACTIVE || tone == Tone.TAB_INACTIVE;

		int background = switch (tone) {
			case PRIMARY -> ready ? (hovered ? Theme.ACCENT_HI : Theme.ACCENT) : 0xFF4A3D0A;
			case SECONDARY -> hovered ? Theme.BTN_HOVER : Theme.BTN;
			default -> 0;
		};
		int contentColor = switch (tone) {
			case PRIMARY -> ready ? 0xFF1A1A1A : 0xFF8A7638;
			case SECONDARY -> Theme.TEXT;
			case TAB_ACTIVE -> Theme.ACCENT;
			case TAB_INACTIVE -> hovered ? Theme.TEXT : Theme.TEXT_DIM;
		};

		// Непрозрачная заливка перекрывает ванильный спрайт кнопки, поверх неё —
		// своя кнопка со скруглёнными углами. Цвет маски — фон, на котором кнопка
		// лежит: иначе по углам скругления оставался бы чёрный квадрат.
		// У вкладок сервисов своего фона нет — остаётся только текст.
		graphics.fill(x, y, x + width, y + height, Theme.BG);
		if (!tab) {
			Theme.rounded(graphics, x, y, width, height, background);
		}

		int centerY = y + height / 2;
		Font font = Minecraft.getInstance().font;
		String label = showLabel ? getMessage().getString() : "";
		int labelWidth = label.isEmpty() ? 0 : font.width(label);
		int glyphX = x + width / 2;
		int textX = x + (width - labelWidth) / 2;

		if (!label.isEmpty() && glyph != Glyph.NONE) {
			// иконка и подпись центрируются вместе: при фиксированном отступе
			// справа оставался заметно больший отступ, чем слева
			int groupX = x + Math.max(8, (width - ICON_BLOCK - ICON_GAP - labelWidth) / 2);
			glyphX = groupX + ICON_BLOCK / 2;
			textX = groupX + ICON_BLOCK + ICON_GAP;
		}

		if (glyph != Glyph.NONE) {
			int iconX = glyphX;
			switch (glyph) {
				case PREVIOUS -> Icons.previous(graphics, iconX, centerY, contentColor);
				case NEXT -> Icons.next(graphics, iconX, centerY, contentColor);
				case PLAYBACK -> {
					if (PlayerController.get().state() == PlayerController.State.PLAYING) {
						Icons.pause(graphics, iconX, centerY, contentColor);
					} else {
						Icons.play(graphics, iconX, centerY, 11, contentColor);
					}
				}
				case ENTER -> Icons.enter(graphics, iconX, centerY, contentColor);
				case SEARCH -> Icons.search(graphics, iconX, centerY, contentColor);
				case LIST -> Icons.list(graphics, iconX, centerY, contentColor);
				case CLOSE -> Icons.close(graphics, iconX, centerY, contentColor);
				case EQUALIZER -> Icons.equalizer(graphics, iconX, centerY, Theme.ACCENT);
				case HEART -> Icons.heart(graphics, iconX, centerY, Theme.ACCENT);
				case CARD -> Icons.card(graphics, iconX, centerY,
						DiscboxConfig.get().hudHidden ? Theme.TEXT_FAINT : Theme.ACCENT);
				case NONE -> {
			}
			}
		}

		if (!label.isEmpty()) {
			graphics.text(font, label, textX, centerY - 4, contentColor);
		}
	}
}
