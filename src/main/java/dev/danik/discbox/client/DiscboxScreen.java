package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.InputConstants;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.party.Party;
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
	/** Правая кнопка: по ней открывается меню действий с треком. */
	private static final int RIGHT_BUTTON = 3;
	private static final int HISTORY_LIMIT = 5;
	/** Пауза в наборе, после которой поле поиска запрашивает сервис. */
	private static final long TYPING_DELAY_MS = 600;
	/** Зазор между соседними кнопками в строке: 3 px читается ровнее, чем 4. */
	private static final int ROW_GAP = 3;

	private MusicProvider provider;

	private EditBox tokenField;
	private EditBox searchField;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;

	private int loginX;
	private int searchFieldX;
	private int searchFieldY;
	private int searchFieldW;
	private int searchX;
	private int clearX;
	private int waveX;
	private int waveW;
	private int libX;
	private int rowHeight = 18;

	/** Кнопка сервиса с выпадающим списком и кнопка темы в шапке. */
	private int providerButtonX;
	private int providerButtonY;
	private int providerButtonW;
	private int settingsButtonX;
	private int partyButtonX;

	/**
	 * Меню экрана: список сервисов, настройки и действия с треком. Один класс на
	 * всех — геометрия и попадания мыши больше не дублируются в экране.
	 */
	private final ContextMenu providerMenu = new ContextMenu();
	private final ContextMenu settingsMenu = new ContextMenu();
	private final ContextMenu trackMenu = new ContextMenu();
	/** Настройки за одной кнопкой: эквалайзер, очередь, цвета мода, токен или папка. */
	private List<ContextMenu.Item> settingsItems = List.of();
	/** Строка токена спрятана, пока сервис уже настроен; открывается кнопкой с ключом. */
	private boolean tokenRowOpen;
	private List<MusicProvider> providerChoices = List.of();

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

	/** Строка сообщений внизу: только события, без постоянной подсказки. */
	private int statusY;
	private volatile String status = "";
	private volatile List<MusicTrack> results = List.of();
	/** Показываем живую очередь волны, а не результаты поиска. */
	private boolean waveMode;
	/** В списке — вся очередь плеера. */
	private boolean queueMode;
	/** Поиск по мере ввода: что набрано и когда нажата последняя клавиша. */
	private String typedQuery = "";
	private long typedAt;
	private boolean typing;
	/** Текст песни вместо списка: строки, трек и признак загрузки. */
	private boolean lyricsMode;
	private List<LyricsProvider.Line> lyrics = List.of();
	private MusicTrack lyricsTrack;
	private boolean lyricsLoading;
	/** История поиска: -1 — поле не листали. */
	private int historyIndex = -1;
	private String lastQuery = "";
	private int lastPage;
	/** Результаты пришли из поиска: у них есть следующая страница. */
	private boolean paged;

	private boolean draggingProgress;
	private boolean draggingVolume;
	/** init() уже отработал: при пересборке виджетов прокрутку не сбрасываем. */
	private boolean laidOut;
	private static boolean open;

	/**
	 * Что переживает закрытие экрана: список, режим, прокрутка, статус и запрос.
	 * Поля меняются по месту: снимок-запись приходилось пересоздавать целиком, и
	 * любое забытое поле терялось при первом же закрытии.
	 */
	private static final class Session {
		List<MusicTrack> results = List.of();
		boolean waveMode;
		boolean queueMode;
		int scroll;
		String status = "";
		String query = "";
	}

	private static final Session SESSION = new Session();

	public DiscboxScreen() {
		super(Component.translatable("discbox.screen.title"));
		// сервис запоминается в конфиге: при следующем открытии остаётся тот же
		this.provider = MusicProviders.byId(DiscboxConfig.get().provider);
		if (this.provider == null) {
			this.provider = MusicProviders.primary();
		}
		this.results = SESSION.results;
		this.waveMode = SESSION.waveMode;
		this.queueMode = SESSION.queueMode;
		this.status = SESSION.status;
	}

	/** Открыт ли экран плеера — HUD-виджет в этот момент не рисуется. */
	static boolean isOpen() {
		return open;
	}

	/** Открывает плеер с готовым списком (например, из библиотеки плейлистов). */
	static void showLoaded(List<MusicTrack> tracks, String message) {
		SESSION.results = tracks;
		SESSION.waveMode = false;
		SESSION.queueMode = false;
		SESSION.scroll = 0;
		SESSION.status = message;
		SESSION.query = "";
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	@Override
	protected void init() {
		open = true;

		// Важно: панель должна быть в списке renderables ПЕРВОЙ — в 26.3
		// Screen.extractRenderState рисует их в порядке добавления, иначе
		// фон перекроет поля ввода.
		addRenderableOnly(this::paint);

		panelW = Layout.panelW(PANEL_W, width);
		panelH = Layout.panelH(PANEL_H, height);
		panelX = Layout.panelX(panelW, width);
		panelY = Layout.panelY(panelH, height);

		int bottom = panelY + panelH;
		int contentX = panelX + PAD;
		int contentW = panelW - PAD * 2;

		// --- шапка: название мода, справа — совместное прослушивание, одна кнопка
		// настроек и название сервиса, открывающее список
		providerChoices = List.copyOf(MusicProviders.all());
		settingsItems = List.of(
				new ContextMenu.Item(Text.tr("discbox.button.equalizer"), this::openEqualizer),
				new ContextMenu.Item(Text.tr("discbox.button.queue"), this::showQueue),
				new ContextMenu.Item(Text.tr("discbox.button.lyrics"), this::toggleLyrics),
				new ContextMenu.Item(Text.tr("discbox.button.theme"), this::openTheme),
				new ContextMenu.Item(Text.tr(providerKey("discbox.button.credentials", MusicProvider::credentialKey)),
						this::toggleTokenRow));
		String providerName = Text.provider(provider);
		providerButtonY = panelY + 5;
		// подпись прижата влево, справа остаётся место только под шеврон:
		// с центрированием кнопка выходила на 10 px шире и перевешивала шапку
		providerButtonW = font.width(providerName) + 24;
		providerButtonX = panelX + panelW - PAD - providerButtonW;
		settingsButtonX = providerButtonX - ROW_GAP - 18;
		partyButtonX = settingsButtonX - ROW_GAP - 18;
		addRenderableWidget(IconButton.icon(partyButtonX, providerButtonY, 18, 16,
				IconButton.Glyph.PARTY, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.party"), button -> openParty()));
		addRenderableWidget(IconButton.icon(settingsButtonX, providerButtonY, 18, 16,
				IconButton.Glyph.SLIDERS, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.settings"), button -> toggleSettingsMenu()));
		addRenderableWidget(IconButton.of(providerButtonX, providerButtonY, providerButtonW, 16,
				IconButton.Glyph.NONE, Component.literal(providerName), IconButton.Tone.SECONDARY,
				button -> toggleProviderMenu()).labelLeft());

		// --- строка токена: только пока сервис не настроен (или её открыли ключом)
		String providerId = provider == null ? "" : provider.id();
		boolean localFiles = "local".equals(providerId);
		boolean showToken = provider != null && (!provider.isAuthorized() || tokenRowOpen);
		loginX = panelX + panelW - PAD - 26;
		int rowY = panelY + 30;
		tokenField = null;
		if (showToken) {
			tokenField = new EditBox(font, contentX, rowY, loginX - ROW_GAP - contentX, rowHeight,
					Component.translatable(providerKey("discbox.field.token", MusicProvider::credentialFieldKey)));
			tokenField.setMaxLength(4096);
			tokenField.setHint(Component.translatable(localFiles
					? "discbox.field.folder.hint"
					: "discbox.credential." + providerId));
			tokenField.setValue(provider.credential());
			addRenderableWidget(tokenField);
			addRenderableWidget(IconButton.icon(loginX, rowY, 26, rowHeight,
					localFiles ? IconButton.Glyph.FOLDER : IconButton.Glyph.ENTER, IconButton.Tone.SECONDARY,
					Component.translatable(localFiles ? "discbox.button.scan" : "discbox.button.login"),
					button -> login()));
			rowY += 22;
		}

		// --- строка поиска: [поле] [×] [лупа] [Моя волна] [библиотека]
		// на узкой панели «Волна» становится иконкой, а «×» убирается: иначе поле
		// поиска сжимается до нечитаемых 20 px
		searchFieldY = rowY;
		// одно место для избранного, «мне нравится» и плейлистов — кнопка «Библиотека»
		libX = contentX + contentW - 26;
		boolean compact = contentW < 300;
		String waveLabel = providerKey("discbox.button.wave", MusicProvider::waveKey);
		// запас 26 px — иконка с зазором и поля по краям; 120 хватает самым длинным
		// подписям ("Перемешать папку", "Shuffle the folder"), а поле поиска остаётся
		// шире 150 px
		waveW = compact ? 26 : Math.min(120, font.width(waveLabel) + 26);
		waveX = libX - ROW_GAP - waveW;
		searchX = waveX - ROW_GAP - 26;
		clearX = searchX - ROW_GAP - 16;
		searchFieldX = contentX;
		searchFieldW = Math.max(40, (compact ? searchX : clearX) - 2 - contentX);

		// при пересоздании виджетов (например, при смене размера окна) сохраняем ввод
		String query = searchField == null ? SESSION.query : searchField.getValue();
		searchField = new EditBox(font, searchFieldX, searchFieldY, searchFieldW, rowHeight,
				Component.translatable("discbox.field.search"));
		searchField.setMaxLength(120);
		searchField.setHint(Component.translatable("discbox.field.search.hint"));
		searchField.setValue(query);
		// поиск по мере ввода: responder только запоминает текст, запрос уходит из tick()
		searchField.setResponder(this::onQueryTyped);
		typedQuery = query;
		addRenderableWidget(searchField);

		// кнопки строк ввода — тоже ванильные Button
		if (!compact) {
			addRenderableWidget(IconButton.icon(clearX, searchFieldY, 16, rowHeight,
					IconButton.Glyph.CLOSE, IconButton.Tone.SECONDARY,
					Component.translatable("discbox.button.clear"), button -> clearSearch()));
		}
		addRenderableWidget(IconButton.icon(searchX, searchFieldY, 26, rowHeight,
				IconButton.Glyph.SEARCH, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.search"), button -> doSearch()));
		addRenderableWidget(IconButton.of(waveX, searchFieldY, waveW, rowHeight,
				IconButton.Glyph.EQUALIZER, Component.literal(waveLabel), !compact,
				IconButton.Tone.SECONDARY, button -> loadWave()));
		addRenderableWidget(IconButton.icon(libX, searchFieldY, 26, rowHeight,
				IconButton.Glyph.LIST, IconButton.Tone.SECONDARY,
				Component.translatable(providerKey("discbox.button.library", MusicProvider::libraryKey)),
				button -> openLibrary()));

		// --- список: всё место между поиском и блоком «сейчас играет»

		nowTitleY = bottom - 92;
		nowArtistY = bottom - 80;
		progressX = contentX;
		progressW = contentW;
		progressY = bottom - 60;
		statusY = bottom - 13;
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
		boolean modes = panelW >= 340;
		int shuffleX = modes ? prevX - 10 - 18 : 0;
		int repeatX = modes ? nextX + nextW + 10 : 0;
		volumeBarW = Math.max(30, (modes ? shuffleX - 12 : prevX - 10) - volumeBarX);
		volumeY = transportY + (transportH - 5) / 2;

		// транспорт — ванильные Button: клики, звук и клавиатуру обрабатывает игра.
		// У гостя совместной прослушки он выключен: управляет хост, и кнопки не
		// должны делать вид, что что-то делают.
		boolean canControl = !Party.guest();
		addRenderableWidget(lockable(IconButton.icon(prevX, transportY, prevW, transportH,
				IconButton.Glyph.PREVIOUS, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.previous"), button -> PlayerController.get().previous()),
				canControl));
		addRenderableWidget(lockable(IconButton.icon(playX, transportY, playW, transportH,
				IconButton.Glyph.PLAYBACK, IconButton.Tone.PRIMARY,
				Component.translatable("discbox.button.play"), button -> togglePlayback()), canControl));
		addRenderableWidget(lockable(IconButton.icon(nextX, transportY, nextW, transportH,
				IconButton.Glyph.NEXT, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.next"), button -> PlayerController.get().next()),
				canControl));
		if (modes) {
			int sideY = transportY + (transportH - 16) / 2;
			addRenderableWidget(lockable(IconButton.icon(shuffleX, sideY, 18, 16,
					IconButton.Glyph.SHUFFLE, IconButton.Tone.SECONDARY,
					Component.translatable("discbox.button.shuffle"), button -> toggleShuffle()), canControl));
			addRenderableWidget(lockable(IconButton.icon(repeatX, sideY, 18, 16,
					IconButton.Glyph.REPEAT, IconButton.Tone.SECONDARY,
					Component.translatable("discbox.button.repeat"), button -> cycleRepeat()), canControl));
		}
		// HUD — иконкой в правом нижнем углу; кнопка под размер иконки (12x9),
		// иначе её углы со скруглением налезают на сам значок
		addRenderableWidget(IconButton.icon(panelX + panelW - PAD - 22, bottom - PAD - 16, 22, 16,
				IconButton.Glyph.CARD, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.hud"), button -> toggleHud()));

		int listY = searchFieldY + rowHeight + 6;
		int listSpace = Math.max(2 * TrackList.ROW_H, nowTitleY - 8 - listY);
		// место под «Показать ещё» резервируем всегда: иначе строка появлялась бы
		// только после пересборки экрана, потому что раскладка считается здесь
		trackList.layout(contentX, listY, contentW, listSpace, true);
		// позиция с момента открытия нужна только на первой раскладке: при
		// пересборке виджетов (HUD, смена сервиса, ресайз) сохраняем текущую
		trackList.scrollTo(laidOut ? trackList.scroll() : SESSION.scroll, currentTracks().size());
		laidOut = true;

		// список сервисов рисуется последним, поэтому поля ввода его не перекрывают
		addRenderableOnly(this::paintOverlay);

		LOGGER.info("discbox: экран открыт, окно {}x{}, панель {}x{} в ({},{}), строк в списке {}",
				width, height, panelW, panelH, panelX, panelY, trackList.height() / TrackList.ROW_H);
	}

	// ---------------------------------------------------------------- отрисовка

	// ---------------------------------------------------------------- текст песни

	/** Текст вместо списка; включение сразу подтягивает его для текущего трека. */
	private void toggleLyrics() {
		lyricsMode = !lyricsMode;
		if (lyricsMode) {
			requestLyricsIfNeeded();
		}
	}

	/** Текст нужен, только когда его видно: лишних запросов к базе не делаем. */
	private void requestLyricsIfNeeded() {
		if (!lyricsMode || lyricsLoading) {
			return;
		}
		MusicTrack track = PlayerController.get().current();
		if (track == null || track.equals(lyricsTrack)) {
			return;
		}
		requestLyrics(track);
	}

	private void requestLyrics(MusicTrack track) {
		lyricsTrack = track;
		lyrics = List.of();
		lyricsLoading = true;
		LyricsProvider.fetch(track).whenComplete((lines, error) -> runOnClient(() -> {
			lyricsLoading = false;
			if (!track.equals(lyricsTrack)) {
				return; // трек уже сменился — результат не нужен
			}
			lyrics = lines == null ? List.of() : lines;
			status = lyrics.isEmpty() ? Text.tr("discbox.lyrics.empty") : "";
		}));
	}

	/** Строки текста в области списка: текущая подсвечена и держится по центру. */
	private void paintLyrics(GuiGraphicsExtractor graphics, PlayerController player) {
		int x = trackList.x();
		int y = trackList.y();
		int w = trackList.width();
		int h = trackList.height();
		Theme.well(graphics, x, y, w, h);
		if (lyrics.isEmpty()) {
			String text = lyricsLoading ? Text.tr("discbox.lyrics.loading") : Text.tr("discbox.lyrics.empty");
			graphics.text(font, Text.fit(font, text, w - 12), x + 6, y + 4, Theme.TEXT_WELL);
			return;
		}
		int rowH = 12;
		int rows = Math.max(1, (h - 6) / rowH);
		int current = currentLyricLine(player.displayPositionSeconds());
		int first = Math.max(0, Math.min(current - rows / 2, lyrics.size() - rows));
		graphics.enableScissor(x + 2, y + 2, x + w - 2, y + h - 2);
		for (int row = 0; row < rows; row++) {
			int index = first + row;
			if (index < 0 || index >= lyrics.size()) {
				break;
			}
			boolean now = index == current;
			graphics.text(font, Text.fit(font, lyrics.get(index).text(), w - 12), x + 6,
					y + 4 + row * rowH, now ? Theme.ACCENT : Theme.TEXT_WELL);
		}
		graphics.disableScissor();
	}

	/** Строка, которая звучит сейчас; у текста без таймкодов — -1. */
	private int currentLyricLine(double position) {
		int found = -1;
		for (int i = 0; i < lyrics.size(); i++) {
			double at = lyrics.get(i).seconds();
			if (at < 0) {
				return -1;
			}
			if (at <= position) {
				found = i;
			} else {
				break;
			}
		}
		return found;
	}

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		PlayerController player = PlayerController.get();
		int x = panelX;
		int y = panelY;

		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		// линия под шапкой, как индиго-отделка контейнеров пака: заголовок и
		// кнопки сервиса отделены от контента
		Theme.divider(graphics, x, y + 24, panelW);
		graphics.text(font, "discbox", x + PAD, y + 9, Theme.TITLE, Theme.shadow());

		if (lyricsMode) {
			paintLyrics(graphics, player);
		} else {
			trackList.draw(graphics, font, currentTracks(), player.displayTrack(), mouseX, mouseY,
					providerKey("discbox.list.empty", MusicProvider::emptyKey));
			if (hasMoreResults()) {
				trackList.drawFooter(graphics, font, Text.tr("discbox.list.more"), mouseX, mouseY);
			}
		}
		drawNowPlaying(graphics, player);
		drawVolume(graphics, mouseX, mouseY, player);

		// внизу слева — только сообщения о событиях; подсказку по управлению убрали
		if (!status.isEmpty()) {
			graphics.text(font, Text.fit(font, status, panelW - PAD * 2 - 30), x + PAD, statusY, Theme.TEXT_FAINT);
		}
	}

	private void drawNowPlaying(GuiGraphicsExtractor graphics, PlayerController player) {
		MusicTrack current = player.displayTrack();
		int coverX = panelX + PAD;
		int coverY = nowTitleY - 4;
		int textX = coverX;
		if (current != null) {
			// обложка в рамке пака: светлый контур, тёмная грань и картинка внутри
			Theme.cover(graphics, CoverArt.cover(current), coverX, coverY, NOW_COVER,
					Theme.BORDER, Theme.TRACK, Theme.TEXT_FAINT);
			textX = coverX + NOW_COVER + 8;
		}

		if (current == null) {
			graphics.text(font, Text.tr("discbox.now.nothing"), coverX, nowTitleY, Theme.TEXT_FAINT);
		} else {
			int textWidth = Math.max(30, panelX + panelW - PAD - textX);
			graphics.text(font, Text.fit(font, current.title(), textWidth), textX, nowTitleY, Theme.TEXT,
					Theme.shadow());
			graphics.text(font, Text.fit(font, current.artists(), textWidth), textX, nowArtistY, Theme.TEXT_DIM);
		}

		double duration = player.displayDurationSeconds();
		double position = player.displayPositionSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, position / duration);

		graphics.text(font, Text.time(position) + " / " + Text.time(duration), panelX + PAD, timeY, Theme.TEXT_FAINT);
		if (Party.guest()) {
			// сразу видно, почему транспорт не работает
			String owner = Text.tr("discbox.party.controlled", Party.hostName());
			int ownerW = Math.min(font.width(owner), progressW / 2);
			graphics.text(font, Text.fit(font, owner, ownerW),
					progressX + progressW - ownerW, timeY, Theme.TEXT_FAINT);
		}

		Theme.bar(graphics, progressX, progressY, progressW, 5, progress, Theme.ACCENT, Theme.TRACK, true);
	}

	/**
	 * Громкость — только иконка; шкала появляется, когда курсор над иконкой или
	 * над местом шкалы (там же она и перетаскивается).
	 */
	private void drawVolume(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerController player) {
		float volume = player.volume();
		boolean hovered = overVolume(mouseX, mouseY);
		boolean active = hovered || draggingVolume;
		// шкала видна всегда, а не только под курсором: иначе громкость «спрятана»
		Theme.bar(graphics, volumeBarX, volumeY, volumeBarW, 5, volume,
				active ? Theme.ACCENT : Theme.TEXT_DIM, Theme.TRACK, active);
		Icons.speaker(graphics, volumeIconX, transportY + 6, volume,
				hovered || player.muted() ? Theme.ACCENT : Theme.TEXT_DIM);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		if (event.button() == RIGHT_BUTTON) {
			return openTrackMenu(event.x(), event.y());
		}
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}

		double mx = event.x();
		double my = event.y();
		PlayerController player = PlayerController.get();

		// открытое меню забирает клик себе, чтобы он не попал в поля ниже
		if (trackMenu.handleClick(mx, my) || providerMenu.handleClick(mx, my)
				|| settingsMenu.handleClick(mx, my)) {
			return true;
		}

		// вместо списка — текст: клик по нему ничего не выбирает
		if (lyricsMode && inside(mx, my, trackList.x(), trackList.y(), trackList.width(), trackList.height())) {
			return true;
		}

		if (overVolume(mx, my)) {
			if (inside(mx, my, volumeBarX, transportY, volumeBarW, transportH)) {
				draggingVolume = true;
				applyVolumeAt(mx);
			} else {
				toggleMute();
			}
			return true;
		}

		// у гостя перемотка чужая: полоса только показывает позицию хоста
		if (!Party.guest() && inside(mx, my, progressX, progressY - 6, progressW, 17)) {
			draggingProgress = true;
			seekTo(mx);
			return true;
		}

		if (hasMoreResults() && trackList.footerHit(mx, my)) {
			// повторяем тот же запрос: сервис отдаст следующую страницу
			if (searchField != null) {
				searchField.setValue(lastQuery);
			}
			typing = false;
			doSearch();
			return true;
		}

		List<MusicTrack> tracks = currentTracks();
		int row = trackList.rowAt(mx, my, tracks.size());
		if (row >= 0) {
			MusicTrack track = tracks.get(row);
			int rowY = trackList.rowY(row);
			int durationWidth = font.width(track.durationText());
			int heartZone = trackList.heartZoneX(durationWidth, tracks.size()) - 2;
			if (inside(mx, my, heartZone, rowY, 14, TrackList.ROW_H - 2)) {
				toggleLike(track);
				return true;
			}
			if (Party.guest()) {
				// очередь задаёт хост: свой трек поверх его музыки не включаем
				return true;
			}
			// клик по уже играющему треку — пауза/продолжить, а не рестарт с нуля
			if (track.equals(player.current()) && player.state() != PlayerController.State.IDLE) {
				togglePlayback();
				return true;
			}
			LOGGER.info("discbox: выбран трек {} (индекс {})", track.displayLine(), row);
			// в очереди сохраняем её режим: волна остаётся волной, список — списком
			player.playQueue(tracks, row, waveMode || (queueMode && player.endless()));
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

		if (providerMenu.isOpen() || settingsMenu.isOpen() || trackMenu.isOpen()) {
			if (event.key() == InputConstants.KEY_ESCAPE) {
				closeMenus();
				return true;
			}
		}

		if (event.key() == InputConstants.KEY_TAB) {
			return focusOtherField();
		}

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

	/** Закрытие возвращает туда, откуда открыли: в игру или в прежний экран. */
	@Override
	public void onClose() {
		DiscboxClient.closePlayer();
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
		SESSION.results = results;
		SESSION.waveMode = waveMode;
		SESSION.queueMode = queueMode;
		SESSION.scroll = trackList.scroll();
		SESSION.status = status;
		SESSION.query = searchField == null ? SESSION.query : searchField.getValue();
		open = false;
		super.removed();
	}

	// ---------------------------------------------------------------- действия

	private void login() {
		MusicProvider active = provider;
		if (active == null) {
			return;
		}
		String token = tokenField == null ? "" : tokenField.getValue().trim();
		if (token.isEmpty()) {
			status = Text.tr("discbox.login.empty");
			return;
		}
		status = Text.tr("discbox.login.checking");
		active.authorize(token).whenComplete((name, error) -> runOnClient(() -> {
			if (error != null) {
				status = Errors.message(error);
			} else if ("local".equals(active.id())) {
				status = Text.tr("discbox.local.ready", name);
			} else {
				// токен лежит в конфиге открытым текстом — предупреждаем сразу
				status = Text.tr("discbox.login.ok", name);
			}
		}));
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
		// повторный поиск того же запроса листает следующую страницу
		boolean sameQuery = !waveMode && !queueMode && !typing && query.equalsIgnoreCase(lastQuery);
		search(query, sameQuery ? lastPage + 1 : 0, true);
	}

	/**
	 * Запрос к сервису: страница, пометка «Показать ещё» и текст статуса.
	 * Колбэк приходит из сети, поэтому экран меняем в потоке клиента.
	 */
	private void search(String query, int page, boolean remember) {
		if (provider == null || query == null || query.isEmpty()) {
			return;
		}
		if (!provider.isAuthorized()) {
			status = Text.tr(provider.setupKey());
			return;
		}
		status = Text.tr("discbox.search.searching", query);
		provider.search(query, page).whenComplete((tracks, error) -> runOnClient(() -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			if (remember) {
				rememberQuery(query);
			}
			lastQuery = query;
			lastPage = page;
			waveMode = false;
			queueMode = false;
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
			// «Показать ещё» имеет смысл только у поиска: у избранного и
			// библиотеки следующей страницы нет
			paged = true;
			status = tracks.isEmpty()
					? Text.tr("discbox.search.nothing")
					: Text.tr("discbox.search.found", results.size());
		}));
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
		typing = false;
	}

	// ---------------------------------------------------------------- поиск по мере ввода

	/** Поле поиска поменяли: запрос уйдёт, когда игрок перестанет печатать. */
	private void onQueryTyped(String value) {
		typedQuery = value == null ? "" : value.trim();
		typedAt = System.currentTimeMillis();
		typing = true;
	}

	/** Тик экрана: поиск по вводу, но только после паузы — иначе запрос на букву. */
	@Override
	public void tick() {
		requestLyricsIfNeeded();
		if (!typing || System.currentTimeMillis() - typedAt < TYPING_DELAY_MS) {
			return;
		}
		typing = false;
		if (typedQuery.isEmpty() || typedQuery.equalsIgnoreCase(lastQuery)) {
			return;
		}
		search(typedQuery, 0, false);
	}

	/** Tab переключает фокус между полем поиска и строкой доступа. */
	private boolean focusOtherField() {
		if (tokenField == null || searchField == null) {
			return false;
		}
		boolean toSearch = tokenField.isFocused() || !searchField.isFocused();
		tokenField.setFocused(!toSearch);
		searchField.setFocused(toSearch);
		setFocused(toSearch ? searchField : tokenField);
		return true;
	}

	/** Колбэк сети приходит не в клиентском потоке: экран меняем только в игре. */
	private static void runOnClient(Runnable task) {
		Minecraft.getInstance().execute(task);
	}

	private void clearSearch() {
		if (searchField != null) {
			searchField.setValue("");
		}
		typing = false;
		historyIndex = -1;
		status = "";
	}

	private void loadWave() {
		if (provider == null) {
			return;
		}
		if (!provider.isAuthorized()) {
			status = Text.tr(provider.setupKey());
			return;
		}
		status = Text.tr(provider.waveLoadingKey());
		// передаём то, что уже слушали: иначе волна начинает с одного и того же набора
		provider.personalWave(PlayerController.get().queue()).whenComplete((tracks, error) -> runOnClient(() -> {
			if (error != null) {
				status = Errors.message(error);
				return;
			}
			if (tracks.isEmpty()) {
				status = Text.tr(provider.waveEmptyKey());
				return;
			}
			results = tracks;
			waveMode = true;
			queueMode = false;
			trackList.scrollTo(0, 0);
			status = Text.tr(provider.waveLoadedKey(), tracks.size());
			PlayerController.get().playQueue(tracks, 0, true);
		}));
	}

	private List<MusicTrack> currentTracks() {
		return waveMode || queueMode ? PlayerController.get().queue() : results;
	}

	/** Показывать ли «Показать ещё»: это поиск (не волна) и результат уже есть. */
	private boolean hasMoreResults() {
		return paged && !waveMode && !results.isEmpty() && !lastQuery.isEmpty();
	}

	private void openLibrary() {
		if (provider == null || !provider.isAuthorized()) {
			status = Text.tr(provider == null ? "discbox.need.login" : provider.setupKey());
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
				runOnClient(() -> status = Errors.message(error));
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
		closeMenus();
		if (candidate == null || candidate == provider) {
			return;
		}
		LOGGER.info("discbox: сервис переключён на {}", candidate.id());
		provider = candidate;
		// у другого сервиса свой токен/папка — строку доступа показываем заново
		tokenRowOpen = false;
		waveMode = false;
		queueMode = false;
		paged = false;
		results = List.of();
		trackList.scrollTo(0, 0);
		// у локальной музыки вместо входа — папка: сразу говорим, какая именно
		if (candidate.isAuthorized()) {
			status = "local".equals(candidate.id())
					? Text.tr("discbox.local.ready", candidate.credential())
					: "";
		} else {
			status = Text.tr(candidate.setupKey());
		}
		rebuildWidgets();
	}

	/** Подпись у активного сервиса; пока сервиса нет — ключ по умолчанию. */
	private String providerKey(String fallback, java.util.function.Function<MusicProvider, String> key) {
		return Text.tr(provider == null ? fallback : key.apply(provider));
	}

	private void openTheme() {
		Minecraft.getInstance().setScreenAndShow(new ThemeScreen());
	}

	private void openEqualizer() {
		Minecraft.getInstance().setScreenAndShow(new EqualizerScreen());
	}

	private void openParty() {
		Minecraft.getInstance().setScreenAndShow(new PartyScreen());
	}

	/** Строка токена прячется за кнопкой с ключом. */
	private void toggleTokenRow() {
		tokenRowOpen = !tokenRowOpen;
		rebuildWidgets();
	}

	private void toggleShuffle() {
		PlayerController player = PlayerController.get();
		player.toggleShuffle();
		status = Text.tr(player.shuffle() ? "discbox.shuffle.on" : "discbox.shuffle.off");
	}

	private void cycleRepeat() {
		PlayerController player = PlayerController.get();
		player.cycleRepeat();
		status = switch (player.repeat()) {
			case OFF -> Text.tr("discbox.repeat.off");
			case ONE -> Text.tr("discbox.repeat.one");
			case ALL -> Text.tr("discbox.repeat.all");
		};
	}

	/** Кнопка, которую гость не может нажать: остаётся на месте, но гаснет. */
	private static IconButton lockable(IconButton button, boolean enabled) {
		button.active = enabled;
		return button;
	}

	// ---------------------------------------------------------------- меню и очередь

	private void closeMenus() {
		providerMenu.close();
		settingsMenu.close();
		trackMenu.close();
	}

	private void toggleProviderMenu() {
		if (providerMenu.isOpen()) {
			providerMenu.close();
			return;
		}
		closeMenus();
		List<ContextMenu.Item> items = new ArrayList<>();
		int highlight = -1;
		for (MusicProvider candidate : providerChoices) {
			if (candidate == provider) {
				highlight = items.size();
			}
			items.add(new ContextMenu.Item(Text.provider(candidate), () -> switchProvider(candidate)));
		}
		int y = providerButtonY + 16 + 2;
		providerMenu.open(font, 0, y, items, highlight, providerButtonW, panelW - PAD * 2);
		providerMenu.placeAt(panelX + panelW - PAD - providerMenu.width(), y);
	}

	private void toggleSettingsMenu() {
		if (settingsMenu.isOpen()) {
			settingsMenu.close();
			return;
		}
		closeMenus();
		int y = providerButtonY + 16 + 2;
		settingsMenu.open(font, 0, y, settingsItems, -1, 0, panelW - PAD * 2);
		settingsMenu.placeAt(Math.max(panelX + PAD, settingsButtonX + 18 - settingsMenu.width()), y);
	}

	/** Правый клик по строке: меню действий, а не мгновенное действие. */
	private boolean openTrackMenu(double mouseX, double mouseY) {
		closeMenus();
		if (lyricsMode) {
			// на месте списка текст: строк треков там нет
			return false;
		}
		List<MusicTrack> tracks = currentTracks();
		int row = trackList.rowAt(mouseX, mouseY, tracks.size());
		if (row < 0) {
			return false;
		}
		MusicTrack track = tracks.get(row);
		boolean liked = Favorites.contains(track);
		List<ContextMenu.Item> items;
		if (Party.guest()) {
			// очередью хоста гость не управляет: он может только попросить трек
			items = List.of(
					new ContextMenu.Item(Text.tr("discbox.party.request.send"), () -> requestTrack(track)),
					new ContextMenu.Item(Text.tr(liked ? "discbox.menu.unlike" : "discbox.menu.like"),
							() -> toggleLike(track)),
					new ContextMenu.Item(Text.tr("discbox.menu.copy"), () -> copyTitle(track)));
		} else {
			items = List.of(
					new ContextMenu.Item(Text.tr("discbox.menu.play"), () -> playFromList(track)),
					new ContextMenu.Item(Text.tr("discbox.menu.queue"), () -> enqueue(track)),
					new ContextMenu.Item(Text.tr(liked ? "discbox.menu.unlike" : "discbox.menu.like"),
							() -> toggleLike(track)),
					new ContextMenu.Item(Text.tr("discbox.menu.copy"), () -> copyTitle(track)));
		}
		trackMenu.open(font, 0, 0, items, -1, 0, panelW - PAD * 2);
		// меню не должно уезжать за панель: прижимаем к её краям
		int x = (int) Math.max(panelX + PAD,
				Math.min(mouseX, panelX + panelW - PAD - trackMenu.width()));
		int y = (int) Math.max(panelY + PAD,
				Math.min(mouseY, panelY + panelH - PAD - trackMenu.height()));
		trackMenu.placeAt(x, y);
		return true;
	}

	private void playFromList(MusicTrack track) {
		if (Party.guest()) {
			status = Text.tr("discbox.party.controlled", Party.hostName());
			return;
		}
		List<MusicTrack> tracks = currentTracks();
		int index = tracks.indexOf(track);
		if (index >= 0) {
			PlayerController.get().playQueue(tracks, index, waveMode);
		}
	}

	private void enqueue(MusicTrack track) {
		if (Party.guest()) {
			status = Text.tr("discbox.party.controlled", Party.hostName());
			return;
		}
		PlayerController.get().addToQueue(track);
		status = Text.tr("discbox.menu.queued", track.displayLine());
	}

	/** Гость просит трек у хоста: ответ приходит из сети, поэтому через runOnClient. */
	private void requestTrack(MusicTrack track) {
		status = Text.tr("discbox.party.request.sending");
		Party.request(track).whenComplete((message, error) -> runOnClient(() -> status = message));
	}

	private void copyTitle(MusicTrack track) {
		Minecraft.getInstance().keyboardHandler.setClipboard(track.displayLine());
		status = Text.tr("discbox.menu.copied", track.displayLine());
	}

	/** Очередь плеера в списке: видно, что будет играть дальше. */
	private void showQueue() {
		List<MusicTrack> tracks = PlayerController.get().queue();
		if (tracks.isEmpty()) {
			status = Text.tr("discbox.queue.empty");
			return;
		}
		queueMode = true;
		waveMode = false;
		paged = false;
		lastQuery = "";
		trackList.scrollTo(0, tracks.size());
		status = Text.tr("discbox.queue.loaded", tracks.size());
	}

	/** Слой поверх виджетов: шеврон на кнопке и сам список сервисов. */
	private void paintOverlay(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		// поле ввода обводится до списков: они должны ложиться поверх рамок
		paintFieldFrame(graphics, tokenField);
		paintFieldFrame(graphics, searchField);
		// шеврон лежит на тёмном теле кнопки, поэтому цвет берётся накнопочный
		Icons.chevron(graphics, providerButtonX + providerButtonW - 8, providerButtonY + 8,
				providerMenu.isOpen(), Theme.ON_BUTTON_DIM);
		settingsMenu.paint(graphics, font, mouseX, mouseY);
		providerMenu.paint(graphics, font, mouseX, mouseY);
		// меню трека последним: оно открывается поверх остальных
		trackMenu.paint(graphics, font, mouseX, mouseY);
	}

	/** В светлой теме поле обводится снаружи, как панель; в фокусе — не надо: ваниль красит рамку сама. */
	private static void paintFieldFrame(GuiGraphicsExtractor graphics, EditBox field) {
		if (field == null || !field.visible) {
			return;
		}
		Theme.fieldFrame(graphics, field.getX(), field.getY(), field.getWidth(), field.getHeight(),
				field.isFocused());
	}

	private void seekTo(double mouseX) {
		double fraction = Math.max(0.0, Math.min(1.0, (mouseX - progressX) / progressW));
		PlayerController.get().seek(fraction * PlayerController.get().displayDurationSeconds());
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
