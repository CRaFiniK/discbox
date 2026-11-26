package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;

/**
 * Экран плеера в тёмной теме: провайдеры, поиск, «Моя волна», список треков,
 * транспорт с иконками и громкость.
 *
 * <p>Раскладка привязана к размеру панели: строки транспорта и прогресса
 * считаются от нижней границы, список занимает всё оставшееся место. Поэтому
 * при маленьком окне панель ужимается, а не уезжает за экран.</p>
 *
 * <p>Весь текст берётся из языковых файлов мода, поэтому экран переводится без
 * правки кода.</p>
 */
public final class DiscboxScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");

	private static final int PANEL_W = 400;
	private static final int PANEL_H = 270;
	private static final int PAD = 8;
	/** Обложка в блоке «сейчас играет». */
	private static final int NOW_COVER = 30;
	/** В 26.3 кнопки мыши нумеруются с единицы: левая — 1 (так же проверяет AbstractWidget). */
	private static final int LEFT_BUTTON = 1;
	private static final int HISTORY_LIMIT = 5;

	private MusicProvider provider;

	private EditBox tokenField;
	private EditBox searchField;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;

	private int tokenFieldX;
	private int tokenFieldY;
	private int tokenFieldW;
	private int loginX;
	private int searchFieldX;
	private int searchFieldY;
	private int searchFieldW;
	private int searchX;
	private int clearX;
	private int waveX;
	private int waveW;
	private int libX;
	private int favX;
	private int rowHeight = 18;

	/** Список треков живёт в своём классе: строки, прокрутка, попадания мыши. */
	private final TrackList trackList = new TrackList();

	private int nowTitleY;
	private int nowArtistY;
	private int progressX;
	private int progressY;
	private int progressW;
	private int timeY;

	private int transportY;
	private int transportH;
	private int prevX;
	private int prevW;
	private int playX;
	private int playW;
	private int nextX;
	private int nextW;
	private int volumeIconX;
	private int volumeBarX;
	private int volumeBarW;
	private int volumeY;
	private int statusY;

	private volatile String status = "";
	private volatile List<MusicTrack> results = List.of();
	/** Показываем живую очередь волны, а не результаты поиска. */
	private boolean waveMode;
	/** История поиска: -1 — поле не листали. */
	private int historyIndex = -1;
	private String lastQuery = "";
	private int lastPage;

	private boolean draggingProgress;
	private boolean draggingVolume;
	/** init() уже отработал: при пересборке виджетов прокрутку не сбрасываем. */
	private boolean laidOut;
	private static boolean open;

	/**
	 * Что переживает закрытие экрана: список, режим, прокрутка, статус и запрос.
	 * Хранится одним снимком, чтобы не расписывать по полям, что именно сохраняем.
	 */
	private record State(List<MusicTrack> results, boolean waveMode, int scroll, String status, String query) {
	}

	private static State saved = new State(List.of(), false, 0, "", "");

	public DiscboxScreen() {
		super(Component.translatable("discbox.screen.title"));
		this.provider = MusicProviders.primary();
		State state = saved;
		this.results = state.results();
		this.waveMode = state.waveMode();
		this.status = state.status();
	}

	/** Открыт ли экран плеера — HUD-виджет в этот момент не рисуется. */
	static boolean isOpen() {
		return open;
	}

	/** Открывает плеер с готовым списком (например, из библиотеки плейлистов). */
	static void showLoaded(List<MusicTrack> tracks, String message) {
		saved = new State(tracks, false, 0, message, "");
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	@Override
	protected void init() {
		open = true;

		// Важно: панель должна быть в списке renderables ПЕРВОЙ — в 26.3
		// Screen.extractRenderState рисует их в порядке добавления, иначе
		// фон перекроет поля ввода.
		addRenderableOnly(this::paint);

		panelW = Math.min(PANEL_W, width - 8);
		panelH = Math.min(PANEL_H, height - 8);
		panelX = Math.max(4, (width - panelW) / 2);
		panelY = Math.max(4, (height - panelH) / 2);

		int bottom = panelY + panelH;
		int contentX = panelX + PAD;
		int contentW = panelW - PAD * 2;

		// --- шапка: вкладки сервисов справа (ванильные Button)
		List<MusicProvider> providers = List.copyOf(MusicProviders.all());
		List<Integer> tabWidths = new ArrayList<>();
		int tabsTotal = 0;
		for (MusicProvider candidate : providers) {
			int tabWidth = Math.max(54, font.width(candidate.displayName()) + 16);
			tabWidths.add(tabWidth);
			tabsTotal += tabWidth + 4;
		}
		int tabCursor = panelX + panelW - PAD - tabsTotal + 4;
		for (int i = 0; i < providers.size(); i++) {
			MusicProvider candidate = providers.get(i);
			int tabWidth = tabWidths.get(i);
			addRenderableWidget(IconButton.tab(tabCursor, panelY + 5, tabWidth, 16,
					Component.literal(candidate.displayName()), candidate == provider,
					button -> switchProvider(candidate)));
			tabCursor += tabWidth + 4;
		}

		// --- строка токена
		tokenFieldY = panelY + 30;
		loginX = panelX + panelW - PAD - 26;
		tokenFieldX = contentX;
		tokenFieldW = loginX - 4 - contentX;

		tokenField = new EditBox(font, tokenFieldX, tokenFieldY, tokenFieldW, rowHeight,
				Component.translatable("discbox.field.token"));
		tokenField.setMaxLength(4096);
		tokenField.setHint(Component.translatable("discbox.field.token.hint"));
		if (provider != null) {
			tokenField.setValue(DiscboxConfig.get().tokens.getOrDefault(provider.id(), ""));
		}
		addRenderableWidget(tokenField);

		// --- строка поиска: [поле] [×] [лупа] [Волна] [библиотека] [сердечко]
		searchFieldY = panelY + 52;
		favX = loginX;
		libX = favX - 4 - 26;
		waveW = 62;
		waveX = libX - 4 - waveW;
		searchX = waveX - 4 - 26;
		clearX = searchX - 4 - 16;
		searchFieldX = contentX;
		searchFieldW = clearX - 2 - contentX;

		// при пересоздании виджетов (например, при смене размера окна) сохраняем ввод
		String query = searchField == null ? saved.query() : searchField.getValue();
		searchField = new EditBox(font, searchFieldX, searchFieldY, searchFieldW, rowHeight,
				Component.translatable("discbox.field.search"));
		searchField.setMaxLength(120);
		searchField.setHint(Component.translatable("discbox.field.search.hint"));
		searchField.setValue(query);
		addRenderableWidget(searchField);

		// кнопки строк ввода — тоже ванильные Button
		addRenderableWidget(IconButton.icon(loginX, tokenFieldY, 26, rowHeight,
				IconButton.Glyph.ENTER, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.login"), button -> login()));
		addRenderableWidget(IconButton.icon(clearX, searchFieldY, 16, rowHeight,
				IconButton.Glyph.CLOSE, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.clear"), button -> clearSearch()));
		addRenderableWidget(IconButton.icon(searchX, searchFieldY, 26, rowHeight,
				IconButton.Glyph.SEARCH, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.search"), button -> doSearch()));
		addRenderableWidget(IconButton.of(waveX, searchFieldY, waveW, rowHeight,
				IconButton.Glyph.EQUALIZER, Component.translatable("discbox.button.wave"),
				IconButton.Tone.SECONDARY, button -> loadWave()));
		addRenderableWidget(IconButton.icon(libX, searchFieldY, 26, rowHeight,
				IconButton.Glyph.LIST, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.library"), button -> openLibrary()));
		addRenderableWidget(IconButton.icon(favX, searchFieldY, 26, rowHeight,
				IconButton.Glyph.HEART, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.favorites"), button -> showFavorites()));

		// --- список: всё место между поиском и блоком «сейчас играет»

		nowTitleY = bottom - 92;
		nowArtistY = bottom - 80;
		progressX = contentX;
		progressW = contentW;
		progressY = bottom - 60;
		timeY = bottom - 52;

		// --- транспорт: три кнопки по центру панели, громкость — слева от них
		transportY = bottom - 42;
		transportH = 24;
		prevW = 30;
		playW = 46;
		nextW = 30;
		int transportGroupW = prevW + 6 + playW + 6 + nextW;
		int transportGroupX = panelX + (panelW - transportGroupW) / 2;
		prevX = transportGroupX;
		playX = prevX + prevW + 6;
		nextX = playX + playW + 6;
		volumeIconX = contentX;
		volumeBarX = volumeIconX + 16;
		volumeBarW = Math.max(36, prevX - 10 - volumeBarX);
		volumeY = transportY + (transportH - 5) / 2;
		statusY = bottom - 13;

		// транспорт — ванильные Button: клики, звук и клавиатуру обрабатывает игра
		addRenderableWidget(IconButton.icon(prevX, transportY, prevW, transportH,
				IconButton.Glyph.PREVIOUS, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.previous"), button -> PlayerController.get().previous()));
		addRenderableWidget(IconButton.icon(playX, transportY, playW, transportH,
				IconButton.Glyph.PLAYBACK, IconButton.Tone.PRIMARY,
				Component.translatable("discbox.button.play"), button -> togglePlayback()));
		addRenderableWidget(IconButton.icon(nextX, transportY, nextW, transportH,
				IconButton.Glyph.NEXT, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.next"), button -> PlayerController.get().next()));
		// HUD — иконкой в правом нижнем углу; кнопка под размер иконки (12x9),
		// иначе её углы со скруглением налезают на сам значок
		addRenderableWidget(IconButton.icon(panelX + panelW - PAD - 22, bottom - PAD - 16, 22, 16,
				IconButton.Glyph.CARD, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.hud"), button -> toggleHud()));

		int listY = panelY + 76;
		int listSpace = Math.max(2 * TrackList.ROW_H, nowTitleY - 8 - listY);
		trackList.layout(contentX, listY, contentW, listSpace);
		// позиция с момента открытия нужна только на первой раскладке: при
		// пересборке виджетов (HUD, смена сервиса, ресайз) сохраняем текущую
		trackList.scrollTo(laidOut ? trackList.scroll() : saved.scroll(), currentTracks().size());
		laidOut = true;

		LOGGER.info("discbox: экран открыт, окно {}x{}, панель {}x{} в ({},{}), строк в списке {}",
				width, height, panelW, panelH, panelX, panelY, trackList.height() / TrackList.ROW_H);
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		PlayerController player = PlayerController.get();
		int x = panelX;
		int y = panelY;

		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		graphics.fill(x + 1, y + 2, x + panelW - 1, y + 27, Theme.HEADER);
		// жёлтая полоска — скруглённая и с отступом от рамки, иначе торчит углами
		Theme.rounded(graphics, x + 5, y + 2, panelW - 10, 3, Theme.ACCENT, 2);
		graphics.fill(x + 1, y + 26, x + panelW - 1, y + 27, Theme.BORDER);

		graphics.text(font, "discbox", x + 10, y + 9, Theme.ACCENT, true);

		// рамки полей ввода (сами EditBox рисуются ванильным слоем поверх)
		frame(graphics, tokenFieldX - 2, tokenFieldY - 2, tokenFieldW + 4, rowHeight + 4);
		frame(graphics, searchFieldX - 2, searchFieldY - 2, searchFieldW + 4, rowHeight + 4);

		trackList.draw(graphics, font, currentTracks(), player.current(), mouseX, mouseY,
				Text.tr("discbox.list.empty"));
		drawNowPlaying(graphics, player);
		drawVolume(graphics, mouseX, mouseY, player);

		String message = status;
		if (message.isEmpty() && player.state() == PlayerController.State.LOADING) {
			message = player.status();
		}
		if (message.isEmpty()) {
			message = Text.tr("discbox.hint");
		}
		graphics.text(font, Text.fit(font, message, panelW - PAD * 2 - 30), x + PAD, statusY, Theme.TEXT_FAINT);
	}

	private void drawNowPlaying(GuiGraphicsExtractor graphics, PlayerController player) {
		MusicTrack current = player.current();
		int coverX = panelX + PAD;
		int coverY = nowTitleY - 4;
		int textX = coverX;
		if (current != null) {
			// рамка со скруглением, а картинка внутри неё тоже со скруглёнными
			// углами — иначе её квадратные углы лежат поверх рамки
			Theme.rounded(graphics, coverX, coverY, NOW_COVER, NOW_COVER, Theme.BORDER, 5);
			Theme.rounded(graphics, coverX + 1, coverY + 1, NOW_COVER - 2, NOW_COVER - 2, 0xFF1E1E27, 4);
			Identifier art = CoverArt.cover(current);
			if (art != null) {
				Theme.image(graphics, art, coverX + 1, coverY + 1, NOW_COVER - 2, NOW_COVER - 2, 4, Theme.BORDER);
			} else {
				Icons.equalizer(graphics, coverX + NOW_COVER / 2, coverY + NOW_COVER / 2, Theme.TEXT_FAINT);
			}
			textX = coverX + NOW_COVER + 8;
		}

		if (current == null) {
			graphics.text(font, Text.tr("discbox.now.nothing"), coverX, nowTitleY, Theme.TEXT_FAINT);
		} else {
			int textWidth = Math.max(30, panelX + panelW - PAD - textX);
			graphics.text(font, Text.fit(font, current.title(), textWidth), textX, nowTitleY, Theme.TEXT, true);
			graphics.text(font, Text.fit(font, current.artists(), textWidth), textX, nowArtistY, Theme.TEXT_DIM);
		}

		double duration = player.durationSeconds();
		double position = player.positionSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, position / duration);

		graphics.text(font, Text.time(position) + " / " + Text.time(duration), panelX + PAD, timeY, Theme.TEXT_FAINT);

		// громкость в процентах — в той же строке справа, чтобы не занимать место у шкалы
		String volumeText = Math.round(player.volume() * 100) + "%";
		graphics.text(font, volumeText, panelX + panelW - PAD - font.width(volumeText), timeY, Theme.TEXT_FAINT);

		Theme.bar(graphics, progressX, progressY, progressW, 5, progress, Theme.ACCENT, Theme.TRACK, true);
	}

	/**
	 * Громкость — только иконка; шкала появляется, когда курсор над иконкой или
	 * над местом шкалы (там же она и перетаскивается).
	 */
	private void drawVolume(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerController player) {
		float volume = player.volume();
		boolean hovered = overVolume(mouseX, mouseY);
		if (hovered || draggingVolume) {
			boolean onBar = inside(mouseX, mouseY, volumeBarX, transportY, volumeBarW, transportH);
			Theme.bar(graphics, volumeBarX, volumeY, volumeBarW, 5, volume, Theme.ACCENT,
					onBar ? 0xFF3A3A48 : Theme.TRACK, true);
		}
		Icons.speaker(graphics, volumeIconX, transportY + 6, volume,
				hovered || player.muted() ? Theme.ACCENT : Theme.TEXT_DIM);
	}

	private void frame(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		Theme.rounded(graphics, x, y, w, h, 0xFF1E1E27);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}

		double mx = event.x();
		double my = event.y();
		PlayerController player = PlayerController.get();

		if (overVolume(mx, my)) {
			if (inside(mx, my, volumeBarX, transportY, volumeBarW, transportH)) {
				draggingVolume = true;
				applyVolumeAt(mx);
			} else {
				toggleMute();
			}
			return true;
		}

		if (inside(mx, my, progressX, progressY - 6, progressW, 17)) {
			draggingProgress = true;
			seekTo(mx);
			return true;
		}

		List<MusicTrack> tracks = currentTracks();
		int row = trackList.rowAt(mx, my, tracks.size());
		if (row >= 0) {
			MusicTrack track = tracks.get(row);
			int rowY = trackList.rowY(row);
			int durationWidth = font.width(track.durationText());
			int heartZone = trackList.x() + trackList.width() - durationWidth - TrackList.HEART_ZONE;
			if (inside(mx, my, heartZone, rowY, 16, TrackList.ROW_H - 2)) {
				toggleLike(track);
				return true;
			}
			LOGGER.info("discbox: выбран трек {} (индекс {})", track.displayLine(), row);
			player.playQueue(tracks, row, waveMode);
			return true;
		}

		return super.mouseClicked(event, doubleClick);
	}

	@Override
	public boolean mouseDragged(MouseButtonEvent event, double dragX, double dragY) {
		if (draggingProgress) {
			seekTo(event.x());
			return true;
		}
		if (draggingVolume) {
			applyVolumeAt(event.x());
			return true;
		}
		return super.mouseDragged(event, dragX, dragY);
	}

	@Override
	public boolean mouseReleased(MouseButtonEvent event) {
		draggingProgress = false;
		draggingVolume = false;
		return super.mouseReleased(event);
	}

	@Override
	public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
		if (overVolume(mouseX, mouseY)) {
			applyVolume(PlayerController.get().volume() + (float) Math.signum(vertical) * 0.05f);
			return true;
		}
		if (inside(mouseX, mouseY, trackList.x(), trackList.y(), trackList.width(), trackList.height())) {
			trackList.scrollBy(-(int) Math.signum(vertical), currentTracks().size());
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean fieldFocused = (searchField != null && searchField.isFocused())
				|| (tokenField != null && tokenField.isFocused());

		if (searchField != null && searchField.isFocused()) {
			if (event.key() == InputConstants.KEY_UP) {
				recallHistory(1);
				return true;
			}
			if (event.key() == InputConstants.KEY_DOWN) {
				recallHistory(-1);
				return true;
			}
		}

		if (event.key() == InputConstants.KEY_RETURN) {
			if (searchField != null && searchField.isFocused()) {
				doSearch();
				return true;
			}
			if (tokenField != null && tokenField.isFocused()) {
				login();
				return true;
			}
		}

		if (!fieldFocused) {
			PlayerController player = PlayerController.get();
			if (event.key() == InputConstants.KEY_SPACE) {
				player.togglePause();
				return true;
			}
			if (event.key() == InputConstants.KEY_LEFT) {
				player.previous();
				return true;
			}
			if (event.key() == InputConstants.KEY_RIGHT) {
				player.next();
				return true;
			}
		}

		return super.keyPressed(event);
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		DiscboxConfig config = DiscboxConfig.get();
		config.volume = PlayerController.get().volume();
		if (provider != null) {
			config.provider = provider.id();
		}
		config.save();
		// запоминаем список, чтобы следующее открытие экрана его не сбросило
		saved = new State(results, waveMode, trackList.scroll(), status,
				searchField == null ? saved.query() : searchField.getValue());
		open = false;
		super.removed();
	}

	// ---------------------------------------------------------------- действия

	private void login() {
		if (provider == null) {
			return;
		}
		String token = tokenField == null ? "" : tokenField.getValue().trim();
		if (token.isEmpty()) {
			status = Text.tr("discbox.login.empty");
			return;
		}
		status = Text.tr("discbox.login.checking");
		provider.authorize(token).whenComplete((name, error) -> {
			if (error != null) {
				status = Errors.message(error);
			} else {
				// токен лежит в конфиге открытым текстом — предупреждаем сразу
				status = Text.tr("discbox.login.ok", name);
			}
		});
	}

	private void doSearch() {
		if (provider == null) {
			return;
		}
		String query = searchField == null ? "" : searchField.getValue().trim();
		if (query.isEmpty()) {
			status = Text.tr("discbox.search.empty");
			return;
		}
		if (!provider.isAuthorized()) {
			status = Text.tr("discbox.need.login");
			return;
		}
		// повторный поиск того же запроса листает следующую страницу
		boolean sameQuery = !waveMode && query.equalsIgnoreCase(lastQuery);
		int page = sameQuery ? lastPage + 1 : 0;
		status = Text.tr("discbox.search.searching", query);
		provider.search(query, page).whenComplete((tracks, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			rememberQuery(query);
			lastQuery = query;
			lastPage = page;
			waveMode = false;
			if (page > 0 && tracks.isEmpty()) {
				status = Text.tr("discbox.search.no.more");
				return;
			}
			if (page > 0) {
				List<MusicTrack> merged = new ArrayList<>(results);
				merged.addAll(tracks);
				results = merged;
			} else {
				results = tracks;
				trackList.scrollTo(0, 0);
			}
			status = tracks.isEmpty()
					? Text.tr("discbox.search.nothing")
					: Text.tr("discbox.search.found", results.size());
		});
	}

	private void rememberQuery(String query) {
		DiscboxConfig config = DiscboxConfig.get();
		config.searchHistory.removeIf(saved -> saved.equalsIgnoreCase(query));
		config.searchHistory.add(0, query);
		while (config.searchHistory.size() > HISTORY_LIMIT) {
			config.searchHistory.remove(config.searchHistory.size() - 1);
		}
		config.save();
		historyIndex = -1;
	}

	/** Стрелки вверх/вниз в поле поиска листают последние запросы. */
	private void recallHistory(int step) {
		if (searchField == null) {
			return;
		}
		List<String> history = DiscboxConfig.get().searchHistory;
		if (history.isEmpty()) {
			return;
		}
		historyIndex = Math.max(-1, Math.min(history.size() - 1, historyIndex + step));
		searchField.setValue(historyIndex < 0 ? "" : history.get(historyIndex));
	}

	private void clearSearch() {
		if (searchField != null) {
			searchField.setValue("");
		}
		historyIndex = -1;
		status = "";
	}

	private void loadWave() {
		if (provider == null) {
			return;
		}
		if (!provider.isAuthorized()) {
			status = Text.tr("discbox.need.login");
			return;
		}
		status = Text.tr("discbox.wave.loading");
		provider.personalWave().whenComplete((tracks, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			if (tracks.isEmpty()) {
				status = Text.tr("discbox.wave.empty");
				return;
			}
			results = tracks;
			waveMode = true;
			trackList.scrollTo(0, 0);
			status = Text.tr("discbox.wave.loaded", tracks.size());
			PlayerController.get().playQueue(tracks, 0, true);
		});
	}

	private List<MusicTrack> currentTracks() {
		return waveMode ? PlayerController.get().queue() : results;
	}

	private void showFavorites() {
		waveMode = false;
		results = Favorites.all();
		trackList.scrollTo(0, 0);
		historyIndex = -1;
		status = results.isEmpty()
				? Text.tr("discbox.favorites.empty")
				: Text.tr("discbox.favorites.loaded", results.size());
	}

	private void openLibrary() {
		if (provider == null || !provider.isAuthorized()) {
			status = Text.tr("discbox.need.login");
			return;
		}
		Minecraft.getInstance().setScreenAndShow(new PlaylistScreen(provider));
	}

	/** Лайк: локальное избранное и, если сервис умеет, отметка «Мне нравится». */
	private void toggleLike(MusicTrack track) {
		boolean liked = Favorites.toggle(track);
		LOGGER.info("discbox: избранное {}: {}", liked ? "+" : "-", track.displayLine());
		status = Text.tr(liked ? "discbox.like.added" : "discbox.like.removed");
		if (provider == null) {
			return;
		}
		provider.setLiked(track, liked).whenComplete((ignored, error) -> {
			if (error != null) {
				status = Errors.message(error);
			}
		});
	}

	private void toggleHud() {
		DiscboxConfig config = DiscboxConfig.get();
		config.hudHidden = !config.hudHidden;
		config.save();
		status = Text.tr(config.hudHidden ? "discbox.hud.hidden" : "discbox.hud.shown");
		rebuildWidgets();
	}

	private void togglePlayback() {
		PlayerController player = PlayerController.get();
		if (player.current() == null) {
			status = Text.tr("discbox.play.no.track");
			return;
		}
		LOGGER.info("discbox: воспроизведение -> {}",
				player.state() == PlayerController.State.PLAYING ? "пауза" : "играть");
		player.togglePause();
	}

	private void switchProvider(MusicProvider candidate) {
		if (candidate == null || candidate == provider) {
			return;
		}
		LOGGER.info("discbox: сервис переключён на {}", candidate.id());
		provider = candidate;
		waveMode = false;
		results = List.of();
		trackList.scrollTo(0, 0);
		status = "";
		rebuildWidgets();
	}

	private void seekTo(double mouseX) {
		double fraction = Math.max(0.0, Math.min(1.0, (mouseX - progressX) / progressW));
		PlayerController.get().seek(fraction * PlayerController.get().durationSeconds());
	}

	private void applyVolumeAt(double mouseX) {
		float volume = (float) Math.max(0.0, Math.min(1.0, (mouseX - volumeBarX) / (double) volumeBarW));
		applyVolume(volume);
	}

	private void applyVolume(float volume) {
		PlayerController.get().setVolume(volume);
		DiscboxConfig.get().volume = PlayerController.get().volume();
	}

	private void toggleMute() {
		PlayerController.get().toggleMute();
		DiscboxConfig.get().volume = PlayerController.get().volume();
		LOGGER.info("discbox: звук {}%", Math.round(PlayerController.get().volume() * 100));
	}

	// ---------------------------------------------------------------- утилиты

	/** Зона громкости целиком: иконка и шкала — наведение, клик и колесо. */
	private boolean overVolume(double mouseX, double mouseY) {
		return inside(mouseX, mouseY, volumeIconX - 3, transportY,
				volumeBarX + volumeBarW - volumeIconX + 3, transportH);
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
