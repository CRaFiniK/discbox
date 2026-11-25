package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;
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
 */
public final class DiscboxScreen extends Screen {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");

	private static final int PANEL_W = 400;
	private static final int PANEL_H = 270;
	private static final int PAD = 8;
	private static final int ROW_H = 15;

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
	private int waveX;
	private int waveW;
	private int rowHeight = 18;

	private int listX;
	private int listY;
	private int listW;
	private int listH;
	private int visibleRows;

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

	private final List<MusicProvider> tabProviders = new ArrayList<>();
	private final List<Integer> tabX = new ArrayList<>();
	private final List<Integer> tabW = new ArrayList<>();

	private volatile String status = "";
	private volatile List<MusicTrack> results = List.of();
	private int scroll;

	private boolean draggingProgress;
	private boolean draggingVolume;
	private float lastAudibleVolume = 0.7f;
	private static boolean open;

	public DiscboxScreen() {
		super(Component.literal("discbox"));
		this.provider = MusicProviders.primary();
	}

	/** Открыт ли экран плеера — HUD-виджет в этот момент не рисуется. */
	static boolean isOpen() {
		return open;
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

		// --- шапка: вкладки сервисов справа
		tabProviders.clear();
		tabX.clear();
		tabW.clear();
		for (MusicProvider candidate : MusicProviders.all()) {
			tabProviders.add(candidate);
			tabW.add(Math.max(54, font.width(candidate.displayName()) + 16));
		}
		int tabsTotal = 0;
		for (int w : tabW) {
			tabsTotal += w + 4;
		}
		int tabCursor = panelX + panelW - PAD - tabsTotal + 4;
		for (int i = 0; i < tabW.size(); i++) {
			tabX.add(tabCursor);
			tabCursor += tabW.get(i) + 4;
		}

		// --- строка токена
		tokenFieldY = panelY + 30;
		loginX = panelX + panelW - PAD - 26;
		tokenFieldX = contentX;
		tokenFieldW = loginX - 4 - contentX;

		tokenField = new EditBox(font, tokenFieldX, tokenFieldY, tokenFieldW, rowHeight, Component.literal("Токен"));
		tokenField.setMaxLength(4096);
		tokenField.setHint(Component.literal("OAuth-токен Яндекс Музыки"));
		if (provider != null) {
			tokenField.setValue(DiscboxConfig.get().tokens.getOrDefault(provider.id(), ""));
		}
		addRenderableWidget(tokenField);

		// --- строка поиска
		searchFieldY = panelY + 52;
		searchX = loginX;
		waveW = 62;
		waveX = searchX - 4 - waveW;
		searchFieldX = contentX;
		searchFieldW = waveX - 4 - contentX;

		searchField = new EditBox(font, searchFieldX, searchFieldY, searchFieldW, rowHeight, Component.literal("Поиск"));
		searchField.setMaxLength(120);
		searchField.setHint(Component.literal("Поиск треков"));
		addRenderableWidget(searchField);

		// --- список: всё место между поиском и блоком «сейчас играет»
		listX = contentX;
		listY = panelY + 76;
		listW = contentW;

		nowTitleY = bottom - 92;
		nowArtistY = bottom - 80;
		progressX = contentX;
		progressW = contentW;
		progressY = bottom - 60;
		timeY = bottom - 52;

		// --- транспорт: увеличенные кнопки, чтобы попадать мышью
		transportY = bottom - 42;
		transportH = 24;
		prevX = contentX;
		prevW = 30;
		playX = prevX + prevW + 4;
		playW = 46;
		nextX = playX + playW + 4;
		nextW = 30;
		volumeIconX = nextX + nextW + 12;
		volumeBarX = volumeIconX + 16;
		volumeBarW = Math.max(40, panelX + panelW - PAD - 34 - volumeBarX);
		volumeY = transportY + (transportH - 5) / 2;
		statusY = bottom - 13;

		// транспорт — ванильные Button: клики, звук и клавиатуру обрабатывает игра
		addRenderableWidget(IconButton.transport(prevX, transportY, prevW, transportH,
				IconButton.Glyph.PREVIOUS, false, button -> PlayerController.get().previous()));
		addRenderableWidget(IconButton.transport(playX, transportY, playW, transportH,
				IconButton.Glyph.PLAYBACK, true, button -> togglePlayback()));
		addRenderableWidget(IconButton.transport(nextX, transportY, nextW, transportH,
				IconButton.Glyph.NEXT, false, button -> PlayerController.get().next()));

		int listSpace = Math.max(2 * ROW_H, nowTitleY - 8 - listY);
		visibleRows = Math.max(2, listSpace / ROW_H);
		listH = visibleRows * ROW_H;
		scroll = Math.min(scroll, Math.max(0, results.size() - visibleRows));

		LOGGER.info("discbox: экран открыт, окно {}x{}, панель {}x{} в ({},{}), строк в списке {}",
				width, height, panelW, panelH, panelX, panelY, visibleRows);
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		PlayerController player = PlayerController.get();
		int x = panelX;
		int y = panelY;

		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		graphics.fill(x + 2, y, x + panelW - 2, y + 2, Theme.ACCENT);
		graphics.fillGradient(x + 1, y + 2, x + panelW - 1, y + 26, Theme.HEADER_TOP, Theme.HEADER_BOTTOM);
		graphics.fill(x + 1, y + 26, x + panelW - 1, y + 27, Theme.BORDER);

		graphics.text(font, "discbox", x + 10, y + 9, Theme.ACCENT, true);

		drawTabs(graphics, mouseX, mouseY);

		// рамки полей ввода (сами EditBox рисуются ванильным слоем поверх)
		frame(graphics, tokenFieldX - 2, tokenFieldY - 2, tokenFieldW + 4, rowHeight + 4);
		frame(graphics, searchFieldX - 2, searchFieldY - 2, searchFieldW + 4, rowHeight + 4);

		button(graphics, loginX, tokenFieldY, 26, rowHeight, mouseX, mouseY, false);
		Icons.enter(graphics, loginX + 13, tokenFieldY + 9, Theme.TEXT);

		button(graphics, searchX, searchFieldY, 26, rowHeight, mouseX, mouseY, false);
		Icons.search(graphics, searchX + 13, searchFieldY + 9, Theme.TEXT);

		button(graphics, waveX, searchFieldY, waveW, rowHeight, mouseX, mouseY, false);
		Icons.equalizer(graphics, waveX + 12, searchFieldY + 9, Theme.ACCENT);
		graphics.text(font, "Волна", waveX + 21, searchFieldY + 5, Theme.TEXT);

		drawList(graphics, mouseX, mouseY, player);
		drawNowPlaying(graphics, player);
		drawVolume(graphics, mouseX, mouseY, player);

		String message = status;
		if (message.isEmpty() && player.state() == PlayerController.State.LOADING) {
			message = player.status();
		}
		if (message.isEmpty()) {
			message = "Пробел — пауза, ← → — переключение треков, колесо над полосой — громкость";
		}
		graphics.text(font, fit(message, panelW - PAD * 2), x + PAD, statusY, Theme.TEXT_FAINT);
	}

	private void drawTabs(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		for (int i = 0; i < tabProviders.size(); i++) {
			MusicProvider candidate = tabProviders.get(i);
			int tx = tabX.get(i);
			int tw = tabW.get(i);
			boolean active = candidate == provider;
			boolean hovered = !active && inside(mouseX, mouseY, tx, panelY + 5, tw, 16);

			int background = active ? 0xFF2E2A18 : (hovered ? Theme.BTN_HOVER : Theme.BTN);
			Theme.rounded(graphics, tx, panelY + 5, tw, 16, background);
			if (active) {
				graphics.fill(tx + 2, panelY + 19, tx + tw - 2, panelY + 21, Theme.ACCENT);
			}

			String label = fit(candidate.displayName(), tw - 8);
			graphics.text(font, label, tx + (tw - font.width(label)) / 2, panelY + 9,
					active ? Theme.ACCENT : Theme.TEXT_DIM);
		}
	}

	private void drawList(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerController player) {
		Theme.rounded(graphics, listX, listY, listW, listH, 0x66000000);
		List<MusicTrack> tracks = results;

		graphics.enableScissor(listX, listY, listX + listW, listY + listH);
		for (int row = 0; row < visibleRows; row++) {
			int index = scroll + row;
			if (index < 0 || index >= tracks.size()) {
				break;
			}
			MusicTrack track = tracks.get(index);
			int rowY = listY + row * ROW_H;
			boolean hovered = inside(mouseX, mouseY, listX, rowY, listW, ROW_H - 2);
			boolean playing = track.equals(player.current());

			if (playing) {
				graphics.fill(listX + 1, rowY, listX + listW - 1, rowY + ROW_H - 2, Theme.ROW_PLAYING);
				graphics.fill(listX + 1, rowY, listX + 3, rowY + ROW_H - 2, Theme.ACCENT);
			} else if (hovered) {
				graphics.fill(listX + 1, rowY, listX + listW - 1, rowY + ROW_H - 2, Theme.ROW_HOVER);
			}

			int durationWidth = font.width(track.durationText());
			int textX = listX + (playing ? 8 : 6);
			graphics.text(font, fit(track.displayLine(), listW - durationWidth - 20), textX, rowY + 3,
					playing ? Theme.ACCENT : Theme.TEXT);
			graphics.text(font, track.durationText(), listX + listW - durationWidth - 4, rowY + 3, Theme.TEXT_FAINT);
		}
		graphics.disableScissor();

		if (tracks.isEmpty()) {
			graphics.text(font, "Найди трек или включи «Мою волну»", listX + 6, listY + 4, Theme.TEXT_FAINT);
		}

		if (tracks.size() > visibleRows) {
			int barHeight = Math.max(12, listH * visibleRows / tracks.size());
			int barY = listY + (listH - barHeight) * scroll / Math.max(1, tracks.size() - visibleRows);
			graphics.fill(listX + listW - 2, barY, listX + listW, barY + barHeight, 0x55FFFFFF);
		}
	}

	private void drawNowPlaying(GuiGraphicsExtractor graphics, PlayerController player) {
		MusicTrack current = player.current();
		if (current == null) {
			graphics.text(font, "Ничего не играет", panelX + PAD, nowTitleY, Theme.TEXT_FAINT);
		} else {
			graphics.text(font, fit(current.title(), panelW - PAD * 2), panelX + PAD, nowTitleY, Theme.TEXT, true);
			graphics.text(font, fit(current.artists(), panelW - PAD * 2), panelX + PAD, nowArtistY, Theme.TEXT_DIM);
		}

		double duration = player.durationSeconds();
		double position = player.positionSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, position / duration);

		graphics.text(font, formatTime(position) + " / " + formatTime(duration), panelX + PAD, timeY, Theme.TEXT_FAINT);

		String volumeText = Math.round(player.volume() * 100) + "%";
		graphics.text(font, volumeText, panelX + panelW - PAD - font.width(volumeText), timeY, Theme.TEXT_FAINT);

		Theme.bar(graphics, progressX, progressY, progressW, 5, progress, Theme.ACCENT, Theme.TRACK, true);
	}

	/** Кнопки транспорта — виджеты IconButton, здесь остаётся только громкость. */
	private void drawVolume(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerController player) {
		float volume = player.volume();
		boolean muteHovered = inside(mouseX, mouseY, volumeIconX - 2, transportY, 18, transportH);
		Icons.speaker(graphics, volumeIconX, transportY + 6, volume, muteHovered ? Theme.ACCENT : Theme.TEXT_DIM);

		boolean volumeHovered = inside(mouseX, mouseY, volumeBarX, transportY, volumeBarW, transportH);
		int trackColor = volumeHovered ? 0xFF3A3A48 : Theme.TRACK;
		Theme.bar(graphics, volumeBarX, volumeY, volumeBarW, 5, volume, Theme.ACCENT, trackColor, true);
	}

	private void button(GuiGraphicsExtractor graphics, int x, int y, int w, int h, int mouseX, int mouseY, boolean primary) {
		boolean hovered = inside(mouseX, mouseY, x, y, w, h);
		int background;
		if (primary) {
			background = hovered ? Theme.ACCENT_HI : Theme.ACCENT;
		} else {
			background = hovered ? Theme.BTN_HOVER : Theme.BTN;
		}
		Theme.rounded(graphics, x, y, w, h, background);
		if (!primary && hovered) {
			graphics.outline(x, y, w, h, 0x33FFFFFF);
		}
	}

	private void frame(GuiGraphicsExtractor graphics, int x, int y, int w, int h) {
		Theme.rounded(graphics, x, y, w, h, 0xFF1E1E27);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() != 0) {
			return super.mouseClicked(event, doubleClick);
		}

		double mx = event.x();
		double my = event.y();
		PlayerController player = PlayerController.get();

		// вкладки сервисов
		for (int i = 0; i < tabProviders.size(); i++) {
			if (inside(mx, my, tabX.get(i), panelY + 5, tabW.get(i), 16)) {
				switchProvider(tabProviders.get(i));
				return true;
			}
		}

		if (inside(mx, my, loginX, tokenFieldY, 26, rowHeight)) {
			login();
			return true;
		}
		if (inside(mx, my, searchX, searchFieldY, 26, rowHeight)) {
			doSearch();
			return true;
		}
		if (inside(mx, my, waveX, searchFieldY, waveW, rowHeight)) {
			loadWave();
			return true;
		}

		if (inside(mx, my, volumeIconX - 2, transportY, 18, transportH)) {
			toggleMute();
			return true;
		}
		if (inside(mx, my, volumeBarX, transportY, volumeBarW, transportH)) {
			draggingVolume = true;
			applyVolumeAt(mx);
			return true;
		}

		if (inside(mx, my, progressX, progressY - 6, progressW, 17)) {
			draggingProgress = true;
			seekTo(mx);
			return true;
		}

		int row = rowAt(mx, my);
		if (row >= 0) {
			LOGGER.info("discbox: выбран трек {} (индекс {})", results.get(row).displayLine(), row);
			player.playQueue(results, row);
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
		if (inside(mouseX, mouseY, volumeBarX, transportY, volumeBarW, transportH)) {
			applyVolume(PlayerController.get().volume() + (float) Math.signum(vertical) * 0.05f);
			return true;
		}
		if (inside(mouseX, mouseY, listX, listY, listW, listH)) {
			int maxScroll = Math.max(0, results.size() - visibleRows);
			scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(vertical)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
		boolean fieldFocused = (searchField != null && searchField.isFocused())
				|| (tokenField != null && tokenField.isFocused());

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
			status = "Вставь OAuth-токен";
			return;
		}
		status = "Проверяю токен…";
		provider.authorize(token).whenComplete((name, error) -> {
			if (error != null) {
				status = Errors.message(error);
			} else {
				status = "Вошёл как " + name;
			}
		});
	}

	private void doSearch() {
		if (provider == null) {
			return;
		}
		String query = searchField == null ? "" : searchField.getValue().trim();
		if (query.isEmpty()) {
			status = "Введи название трека или исполнителя";
			return;
		}
		if (!provider.isAuthorized()) {
			status = "Сначала войди по токену";
			return;
		}
		status = "Ищу «" + query + "»…";
		provider.search(query).whenComplete((tracks, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			results = tracks;
			scroll = 0;
			status = tracks.isEmpty() ? "Ничего не найдено" : "Найдено: " + tracks.size();
		});
	}

	private void loadWave() {
		if (provider == null) {
			return;
		}
		if (!provider.isAuthorized()) {
			status = "Сначала войди по токену";
			return;
		}
		status = "Загружаю «Мою волну»…";
		provider.personalWave().whenComplete((tracks, error) -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			if (tracks.isEmpty()) {
				status = "Волна пуста";
				return;
			}
			results = tracks;
			scroll = 0;
			status = "Моя волна: " + tracks.size() + " треков";
			PlayerController.get().playQueue(tracks, 0);
		});
	}

	private void togglePlayback() {
		PlayerController player = PlayerController.get();
		if (player.current() == null) {
			status = "Сначала выбери трек в списке или включи «Мою волну»";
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
		results = List.of();
		scroll = 0;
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
		float clamped = Math.max(0f, Math.min(1f, volume));
		PlayerController.get().setVolume(clamped);
		DiscboxConfig.get().volume = clamped;
		if (clamped > 0.001f) {
			lastAudibleVolume = clamped;
		}
	}

	private void toggleMute() {
		if (PlayerController.get().volume() > 0.001f) {
			lastAudibleVolume = PlayerController.get().volume();
			LOGGER.info("discbox: mute (было {}%)", Math.round(lastAudibleVolume * 100));
			applyVolume(0f);
		} else {
			applyVolume(lastAudibleVolume > 0.001f ? lastAudibleVolume : 0.7f);
			LOGGER.info("discbox: звук возвращён ({}%)", Math.round(lastAudibleVolume * 100));
		}
	}

	// ---------------------------------------------------------------- утилиты

	private int rowAt(double mouseX, double mouseY) {
		if (!inside(mouseX, mouseY, listX, listY, listW, listH)) {
			return -1;
		}
		int row = (int) ((mouseY - listY) / ROW_H);
		int index = scroll + row;
		return index >= 0 && index < results.size() ? index : -1;
	}

	private String fit(String text, int maxWidth) {
		if (text == null || text.isEmpty() || maxWidth <= 0) {
			return text == null ? "" : text;
		}
		if (font.width(text) <= maxWidth) {
			return text;
		}
		int end = text.length();
		while (end > 1 && font.width(text.substring(0, end) + "…") > maxWidth) {
			end--;
		}
		return text.substring(0, end) + "…";
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}

	private static String formatTime(double seconds) {
		long total = (long) Math.max(0, seconds);
		return String.format("%d:%02d", total / 60, total % 60);
	}
}
