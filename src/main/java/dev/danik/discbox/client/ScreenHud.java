package dev.danik.discbox.client;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import net.fabricmc.fabric.api.client.screen.v1.ScreenEvents;
import net.fabricmc.fabric.api.client.screen.v1.ScreenMouseEvents;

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

			ScreenEvents.afterExtract(screen).register((s, graphics, mouseX, mouseY, delta) -> {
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

	private static void save() {
		DiscboxConfig config = DiscboxConfig.get();
		config.volume = PlayerController.get().volume();
		config.save();
	}
}
