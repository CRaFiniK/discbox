package dev.danik.discbox.client;

import dev.danik.discbox.player.PlayerController;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

/**
 * Транспортная кнопка на ванильном {@link Button}: нажатия, звук клика и
 * навигация с клавиатуры обрабатываются игрой, а рисуем мы сами — тёмный фон
 * и векторную иконку вместо стандартного спрайта.
 */
final class IconButton extends Button {
	/** Что рисовать внутри кнопки. PLAYBACK сам смотрит на состояние плеера. */
	enum Glyph {
		PREVIOUS,
		PLAYBACK,
		NEXT
	}

	private final Glyph glyph;
	private final boolean primary;

	private IconButton(int x, int y, int width, int height, Glyph glyph, boolean primary, OnPress onPress) {
		super(x, y, width, height, Component.empty(), onPress, DEFAULT_NARRATION);
		this.glyph = glyph;
		this.primary = primary;
	}

	static IconButton transport(int x, int y, int width, int height, Glyph glyph, boolean primary, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, primary, onPress);
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = getX();
		int y = getY();
		int width = getWidth();
		int height = getHeight();
		boolean hovered = isHovered();

		PlayerController player = PlayerController.get();
		boolean ready = player.current() != null;

		int background;
		if (primary) {
			background = !ready ? 0xFF4A3D0A : (hovered ? Theme.ACCENT_HI : Theme.ACCENT);
		} else {
			background = hovered ? Theme.BTN_HOVER : Theme.BTN;
		}

		// Непрозрачная заливка полностью перекрывает ванильный спрайт,
		// поверх неё — своя кнопка со скруглёнными углами.
		graphics.fill(x, y, x + width, y + height, 0xFF141419);
		Theme.rounded(graphics, x, y, width, height, background);

		int centerX = x + width / 2;
		int centerY = y + height / 2;
		int color = primary ? (ready ? 0xFF1A1A1A : 0xFF8A7638) : Theme.TEXT;

		switch (glyph) {
			case PREVIOUS -> Icons.previous(graphics, centerX, centerY, color);
			case NEXT -> Icons.next(graphics, centerX, centerY, color);
			case PLAYBACK -> {
				if (player.state() == PlayerController.State.PLAYING) {
					Icons.pause(graphics, centerX, centerY, color);
				} else {
					Icons.play(graphics, centerX, centerY, 11, color);
				}
			}
		}
	}
}
