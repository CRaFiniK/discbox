package dev.danik.discbox.client;

import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElement;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;

/**
 * Небольшая карточка «сейчас играет» поверх игры: трек, исполнитель и прогресс.
 * Появляется и исчезает плавно, скрыта при открытом меню и в режиме F1.
 */
public final class NowPlayingHud implements HudElement {
	private static final int WIDTH = 184;
	private static final int HEIGHT = 46;
	private static final float FADE_STEP = 0.12f;

	private float visibility;
	private boolean wanted;

	/** Вызывается каждый клиентский тик — двигает анимацию появления. */
	public void tick() {
		wanted = PlayerController.get().current() != null
				&& PlayerController.get().state() != PlayerController.State.IDLE;
		visibility = Math.max(0f, Math.min(1f, visibility + (wanted ? FADE_STEP : -FADE_STEP)));
	}

	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, DeltaTracker delta) {
		if (visibility <= 0.02f) {
			return;
		}

		if (DiscboxScreen.isOpen()) {
			return;
		}

		Minecraft minecraft = Minecraft.getInstance();

		PlayerController player = PlayerController.get();
		MusicTrack track = player.current();
		if (track == null) {
			return;
		}

		float alpha = visibility;
		// справа сверху: слева обычно висит миникарта Xaero
		int x = graphics.guiWidth() - WIDTH - 6;
		int y = 6;

		Theme.panel(graphics, x, y, WIDTH, HEIGHT, Theme.alpha(Theme.HUD_BG, alpha), Theme.alpha(Theme.BORDER, alpha));
		// акцентная полоса слева
		graphics.fill(x + 1, y + 4, x + 3, y + HEIGHT - 4, Theme.alpha(Theme.ACCENT, alpha));

		int iconColor = Theme.alpha(Theme.ACCENT, alpha);
		if (player.state() == PlayerController.State.PAUSED) {
			Icons.pause(graphics, x + 13, y + 12, iconColor);
		} else if (player.state() == PlayerController.State.LOADING) {
			Icons.equalizer(graphics, x + 13, y + 12, Theme.alpha(Theme.TEXT_DIM, alpha));
		} else {
			Icons.play(graphics, x + 13, y + 12, 9, iconColor);
		}

		int textLeft = x + 24;
		int textWidth = WIDTH - 32;
		String title = fit(minecraft, track.title(), textWidth);
		graphics.text(minecraft.font, title, textLeft, y + 6, Theme.alpha(Theme.TEXT, alpha), true);

		String artist = track.artists().isBlank() ? track.durationText() : track.artists();
		graphics.text(minecraft.font, fit(minecraft, artist, textWidth), textLeft, y + 17,
				Theme.alpha(Theme.TEXT_DIM, alpha));

		// тайминги справа
		String time = formatTime(player.positionSeconds()) + " / " + formatTime(player.durationSeconds());
		graphics.text(minecraft.font, time, x + WIDTH - 8 - minecraft.font.width(time), y + 28,
				Theme.alpha(Theme.TEXT_FAINT, alpha));

		double duration = player.durationSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, player.positionSeconds() / duration);
		Theme.bar(graphics, x + 8, y + HEIGHT - 9, WIDTH - 16, 3, progress,
				Theme.alpha(Theme.ACCENT, alpha), Theme.alpha(Theme.TRACK, alpha), false);
	}

	private static String fit(Minecraft minecraft, String text, int maxWidth) {
		if (text == null || text.isEmpty()) {
			return "";
		}
		if (minecraft.font.width(text) <= maxWidth) {
			return text;
		}
		int end = text.length();
		while (end > 1 && minecraft.font.width(text.substring(0, end) + "…") > maxWidth) {
			end--;
		}
		return text.substring(0, end) + "…";
	}

	private static String formatTime(double seconds) {
		long total = (long) Math.max(0, seconds);
		return String.format("%d:%02d", total / 60, total % 60);
	}
}
