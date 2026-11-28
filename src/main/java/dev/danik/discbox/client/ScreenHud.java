package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenKeyboardEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.MultiLineEditBox;
import net.minecraft.client.gui.components.events.ContainerEventHandler;
import net.minecraft.client.gui.components.events.GuiEventListener;
import net.minecraft.client.gui.screens.Screen;

import java.util.List;

/**
 * Пока открыт любой экран (пауза, главное меню, инвентарь), карточка «сейчас
 * играет» рисуется поверх него. Там же её можно перетащить в любое место
 * экрана и управлять музыкой, даже если мир уже закрыт.
 *
 * <p>Возврат {@code false} из allow-событий значит «не отдавать ввод экрану».</p>
 */
final class ScreenHud {
	private static final int LEFT_BUTTON = 1;

	private static final int DRAG_NONE = 0;
	private static final int DRAG_MOVE = 1;
	private static final int DRAG_SEEK = 2;

	private static int drag = DRAG_NONE;
	private static double grabX;
	private static double grabY;

	private ScreenHud() {
	}

	static void register() {
		ScreenEvents.AFTER_INIT.register((client, screen, width, height) -> {
			if (screen instanceof DiscboxScreen) {
				return;
			}

			// Плеер открывается и из меню: в мире клавиша работает через KeyMapping,
			// а на экранах его не опрашивают, поэтому ловим нажатие здесь.
			ScreenKeyboardEvents.allowKeyPress(screen).register((s, event) -> {
				if (isModScreen(s) || isTyping(s)) {
					return true;
				}
				// те же привязки, что и в мире: на экранах KeyMapping не опрашивается
				if (DiscboxClient.isHudKey(event)) {
					DiscboxClient.toggleHud();
					return false;
				}
				if (DiscboxClient.isLyricsKey(event)) {
					DiscboxClient.toggleLyrics();
					return false;
				}
				if (!DiscboxClient.isOpenKey(event)) {
					return true;
				}
				DiscboxClient.openPlayer();
				return false;
			});

			ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, delta) -> {
				LyricsWindow.render(graphics, 0);
				if (!HudCard.visible()) {
					drag = DRAG_NONE;
					return;
				}
				HudCard.render(graphics, HudCard.x(s.width), HudCard.y(s.height), mouseX, mouseY, 1f);
			});

			ScreenMouseEvents.allowMouseClick(screen).register((s, event) -> {
				if (!HudCard.visible() || event.button() != LEFT_BUTTON) {
					return true;
				}
				int x = HudCard.x(s.width);
				int y = HudCard.y(s.height);
				int zone = HudCard.hit(x, y, event.x(), event.y());
				if (zone == HudCard.NONE) {
					return true;
				}
				if (zone == HudCard.PROGRESS) {
					drag = DRAG_SEEK;
					HudCard.seekAt(x, event.x());
					return false;
				}
				if (zone == HudCard.PREVIOUS) {
					PlayerController.get().previous();
					return false;
				}
				if (zone == HudCard.PLAY) {
					PlayerController.get().togglePause();
					return false;
				}
				if (zone == HudCard.NEXT) {
					PlayerController.get().next();
					return false;
				}
				if (zone == HudCard.MUTE) {
					PlayerController.get().toggleMute();
					save();
					return false;
				}
				drag = DRAG_MOVE;
				grabX = event.x() - x;
				grabY = event.y() - y;
				return false;
			});

			ScreenMouseEvents.allowMouseDrag(screen).register((s, event, dragX, dragY) -> {
				if (drag == DRAG_NONE || !HudCard.visible()) {
					return true;
				}
				if (drag == DRAG_SEEK) {
					HudCard.seekAt(HudCard.x(s.width), event.x());
					return false;
				}
				HudCard.moveTo((int) Math.round(event.x() - grabX), (int) Math.round(event.y() - grabY),
						s.width, s.height);
				return false;
			});

			ScreenMouseEvents.allowMouseRelease(screen).register((s, event) -> {
				if (drag == DRAG_NONE) {
					return true;
				}
				drag = DRAG_NONE;
				save();
				return false;
			});

			ScreenMouseEvents.allowMouseScroll(screen).register((s, mouseX, mouseY, horizontal, vertical) -> {
				if (!HudCard.visible()) {
					return true;
				}
				if (HudCard.hit(HudCard.x(s.width), HudCard.y(s.height), mouseX, mouseY) == HudCard.NONE) {
					return true;
				}
				PlayerController.get().changeVolume((float) Math.signum(vertical) * 0.05f);
				save();
				return false;
			});
		});
	}

	/**
	 * Экраны самого мода: на них клавиша ничего не делает, иначе плеер открывался
	 * бы поверх библиотеки и возврат ходил бы по кругу между ними.
	 */
	private static boolean isModScreen(Screen screen) {
		return screen instanceof DiscboxScreen || screen instanceof PlaylistScreen
				|| screen instanceof ThemeScreen || screen instanceof PartyScreen;
	}

	/** Поле ввода в фокусе: там «M» — это буква, а не горячая клавиша. */
	private static boolean isTyping(Screen screen) {
		return hasFocusedInput(screen.children());
	}

	/** Фокус может быть и внутри вложенного контейнера (чат, таблички, книги). */
	private static boolean hasFocusedInput(List<? extends GuiEventListener> widgets) {
		for (GuiEventListener widget : widgets) {
			boolean input = widget instanceof EditBox || widget instanceof MultiLineEditBox;
			if (input && widget.isFocused()) {
				return true;
			}
			if (widget instanceof ContainerEventHandler container && hasFocusedInput(container.children())) {
				return true;
			}
		}
		return false;
	}

	private static void save() {
		DiscboxConfig config = DiscboxConfig.get();
		config.volume = PlayerController.get().volume();
		config.save();
	}
}
