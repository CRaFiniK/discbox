package dev.danik.discbox.client;

import dev.danik.discbox.player.PlayerController;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Карточка «сейчас играет» поверх мира: обложка, трек, транспорт и прогресс.
 * Появляется и исчезает плавно и не рисуется при открытом экране плеера —
 * там карточку заменяет сам экран (а в меню её рисует {@link ScreenHud}).
 */
public final class NowPlayingHud implements HudElement {
	/** Шаг затухания за тик: 0.08 — около 12 тиков (0.6 с) на появление и уход. */
	private static final float FADE_STEP = 0.08f;

	private float visibility;
	private boolean wanted;

	/** Вызывается каждый клиентский тик — двигает анимацию появления. */
	public void tick() {
		wanted = HudCard.visible()
				&& PlayerController.get().state() != PlayerController.State.IDLE;
		visibility = Math.max(0f, Math.min(1f, visibility + (wanted ? FADE_STEP : -FADE_STEP)));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		if (visibility <= 0.02f || DiscboxScreen.isOpen()) {
			return;
		}
		HudCard.render(graphics, HudCard.x(graphics.guiWidth()), HudCard.y(graphics.guiHeight()),
				-1, -1, visibility);
	}
}
