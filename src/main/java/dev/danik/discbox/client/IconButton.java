package dev.danik.discbox.client;

import dev.danik.discbox.player.Repeat;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.party.Party;
import dev.danik.discbox.player.PlayerController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;

/**
 * Все кнопки мода — на ванильном {@link Button}: нажатия, звук клика, фокус и
 * навигация с клавиатуры обрабатываются игрой, а рисуем мы сами — плоскую
 * плашку с рамкой, векторную иконку и подпись вместо стандартного спрайта.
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
		CLOSE,
		PALETTE,
		PARTY,
		KEY,
		FOLDER,
		SHUFFLE,
		REPEAT,
		SLIDERS
	}

	/** Как выглядит кнопка. */
	enum Tone {
		/** Акцентная (главная) — play/pause. */
		PRIMARY,
		/** Обычная тёмная. */
		SECONDARY,
	}

	/** Ширина блока иконки в кнопке с подписью: иконки мельче, блок — с запасом. */
	private static final int ICON_BLOCK = 12;
	/** Зазор между иконкой и подписью. */
	private static final int ICON_GAP = 4;
	/** Минимальный отступ подписи от краёв кнопки. */
	private static final int LABEL_PAD = 4;
	/** Отступ подписи у кнопок с прижатой влево подписью. */
	private static final int LABEL_LEFT_PAD = LABEL_PAD + 4;

	private final Glyph glyph;
	private final Tone tone;
	/** Подпись рисуем только у кнопок с текстом; у иконочных она нужна для навигации. */
	private final boolean showLabel;
	/** Подпись прижата влево: так кнопка сервиса остаётся узкой при шевроне справа. */
	private boolean labelLeft;

	private IconButton(int x, int y, int width, int height, Glyph glyph, Component label, Tone tone,
			boolean showLabel, OnPress onPress) {
		super(x, y, width, height, label, onPress, DEFAULT_NARRATION);
		this.glyph = glyph;
		this.tone = tone;
		this.showLabel = showLabel;
		// у кнопок-иконок подписи на экране нет, поэтому название показываем
		// подсказкой при наведении — иначе непонятно, что делает значок
		if (!showLabel && !label.getString().isBlank()) {
			setTooltip(Tooltip.create(label));
		}
	}

	static IconButton of(int x, int y, int width, int height, Glyph glyph, Tone tone, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, Component.empty(), tone, true, onPress);
	}

	static IconButton of(int x, int y, int width, int height, Glyph glyph, Component label, Tone tone, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, label, tone, true, onPress);
	}

	/** Подпись только при {@code showLabel}: на узкой панели та же кнопка — иконка. */
	static IconButton of(int x, int y, int width, int height, Glyph glyph, Component label,
			boolean showLabel, Tone tone, OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, label, tone, showLabel, onPress);
	}

	/** Кнопка только с иконкой; {@code narration} читается озвучкой, но не рисуется. */
	static IconButton icon(int x, int y, int width, int height, Glyph glyph, Tone tone, Component narration,
			OnPress onPress) {
		return new IconButton(x, y, width, height, glyph, narration, tone, false, onPress);
	}

	/** Вызов сразу после создания: подпись к левому краю, а не по центру. */
	IconButton labelLeft() {
		this.labelLeft = true;
		return this;
	}

	/**
	 * Клик не забирает фокус: иначе после нажатия на кнопке висела бы акцентная
	 * рамка фокуса, пока он не уйдёт на другой виджет. С клавиатуры фокус
	 * по-прежнему ставится и подсвечивается.
	 */
	@Override
	public boolean shouldTakeFocusAfterInteraction() {
		return false;
	}

	@Override
	protected void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = getX();
		int y = getY();
		int width = getWidth();
		int height = getHeight();
		boolean enabled = active;
		boolean hovered = enabled && isHovered();
		// фокус с клавиатуры виден так же, как наведение: без этого стрелки
		// переводили фокус по невидимым кнопкам
		boolean lit = hovered || (enabled && isFocused());
		boolean ready = enabled && PlayerController.get().current() != null;

		int body;
		int outline;
		int contentColor;
		if (!enabled) {
			// выключенная кнопка у пака — только серая рамка, тело прозрачное:
			// тёмная плашка спорила бы с главной кнопкой, у которой тёмная — норма
			body = Theme.BG;
			outline = Theme.EDGE_OFF;
			contentColor = Theme.TEXT_FAINT;
		} else if (tone == Tone.PRIMARY) {
			// главная кнопка — плашка, противоположная фону панели, со значком
			// контрастного цвета; тон выводится из палитры, поэтому тема
			// перекрашивает и транспорт
			int plate = Theme.primaryFace();
			// плашка без трека — как ванильная disabled: тёмное тело и приглушённый
			// значок, но с явным контрастом. В светлой теме прежний dim был слишком
			// светлым (#85) и значок сливался с ним
			int dim = Theme.LIGHT ? Theme.shade(Theme.BTN, 0.72f) : Theme.mix(Theme.BG, Theme.BTN, 0.75f);
			// в светлой теме плашка тёмная: прежний шаг подсветки уводил её
			// в половину яркости, и наведение читалось как другая кнопка
			body = ready ? (lit ? Theme.lighten(plate, Theme.LIGHT ? 0.12f : 0.42f) : plate) : dim;
			outline = lit ? Theme.OUTLINE_HOVER : Theme.OUTLINE;
			contentColor = ready ? Theme.ON_ACCENT : Theme.DISABLED_TEXT;
		} else {
			// тело и рамка наведения выводятся из палитры в Theme: акцентная
			// подмешка видна и в светлой теме, где простое осветление терялось
			body = lit ? Theme.BTN_HOVER : Theme.BTN;
			outline = lit ? Theme.OUTLINE_HOVER : Theme.OUTLINE;
			// подпись обычной кнопки в светлой теме — белая, как у ванильной
			contentColor = Theme.ON_BUTTON;
		}
		// акцентные значки гаснут вместе с кнопкой: иначе выключенный транспорт
		// у гостя всё равно выглядит активным
		int accent = enabled ? Theme.ON_BUTTON_ACCENT : Theme.TEXT_FAINT;

		// плашка с рамкой перекрывает ванильный спрайт кнопки целиком
		Theme.panel(graphics, x, y, width, height, body, outline);

		int centerY = y + height / 2;
		Font font = Minecraft.getInstance().font;
		// подпись обрезается по ширине кнопки: длинный перевод иначе вылезал за край
		boolean withGlyph = showLabel && glyph != Glyph.NONE;
		int labelSpace = Math.max(0, width - LABEL_PAD - (labelLeft ? LABEL_LEFT_PAD : LABEL_PAD)
				- (withGlyph ? ICON_BLOCK + ICON_GAP : 0));
		String label = showLabel ? Text.fit(font, getMessage().getString(), labelSpace) : "";
		int labelWidth = label.isEmpty() ? 0 : font.width(label);
		int glyphX = x + width / 2;
		int textX = labelLeft ? x + LABEL_LEFT_PAD : x + (width - labelWidth) / 2;

		if (!label.isEmpty() && withGlyph) {
			// иконка и подпись центрируются вместе: при фиксированном отступе
			// справа оставался заметно больший отступ, чем слева
			int groupX = labelLeft ? x + LABEL_LEFT_PAD
					: x + Math.max(LABEL_PAD, (width - ICON_BLOCK - ICON_GAP - labelWidth) / 2);
			glyphX = groupX + ICON_BLOCK / 2;
			textX = groupX + ICON_BLOCK + ICON_GAP;
		}

		if (glyph != Glyph.NONE) {
			switch (glyph) {
				case PREVIOUS -> Icons.previous(graphics, glyphX, centerY, contentColor);
				case NEXT -> Icons.next(graphics, glyphX, centerY, contentColor);
				case PLAYBACK -> {
					if (PlayerController.get().state() == PlayerController.State.PLAYING) {
						Icons.pause(graphics, glyphX, centerY, contentColor);
					} else {
						Icons.play(graphics, glyphX, centerY, 11, contentColor);
					}
				}
				case ENTER -> Icons.enter(graphics, glyphX, centerY, contentColor);
				case SEARCH -> Icons.search(graphics, glyphX, centerY, contentColor);
				case LIST -> Icons.list(graphics, glyphX, centerY, contentColor);
				case CLOSE -> Icons.close(graphics, glyphX, centerY, contentColor);
				case EQUALIZER -> Icons.equalizer(graphics, glyphX, centerY, accent);
				case HEART -> Icons.heart(graphics, glyphX, centerY, accent);
				case CARD -> Icons.card(graphics, glyphX, centerY, !enabled ? contentColor
						: (DiscboxConfig.get().hudHidden ? Theme.ON_BUTTON_DIM : Theme.ON_BUTTON_ACCENT));
				case PALETTE -> Icons.palette(graphics, glyphX, centerY, contentColor);
				// включённое состояние — накнопочный акцент: тёмно-синий на тёмном
				// теле светлой кнопки сливался с ним
				case PARTY -> Icons.people(graphics, glyphX, centerY,
						enabled && (Party.hosting() || Party.guest()) ? accent : contentColor);
				case SLIDERS -> Icons.sliders(graphics, glyphX, centerY, contentColor);
				case KEY -> Icons.key(graphics, glyphX, centerY, contentColor);
				case FOLDER -> Icons.folder(graphics, glyphX, centerY, contentColor);
				case SHUFFLE -> Icons.shuffle(graphics, glyphX, centerY,
						PlayerController.get().shuffle() ? accent : contentColor);
				case REPEAT -> {
					boolean on = PlayerController.get().repeat() != Repeat.OFF;
					Icons.repeat(graphics, glyphX, centerY, enabled && on ? accent : contentColor);
					if (enabled && PlayerController.get().repeat() == Repeat.ONE) {
						Icons.dot(graphics, glyphX, centerY, accent);
					}
				}
				case NONE -> {
				}
			}
		}

		if (!label.isEmpty()) {
			// подпись — наоборот: на светлом теле кнопки тень нужна, в тёмной теме
			// светлые буквы на почти чёрном она только мутит
			graphics.text(font, label, textX, centerY - 4, contentColor, !Theme.shadow());
		}
	}
}
