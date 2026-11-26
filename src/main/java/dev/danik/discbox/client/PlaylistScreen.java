package dev.danik.discbox.client;

import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;
import dev.danik.discbox.util.Errors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Библиотека сервиса: «Мне нравится» и плейлисты. Выбор сразу загружает треки
 * в плеер и возвращает в экран музыки — без промежуточных шагов.
 */
public final class PlaylistScreen extends Screen {
	private static final int PANEL_W = 360;
	private static final int PANEL_H = 250;
	private static final int PAD = 8;
	private static final int ROW_H = 16;
	private static final int LEFT_BUTTON = 1;
	/** Псевдо-id строки «Мне нравится»: плейлиста с таким kind не бывает. */
	private static final String LIKED = "liked";

	private final MusicProvider provider;
	private volatile List<Playlist> playlists = List.of(new Playlist(LIKED, "", -1));
	private volatile String status = "";

	private int panelX;
	private int panelY;
	private int panelH;
	private int listX;
	private int listY;
	private int listW;
	private int listH;
	private int visibleRows;
	private int scroll;

	public PlaylistScreen(MusicProvider provider) {
		super(Component.translatable("discbox.library.title"));
		this.provider = provider;
	}

	@Override
	protected void init() {
		int panelW = Math.min(PANEL_W, width - 8);
		panelH = Math.min(PANEL_H, height - 8);
		panelX = Math.max(4, (width - panelW) / 2);
		panelY = Math.max(4, (height - panelH) / 2);
		listX = panelX + PAD;
		listY = panelY + 32;
		listW = panelW - PAD * 2;
		// снизу оставляем строку под статус: раньше текст ложился поверх списка
		listH = Math.max(ROW_H * 3, panelY + panelH - 16 - listY);
		visibleRows = Math.max(1, listH / ROW_H);

		addRenderableOnly(this::paint);

		// назад в плеер: Escape и кнопка ведут себя одинаково
		int backW = 54;
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - backW, panelY + 7, backW, 16,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.back"),
				IconButton.Tone.SECONDARY, button -> onClose()));

		status = Text.tr("discbox.library.loading", "");
		provider.playlists().whenComplete((loaded, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			playlists = java.util.stream.Stream.concat(
					java.util.stream.Stream.of(new Playlist(LIKED, "", -1)), loaded.stream()).toList();
			status = loaded.isEmpty() ? Text.tr("discbox.library.empty") : "";
			scroll = 0;
		});
	}

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = panelX;
		int y = panelY;
		int panelW = listW + PAD * 2;

		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		// линия под шапкой — как отделка контейнеров пака
		graphics.fill(x + 2, y + 26, x + panelW - 2, y + 27, Theme.DIVIDER);
		graphics.text(font, Text.tr("discbox.library.title"), x + PAD, y + 10, Theme.ACCENT, true);

		List<Playlist> entries = playlists;
		scroll = Math.max(0, Math.min(scroll, Math.max(0, entries.size() - visibleRows)));

		Theme.panel(graphics, listX, listY, listW, listH, Theme.TRACK, Theme.SHADOW);
		graphics.enableScissor(listX, listY, listX + listW, listY + listH);
		for (int row = 0; row < visibleRows; row++) {
			int index = scroll + row;
			if (index >= entries.size()) {
				break;
			}
			Playlist entry = entries.get(index);
			int rowY = listY + row * ROW_H;
			boolean hovered = inside(mouseX, mouseY, listX, rowY, listW, ROW_H - 2);
			if (hovered) {
				Theme.rounded(graphics, listX + 2, rowY + 1, listW - 4, ROW_H - 3, Theme.ROW_HOVER);
			}

			String title = LIKED.equals(entry.id()) ? Text.tr(provider.likedKey()) : entry.title();
			int textX = listX + 6;
			if (LIKED.equals(entry.id())) {
				Icons.heart(graphics, listX + 8, rowY + ROW_H / 2 - 1, Theme.ACCENT);
				textX = listX + 18;
			}
			graphics.text(font, Text.fit(font, title, listW - 60), textX, rowY + 3,
					hovered ? Theme.TEXT : Theme.TEXT_DIM);
			if (entry.trackCount() >= 0) {
				String count = Text.tr("discbox.library.tracks", entry.trackCount());
				graphics.text(font, count, listX + listW - font.width(count) - 6, rowY + 3, Theme.TEXT_FAINT);
			}
		}
		graphics.disableScissor();

		if (!status.isEmpty()) {
			graphics.text(font, Text.fit(font, status, listW), listX + PAD, panelY + panelH - 12, Theme.TEXT_FAINT);
		}
	}

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}
		int index = rowAt(event.x(), event.y());
		if (index < 0) {
			return super.mouseClicked(event, doubleClick);
		}
		choose(playlists.get(index));
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (inside(mouseX, mouseY, listX, listY, listW, listH)) {
			int maxScroll = Math.max(0, playlists.size() - visibleRows);
			scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(vertical)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public void onClose() {
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	private void choose(Playlist entry) {
		boolean liked = LIKED.equals(entry.id());
		String title = liked ? Text.tr(provider.likedKey()) : entry.title();
		status = Text.tr("discbox.library.loading", title);
		CompletableFuture<List<MusicTrack>> request = liked
				? provider.likedTracks()
				: provider.playlistTracks(entry.id());
		request.whenComplete((tracks, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			if (tracks.isEmpty()) {
				status = Text.tr("discbox.library.empty");
				return;
			}
			Minecraft minecraft = Minecraft.getInstance();
			minecraft.execute(() -> DiscboxScreen.showLoaded(tracks,
					Text.tr("discbox.library.loaded", title, tracks.size())));
		});
	}

	private int rowAt(double mouseX, double mouseY) {
		if (!inside(mouseX, mouseY, listX, listY, listW, listH)) {
			return -1;
		}
		int index = scroll + (int) ((mouseY - listY) / ROW_H);
		return index >= 0 && index < playlists.size() ? index : -1;
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
