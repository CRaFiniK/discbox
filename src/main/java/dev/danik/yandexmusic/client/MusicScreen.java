package dev.danik.yandexmusic.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.yandexmusic.config.MusicConfig;
import dev.danik.yandexmusic.player.PlayerController;
import dev.danik.yandexmusic.provider.MusicProvider;
import dev.danik.yandexmusic.provider.MusicProviders;
import dev.danik.yandexmusic.provider.MusicTrack;
import dev.danik.yandexmusic.util.Errors;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

import java.util.List;

/** Экран плеера: вход по токену, поиск, «Моя волна» и управление воспроизведением. */
public final class MusicScreen extends Screen {
	private static final int PANEL_W = 380;
	private static final int PANEL_H = 242;
	private static final int ROW_H = 14;
	private static final int ROWS = 6;

	private MusicProvider provider;

	private EditBox tokenField;
	private EditBox searchField;
	private Button loginButton;
	private Button searchButton;
	private Button waveButton;
	private Button prevButton;
	private Button playButton;
	private Button nextButton;

	private volatile String status = "";
	private volatile List<MusicTrack> results = List.of();
	private int scroll;

	private int panelX;
	private int panelY;
	private int listX;
	private int listY;
	private int listW;
	private int listH;
	private int progressX;
	private int progressY;
	private int progressW;
	private int volumeX;
	private int volumeY;
	private int volumeW;

	private boolean draggingProgress;
	private boolean draggingVolume;

	public MusicScreen() {
		super(Component.literal("Yandex Music"));
		this.provider = MusicProviders.primary();
	}

	@Override
	protected void init() {
		panelX = Math.max(4, (width - PANEL_W) / 2);
		panelY = Math.max(4, (height - PANEL_H) / 2);

		listX = panelX + 4;
		listY = panelY + 96;
		listW = PANEL_W - 8;
		listH = ROWS * ROW_H;

		progressX = panelX + 8;
		progressY = panelY + 196;
		progressW = PANEL_W - 16;

		volumeW = 100;
		volumeX = panelX + PANEL_W - 8 - volumeW;
		volumeY = panelY + 222;

		// Фон, список и полосы рисуются до виджетов, чтобы кнопки были сверху.
		addRenderableOnly(this::paint);

		int left = panelX + 8;
		int tokenWidth = PANEL_W - 16 - 56;

		tokenField = new EditBox(font, left, panelY + 18, tokenWidth, 18, Component.literal("Токен"));
		tokenField.setMaxLength(4096);
		tokenField.setHint(Component.literal("OAuth-токен Яндекс Музыки"));
		if (provider != null) {
			tokenField.setValue(MusicConfig.get().tokens.getOrDefault(provider.id(), ""));
		}
		addRenderableWidget(tokenField);

		loginButton = Button.builder(Component.literal("Войти"), button -> login())
				.bounds(left + tokenWidth + 4, panelY + 18, 52, 18)
				.build();
		addRenderableWidget(loginButton);

		int tabX = left;
		for (MusicProvider candidate : MusicProviders.all()) {
			Button tab = Button.builder(Component.literal(candidate.displayName()), button -> switchProvider(candidate))
					.bounds(tabX, panelY + 52, 100, 16)
					.build();
			tab.active = candidate != provider;
			addRenderableWidget(tab);
			tabX += 104;
		}

		int searchWidth = PANEL_W - 16 - 52 - 52 - 8;
		searchField = new EditBox(font, left, panelY + 72, searchWidth, 18, Component.literal("Поиск"));
		searchField.setMaxLength(120);
		searchField.setHint(Component.literal("Поиск треков"));
		addRenderableWidget(searchField);

		searchButton = Button.builder(Component.literal("Найти"), button -> doSearch())
				.bounds(left + searchWidth + 4, panelY + 72, 52, 18)
				.build();
		addRenderableWidget(searchButton);

		waveButton = Button.builder(Component.literal("Волна"), button -> loadWave())
				.bounds(left + searchWidth + 56 + 8, panelY + 72, 52, 18)
				.build();
		addRenderableWidget(waveButton);

		PlayerController player = PlayerController.get();

		prevButton = Button.builder(Component.literal("<<" ), button -> player.previous())
				.bounds(left, panelY + 216, 26, 18)
				.build();
		addRenderableWidget(prevButton);

		playButton = Button.builder(playLabel(), button -> player.togglePause())
				.bounds(left + 28, panelY + 216, 44, 18)
				.build();
		addRenderableWidget(playButton);

		nextButton = Button.builder(Component.literal(">>"), button -> player.next())
				.bounds(left + 74, panelY + 216, 26, 18)
				.build();
		addRenderableWidget(nextButton);
	}

	private static Component playLabel() {
		return Component.literal(PlayerController.get().state() == PlayerController.State.PLAYING ? "II" : ">");
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		int x = panelX;
		int y = panelY;
		PlayerController player = PlayerController.get();

		graphics.fill(x, y, x + PANEL_W, y + PANEL_H, 0xF0121216);
		graphics.outline(x, y, PANEL_W, PANEL_H, 0xFF3C3C46);
		graphics.text(font, "Яндекс Музыка", x + 8, y + 6, 0xFFFFCC00, true);

		String message = status;
		if (message.isEmpty() && player.state() == PlayerController.State.LOADING) {
			message = player.status();
		}
		if (!message.isEmpty()) {
			graphics.text(font, fit(message, PANEL_W - 16), x + 8, y + 40, 0xFF9E9E9E);
		}

		List<MusicTrack> tracks = results;
		graphics.enableScissor(listX, listY, listX + listW, listY + listH);
		for (int row = 0; row < ROWS; row++) {
			int index = scroll + row;
			if (index < 0 || index >= tracks.size()) {
				break;
			}
			MusicTrack track = tracks.get(index);
			int rowY = listY + row * ROW_H;
			boolean hovered = mouseX >= listX && mouseX < listX + listW
					&& mouseY >= rowY && mouseY < rowY + ROW_H - 1;
			if (hovered) {
				graphics.fill(listX, rowY, listX + listW, rowY + ROW_H - 1, 0x22FFFFFF);
			}
			boolean playing = track.equals(player.current());
			int color = playing ? 0xFFFFCC00 : 0xFFE0E0E0;
			int durationWidth = font.width(track.durationText());
			graphics.text(font, fit(track.displayLine(), listW - durationWidth - 12), listX + 3, rowY + 2, color);
			graphics.text(font, track.durationText(), listX + listW - durationWidth - 3, rowY + 2, 0xFF808080);
		}
		graphics.disableScissor();

		if (tracks.isEmpty()) {
			graphics.text(font, "Найди трек или включи «Мою волну»", listX + 3, listY + 2, 0xFF6E6E6E);
		}

		MusicTrack current = player.current();
		String nowPlaying = current == null ? "Ничего не играет" : current.displayLine();
		graphics.text(font, fit(nowPlaying, PANEL_W - 16), x + 8, y + 184,
				current == null ? 0xFF808080 : 0xFFFFFFFF);

		double duration = player.durationSeconds();
		double position = player.positionSeconds();
		int filled = duration <= 0 ? 0 : (int) (progressW * Math.min(1.0, position / duration));

		graphics.fill(progressX, progressY, progressX + progressW, progressY + 4, 0xFF2A2A30);
		if (filled > 0) {
			graphics.fill(progressX, progressY, progressX + filled, progressY + 4, 0xFFFFCC00);
		}
		int knob = progressX + filled;
		graphics.fill(knob - 1, progressY - 2, knob + 2, progressY + 6, 0xFFFFFFFF);

		graphics.text(font, formatTime(position) + " / " + formatTime(duration), x + 8, y + 204, 0xFF9E9E9E);

		float volume = player.volume();
		graphics.text(font, "Громкость", volumeX - font.width("Громкость") - 6, volumeY - 4, 0xFF9E9E9E);
		graphics.fill(volumeX, volumeY, volumeX + volumeW, volumeY + 4, 0xFF2A2A30);
		int volumeFilled = (int) (volumeW * volume);
		if (volumeFilled > 0) {
			graphics.fill(volumeX, volumeY, volumeX + volumeFilled, volumeY + 4, 0xFFFFCC00);
		}
		graphics.fill(volumeX + volumeFilled - 1, volumeY - 2, volumeX + volumeFilled + 2, volumeY + 6, 0xFFFFFFFF);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == 0) {
			double mx = event.x();
			double my = event.y();

			if (inside(mx, my, progressX, progressY - 3, progressW, 10)) {
				draggingProgress = true;
				seekTo(mx);
				return true;
			}
			if (inside(mx, my, volumeX, volumeY - 3, volumeW, 10)) {
				draggingVolume = true;
				applyVolume(mx);
				return true;
			}

			int row = rowAt(mx, my);
			if (row >= 0) {
				PlayerController.get().playQueue(results, row);
				refreshPlayButton();
				return true;
			}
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
			applyVolume(event.x());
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
		if (inside(mouseX, mouseY, listX, listY, listW, listH)) {
			int maxScroll = Math.max(0, results.size() - ROWS);
			scroll = Math.max(0, Math.min(maxScroll, scroll - (int) Math.signum(vertical)));
			return true;
		}
		return super.mouseScrolled(mouseX, mouseY, horizontal, vertical);
	}

	@Override
	public boolean keyPressed(KeyEvent event) {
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
		return super.keyPressed(event);
	}

	@Override
	public void tick() {
		super.tick();
		refreshPlayButton();
	}

	@Override
	public boolean isPauseScreen() {
		return false;
	}

	@Override
	public void removed() {
		MusicConfig config = MusicConfig.get();
		config.volume = PlayerController.get().volume();
		if (provider != null) {
			config.provider = provider.id();
		}
		config.save();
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
			refreshPlayButton();
		});
	}

	private void switchProvider(MusicProvider candidate) {
		if (candidate == null || candidate == provider) {
			return;
		}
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

	private void applyVolume(double mouseX) {
		float volume = (float) Math.max(0.0, Math.min(1.0, (mouseX - volumeX) / volumeW));
		PlayerController.get().setVolume(volume);
		MusicConfig.get().volume = volume;
	}

	private void refreshPlayButton() {
		if (playButton == null) {
			return;
		}
		Component label = playLabel();
		if (!label.getString().equals(playButton.getMessage().getString())) {
			playButton.setMessage(label);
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
		if (maxWidth <= 0 || font.width(text) <= maxWidth) {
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
