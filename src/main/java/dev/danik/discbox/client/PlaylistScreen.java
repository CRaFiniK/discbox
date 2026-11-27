package dev.danik.discbox.client;

import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;
import dev.danik.discbox.util.Errors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;
import java.util.Locale;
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
	/** Отступ содержимого от рамки списка — как в TrackList: строки не лежат на краю. */
	private static final int INSET = 3;
	private static final int LEFT_BUTTON = 1;
	/** Псевдо-id строки «Мне нравится»: плейлиста с таким kind не бывает. */
	private static final String LIKED = "liked";
	/** Псевдо-id строки «Избранное»: локальные треки, отмеченные сердечком. */
	private static final String FAVORITES = "favorites";

	/**
	 * Строки, которые есть всегда: сначала локальное избранное, затем сервисное
	 * «Мне нравится». Экран открывается из одной кнопки «Библиотека», поэтому
	 * и то и другое живёт здесь, а не отдельными кнопками в плеере.
	 */
	private static final List<Playlist> FIXED_ROWS = List.of(
			new Playlist(FAVORITES, "", -1), new Playlist(LIKED, "", -1));

	private final MusicProvider provider;
	private volatile List<Playlist> playlists = FIXED_ROWS;
	private volatile String status = "";
	/** Фильтр по названию: в длинной библиотеке иначе только колесо мыши. */
	private EditBox filterField;
	private String filter = "";
	/** Плейлисты запрашиваем один раз на экран: init() зовут и при ресайзе. */
	private boolean loaded;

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
		visibleRows = Math.max(1, (listH - INSET * 2) / ROW_H);

		addRenderableOnly(this::paint);

		// назад в плеер: Escape и кнопка ведут себя одинаково
		int backW = 54;
		addRenderableWidget(IconButton.of(panelX + panelW - PAD - backW, panelY + 7, backW, 16,
				IconButton.Glyph.NONE, Component.translatable("discbox.button.back"),
				IconButton.Tone.SECONDARY, button -> onClose()));

		// фильтр по названию плейлиста — над списком, рядом с заголовком
		filterField = new EditBox(font, listX + 76, panelY + 6, Math.max(50, listW - 76 - backW - 8), 16,
				Component.translatable("discbox.library.filter"));
		filterField.setMaxLength(60);
		filterField.setHint(Component.translatable("discbox.library.filter"));
		filterField.setValue(filter);
		filterField.setResponder(text -> filter = text == null ? "" : text.trim().toLowerCase(Locale.ROOT));
		addRenderableWidget(filterField);

		if (!loaded) {
			loaded = true;
			status = Text.tr("discbox.library.loading", "");
			provider.playlists().whenComplete((list, error) -> Minecraft.getInstance().execute(() -> {
				if (error != null) {
					status = Errors.message(error);
					return;
				}
				playlists = java.util.stream.Stream.concat(FIXED_ROWS.stream(), list.stream()).toList();
				status = list.isEmpty() ? Text.tr("discbox.library.empty") : "";
				scroll = 0;
			}));
		}
	}

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = panelX;
		int y = panelY;
		int panelW = listW + PAD * 2;

		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		// линия под шапкой — как отделка контейнеров пака
		Theme.divider(graphics, x, y + 26, panelW);
		graphics.text(font, Text.tr("discbox.library.title"), x + PAD, y + 10, Theme.TITLE, Theme.shadow());

		List<Playlist> entries = filtered();
		scroll = Math.max(0, Math.min(scroll, Math.max(0, entries.size() - visibleRows)));

		Theme.well(graphics, listX, listY, listW, listH);
		graphics.enableScissor(listX + 2, listY + 2, listX + listW - 2, listY + listH - 2);
		for (int row = 0; row < visibleRows; row++) {
			int index = scroll + row;
			if (index >= entries.size()) {
				break;
			}
			Playlist entry = entries.get(index);
			// строка и её подсветка живут внутри рамки списка, а не по её краю
			int rowX = listX + INSET;
			int rowW = listW - INSET * 2;
			int rowY = contentTop() + row * ROW_H;
			boolean hovered = inside(mouseX, mouseY, rowX, rowY, rowW, ROW_H - 2);
			if (hovered) {
				Theme.row(graphics, rowX, rowY, rowW, ROW_H, Theme.ROW_HOVER);
			}

			String title = title(entry);
			int textX = rowX + 6;
			if (LIKED.equals(entry.id())) {
				Icons.heart(graphics, rowX + 11, rowY + ROW_H / 2 - 1, Theme.ACCENT);
				textX = rowX + 21;
			} else if (FAVORITES.equals(entry.id())) {
				Icons.card(graphics, rowX + 11, rowY + ROW_H / 2 - 1, Theme.ACCENT);
				textX = rowX + 21;
			}
			// название строки — как у треков в списке: тёмное, наведение показывает плашка
			graphics.text(font, Text.fit(font, title, rowW - 60), textX, rowY + 3, Theme.TEXT);
			if (entry.trackCount() >= 0) {
				String count = Text.tr("discbox.library.tracks", entry.trackCount());
				graphics.text(font, count, rowX + rowW - font.width(count) - 6, rowY + 3, Theme.TEXT_WELL);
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
		List<Playlist> entries = filtered();
		int index = rowAt(event.x(), event.y(), entries.size());
		if (index < 0) {
			return super.mouseClicked(event, doubleClick);
		}
		choose(entries.get(index));
		return true;
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (inside(mouseX, mouseY, listX, listY, listW, listH)) {
			int maxScroll = Math.max(0, filtered().size() - visibleRows);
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
		// локальное избранное не требует сети: показываем сразу, без запроса
		if (FAVORITES.equals(entry.id())) {
			List<MusicTrack> tracks = Favorites.all();
			if (tracks.isEmpty()) {
				status = Text.tr("discbox.favorites.empty");
			} else {
				DiscboxScreen.showLoaded(tracks, Text.tr("discbox.favorites.loaded", tracks.size()));
			}
			return;
		}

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

	/** Плейлисты с учётом строки фильтра. */
	private List<Playlist> filtered() {
		if (filter.isEmpty()) {
			return playlists;
		}
		return playlists.stream()
				.filter(playlist -> title(playlist).toLowerCase(Locale.ROOT).contains(filter))
				.toList();
	}

	/** Название строки: псевдо-строки берут подписи из языковых файлов. */
	private String title(Playlist playlist) {
		if (LIKED.equals(playlist.id())) {
			return Text.tr(provider.likedKey());
		}
		if (FAVORITES.equals(playlist.id())) {
			return Text.tr("discbox.library.favorites");
		}
		return playlist.title();
	}

	/** Верх первой строки: рамка списка не должна налезать на текст. */
	private int contentTop() {
		return listY + INSET;
	}

	private int rowAt(double mouseX, double mouseY, int size) {
		// попадание считаем по той же рамке, что и подсветка: по краю списка не кликаем
		if (!inside(mouseX, mouseY, listX + INSET, contentTop(), listW - INSET * 2, listH - INSET * 2)) {
			return -1;
		}
		int index = scroll + (int) ((mouseY - contentTop()) / ROW_H);
		return index >= 0 && index < size ? index : -1;
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
