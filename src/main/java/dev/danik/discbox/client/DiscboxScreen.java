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

	private static final int PANEL_W = MenuShell.PANEL_W;
	private static final int PANEL_H = MenuShell.PANEL_H;
	/** Вкладки сайдбара: список, текст песни, очередь и настройки. */
	private static final int TAB_LIST = 0;
	private static final int TAB_LYRICS = 1;
	private static final int TAB_QUEUE = 2;
	private static final int TAB_SETTINGS = 3;
	private static final int TAB_COUNT = 4;
	private static final String[][] TAB_ICONS = {
			MenuShell.ICON_LIST, MenuShell.ICON_NOTE, MenuShell.ICON_QUEUE, MenuShell.ICON_GEAR};
	private static final int PAD = 8;
	/** Сколько едет плашка выделения при переключении вкладки. */
	private static final long TAB_SLIDE_NS = 140_000_000L;
	/** Обложка в блоке «сейчас играет». */
	private static final int NOW_COVER = 38;
	/** В 26.3 кнопки мыши нумеруются с единицы: левая — 1 (так же проверяет AbstractWidget). */
	private static final int LEFT_BUTTON = 1;
	/** Правая кнопка: по ней открывается меню действий с треком. */
	private static final int RIGHT_BUTTON = 3;
	private static final int HISTORY_LIMIT = 5;
	/** Пауза в наборе, после которой поле поиска запрашивает сервис. */
	private static final long TYPING_DELAY_MS = 600;
	/** Зазор между соседними кнопками в строке: 3 px читается ровнее, чем 4. */
	private static final int ROW_GAP = 3;
	/** Мышь не двигалась столько — вместо списка показывается текст песни. */
	private static final long LYRICS_IDLE_MS = 10_000;

	private MusicProvider provider;

	private EditBox tokenField;
	private EditBox searchField;

	private int panelX;
	private int panelY;
	private int panelW;
	private int panelH;
	/** Открытая вкладка сайдбара, её подписи и масштаб их интерфейса. */
	private int tab;
	private float zoom = 1f;
	private String[] tabLabels = new String[0];

	private int searchFieldY;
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
	/** Настройки за одной кнопкой: эквалайзер, очередь и цвета мода. */
	private List<ContextMenu.Item> settingsItems = List.of();
	private List<MusicProvider> providerChoices = List.of();

	/** Список треков живёт в своём классе: строки, прокрутка, попадания мыши. */
	private final TrackList trackList = new TrackList();
	/** Где был курсор в прошлом кадре: по нему считается простой мыши. */
	private double lastMouseX = Double.NaN;
	private double lastMouseY = Double.NaN;
	private long mouseMovedAt;
	/** Проявление текста вместо списка: 0 — список, 1 — текст. */
	private float lyricsFade;
	private long frameAt;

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
	/** История поиска: -1 — поле не листали. */
	private int historyIndex = -1;
	private String lastQuery = "";
	private int lastPage;
	/** Результаты пришли из поиска: у них есть следующая страница. */
	private boolean paged;
	/** Режим вкладки «Список» на время ухода в очередь: возвращаемся к нему же. */
	private boolean listWaveMode;
	private boolean listPaged;
	private String listLastQuery = "";

	private boolean draggingProgress;
	private boolean draggingVolume;
	/** init() уже отработал: при пересборке виджетов прокрутку не сбрасываем. */
	private boolean laidOut;
	/** Откуда плашка вкладки едет и когда тронулась; -1 — уже стоит на месте. */
	private float tabSlideFrom = -1f;
	private long tabSlideAt;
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
		/** Режим списка, к которому вернуться из очереди после переоткрытия. */
		boolean listWave;
		boolean listPaged;
		String listQuery = "";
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
		this.listWaveMode = SESSION.listWave;
		this.listPaged = SESSION.listPaged;
		this.listLastQuery = SESSION.listQuery;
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
		SESSION.listWave = false;
		SESSION.listPaged = false;
		SESSION.listQuery = "";
		Minecraft.getInstance().setScreenAndShow(new DiscboxScreen());
	}

	/**
	 * Их меню масштабируется целиком: панель рисуется в матрице, сжатой на
	 * {@code zoom}, а курсор для попаданий делится на неё же. Поэтому при
	 * маленьком окне плеер уменьшается, а не перекраивается.
	 */
	@Override
	public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		if (zoom == 1f) {
			super.extractRenderState(graphics, mouseX, mouseY, delta);
			return;
		}
		graphics.pose().pushMatrix();
		graphics.pose().scale(zoom, zoom);
		super.extractRenderState(graphics, Math.round(mouseX / zoom), Math.round(mouseY / zoom), delta);
		graphics.pose().popMatrix();
	}

	@Override
	protected void init() {
		open = true;
		if (tab == TAB_LIST) {
			// очередь — отдельная вкладка: со списком её режим не смешиваем
			queueMode = false;
		}
		tabLabels = new String[]{
				Text.tr("discbox.tab.list"), Text.tr("discbox.tab.lyrics"),
				Text.tr("discbox.tab.queue"), Text.tr("discbox.tab.settings")};
		mouseMovedAt = System.currentTimeMillis();
		lyricsFade = 0f;
		frameAt = 0;

		// Важно: панель должна быть в списке renderables ПЕРВОЙ — в 26.3
		// Screen.extractRenderState рисует их в порядке добавления, иначе
		// фон перекроет поля ввода.
		addRenderableOnly(this::paint);

		// панель их пропорций: при нехватке места она сжимается целиком,
		// как у IntegrationMod, а не перекраивается в узкую
		zoom = MenuShell.zoom(width, height);
		panelW = PANEL_W;
		panelH = PANEL_H;
		panelX = Math.round((width / zoom - panelW) / 2f);
		panelY = Math.round((height / zoom - panelH) / 2f);

		int bottom = panelY + panelH;
		int contentX = MenuShell.contentX(panelX);
		int contentW = MenuShell.contentW(panelW);

		// --- шапка: название мода, справа — совместное прослушивание, одна кнопка
		// настроек и название сервиса, открывающее список
		providerChoices = List.copyOf(MusicProviders.all());
		settingsItems = List.of(
				new ContextMenu.Item(Text.tr("discbox.button.equalizer"), this::openEqualizer),
				new ContextMenu.Item(Text.tr("discbox.button.queue"), () -> selectTab(TAB_QUEUE)),
				new ContextMenu.Item(Text.tr("discbox.button.theme"), this::openTheme));
		String providerName = Text.provider(provider);
		providerButtonY = panelY + 5;
		// подпись прижата влево, справа остаётся место только под шеврон:
		// с центрированием кнопка выходила на 10 px шире и перевешивала шапку
		providerButtonW = font.width(providerName) + 24;
		// правый край — по колонке контента, как у остальных кнопок: от края
		// панели кнопка сервиса выпирала на 4 px за общий край
		providerButtonX = contentX + contentW - providerButtonW;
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

		// --- токен живёт на вкладке настроек, поэтому поиск начинается сразу под шапкой
		tokenField = null;
		searchFieldY = panelY + 30;

		if (tab != TAB_QUEUE) {
			// --- строка поиска: [поле] [×] [лупа] [Моя волна] [библиотека]
			// на узкой панели «Волна» становится иконкой, а «×» убирается: иначе поле
			// поиска сжимается до нечитаемых 20 px
			// одно место для избранного, «мне нравится» и плейлистов — кнопка «Библиотека»
			int libX = contentX + contentW - 26;
			boolean compact = contentW < 300;
			String waveLabel = providerKey("discbox.button.wave", MusicProvider::waveKey);
			// запас 26 px — иконка с зазором и поля по краям; 120 хватает самым длинным
			// подписям ("Перемешать папку", "Shuffle the folder"), а поле поиска остаётся
			// шире 150 px
			int waveW = compact ? 26 : Math.min(120, font.width(waveLabel) + 26);
			int waveX = libX - ROW_GAP - waveW;
			int searchX = waveX - ROW_GAP - 26;
			int clearX = searchX - ROW_GAP - 16;
			int searchFieldW = Math.max(40, (compact ? searchX : clearX) - 2 - contentX);
			// при пересоздании виджетов (например, при смене размера окна) сохраняем ввод
			String query = searchField == null ? SESSION.query : searchField.getValue();
			searchField = new EditBox(font, contentX, searchFieldY, searchFieldW, rowHeight,
					Component.translatable("discbox.field.search"));
			searchField.setMaxLength(120);
			searchField.setHint(Component.translatable("discbox.field.search.hint"));
			searchField.setValue(query);
			// поиск по мере ввода: responder только запоминает текст, запрос уходит из tick()
			searchField.setResponder(this::onQueryTyped);
			typedQuery = query;
			addListWidget(searchField);

			// кнопки строк ввода — тоже ванильные Button
			if (!compact) {
				addListWidget(IconButton.icon(clearX, searchFieldY, 16, rowHeight,
						IconButton.Glyph.CLOSE, IconButton.Tone.SECONDARY,
						Component.translatable("discbox.button.clear"), button -> clearSearch()));
			}
			addListWidget(IconButton.icon(searchX, searchFieldY, 26, rowHeight,
					IconButton.Glyph.SEARCH, IconButton.Tone.SECONDARY,
					Component.translatable("discbox.button.search"), button -> doSearch()));
			addListWidget(IconButton.of(waveX, searchFieldY, waveW, rowHeight,
					IconButton.Glyph.EQUALIZER, Component.literal(waveLabel), !compact,
					IconButton.Tone.SECONDARY, button -> loadWave()));
			addListWidget(IconButton.icon(libX, searchFieldY, 26, rowHeight,
					IconButton.Glyph.LIST, IconButton.Tone.SECONDARY,
					Component.translatable(providerKey("discbox.button.library", MusicProvider::libraryKey)),
					button -> openLibrary()));
		}
		else {
			// в очереди поля поиска нет, и ссылка на старое поле не нужна
			searchField = null;
		}

		// --- список: всё место между поиском и блоком «сейчас играет»

		// блок «сейчас играет» выше: обложка стала 38 px, а название — крупнее
		nowTitleY = bottom - 100;
		nowArtistY = nowTitleY + 13;
		progressX = contentX;
		progressW = contentW;
		progressY = bottom - 60;
		statusY = bottom - 13;
		timeY = bottom - 52;

		// --- транспорт: три кнопки по центру панели, громкость — слева от них
		transportY = bottom - 42;
		// высота управляющих кнопок — как у них
		transportH = 22;
		prevW = 30;
		playW = 46;
		nextW = 30;
		int transportGroupW = prevW + 6 + playW + 6 + nextW;
		// транспорт центрируем по области контента, а не по всей панели:
		// иначе он уезжает вправо под сайдбар
		int transportGroupX = contentX + (contentW - transportGroupW) / 2;
		prevX = transportGroupX;
		playX = prevX + prevW + 6;
		nextX = playX + playW + 6;
		volumeIconX = contentX;
		volumeBarX = volumeIconX + 16;
		boolean modes = panelW >= 340;
		int shuffleX = modes ? prevX - 10 - 18 : 0;
		int repeatX = modes ? nextX + nextW + 10 : 0;
		volumeBarW = Math.max(30, (modes ? shuffleX - 12 : prevX - 10) - volumeBarX);
		// шкала по центру транспортной кнопки: иконка и полоса на одной линии
		volumeY = transportY + transportH / 2 - 1;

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
		addRenderableWidget(IconButton.icon(contentX + contentW - 22, bottom - PAD - 16, 22, 16,
				IconButton.Glyph.CARD, IconButton.Tone.SECONDARY,
				Component.translatable("discbox.button.hud"), button -> toggleHud()));

		// в очереди над списком нет строки поиска: список начинается сразу под
		// заголовком и забирает освободившееся место, а «Показать ещё» ей не нужно
		int listY = tab == TAB_QUEUE ? panelY + 30 : searchFieldY + rowHeight + 6;
		// зазор до обложки «сейчас играет» — небольшой, но не вплотную
		int listSpace = Math.max(2 * TrackList.ROW_H, nowTitleY - 10 - listY);
		// место под «Показать ещё» резервируем всегда: иначе строка появлялась бы
		// только после пересборки экрана, потому что раскладка считается здесь
		trackList.layout(contentX, listY, contentW, listSpace, tab != TAB_QUEUE);
		// позиция с момента открытия нужна только на первой раскладке: при
		// пересборке виджетов (HUD, смена сервиса, ресайз) сохраняем текущую
		trackList.scrollTo(laidOut ? trackList.scroll() : SESSION.scroll, currentTracks().size());
		laidOut = true;

		// токен и папка сервиса — в настройках: вводить их здесь, а не поверх списка
		if (tab == TAB_SETTINGS && provider != null) {
			boolean localFiles = "local".equals(provider.id());
			int tokenY = settingsTokenY() + 12;
			int tokenW = Math.max(60, contentW - ROW_GAP - 26);
			tokenField = new EditBox(font, contentX, tokenY, tokenW, rowHeight,
					Component.translatable(providerKey("discbox.field.token", MusicProvider::credentialFieldKey)));
			tokenField.setMaxLength(4096);
			tokenField.setHint(Component.translatable(localFiles
					? "discbox.field.folder.hint"
					: "discbox.credential." + provider.id()));
			tokenField.setValue(provider.credential());
			addRenderableWidget(tokenField);
			addRenderableWidget(IconButton.icon(contentX + contentW - 26, tokenY, 26, rowHeight,
					localFiles ? IconButton.Glyph.FOLDER : IconButton.Glyph.ENTER, IconButton.Tone.SECONDARY,
					Component.translatable(localFiles ? "discbox.button.scan" : "discbox.button.login"),
					button -> login()));
		}

		// список сервисов рисуется последним, поэтому поля ввода его не перекрывают
		addRenderableOnly(this::paintOverlay);

		LOGGER.info("discbox: экран открыт, окно {}x{}, панель {}x{} в ({},{}), строк в списке {}",
				width, height, panelW, panelH, panelX, panelY, trackList.height() / TrackList.ROW_H);
	}

	/** Строка поиска и поле доступа живут только на вкладке списка. */
	private void addListWidget(net.minecraft.client.gui.components.AbstractWidget widget) {
		if (tab == TAB_LIST) {
			addRenderableWidget(widget);
		}
	}

	// ---------------------------------------------------------------- отрисовка

	private void paint(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
		PlayerController player = PlayerController.get();
		int x = panelX;
		int y = panelY;
		trackMouse(mouseX, mouseY);
		// строка под курсором в окне текста и во вкладке: по ней клик перематывает
		LyricsWindow.hover(mouseX / zoom, mouseY / zoom);

		int contentX = MenuShell.contentX(x);
		int contentW = MenuShell.contentW(panelW);
		Theme.panel(graphics, x, y, panelW, panelH, Theme.BG, Theme.BORDER);
		// левая колонка с вкладками, как в меню IntegrationMod
		MenuShell.sidebar(graphics, font, x, y, panelH, tab, tabSlide(),
				MenuShell.tabAt(mouseX, mouseY, x, y, TAB_COUNT), tabLabels, TAB_ICONS);
		// шапка как у них: заголовок в 1.5× и линия под ним
		Text.title(graphics, font, "discbox", contentX, y + 7, Theme.TITLE);
		Theme.divider(graphics, contentX, y + 26, contentW);

		switch (tab) {
			case TAB_LYRICS -> LyricsWindow.renderTab(graphics, contentX, y + 30, contentW,
					panelH - 30 - 104);
			case TAB_SETTINGS -> paintSettings(graphics, mouseX, mouseY);
			default -> paintList(graphics, player, mouseX, mouseY);
		}
		drawNowPlaying(graphics, player);
		drawVolume(graphics, mouseX, mouseY, player);

		// внизу слева — только сообщения о событиях; подсказку по управлению убрали
		if (!status.isEmpty()) {
			graphics.text(font, Text.fit(font, status, MenuShell.contentW(panelW) - 30),
					MenuShell.contentX(x), statusY, Theme.TEXT_FAINT);
		}
	}

	/**
	 * Вкладка списка и очередь: одна таблица, разное содержимое. Текст вместо
	 * списка появляется только на списке, очередь листается как обычно.
	 */
	private void paintList(GuiGraphicsExtractor graphics, PlayerController player, int mouseX, int mouseY) {
		if (tab == TAB_QUEUE) {
			trackList.draw(graphics, font, currentTracks(), player.displayTrack(), mouseX, mouseY,
					providerKey("discbox.list.empty", MusicProvider::emptyKey));
			return;
		}
		tickLyricsFade();
		if (lyricsFade < 1f) {
			trackList.draw(graphics, font, currentTracks(), player.displayTrack(), mouseX, mouseY,
					providerKey("discbox.list.empty", MusicProvider::emptyKey));
			if (hasMoreResults()) {
				trackList.drawFooter(graphics, font, Text.tr("discbox.list.more"), mouseX, mouseY);
			}
		}
		if (lyricsFade > 0.02f) {
			// мышь давно стоит: поверх списка проявляется текст, как было до отдельного окна
			Theme.well(graphics, trackList.x(), trackList.y(), trackList.width(), trackList.height(),
					lyricsFade);
			LyricsWindow.renderList(graphics, trackList.x(), trackList.y(), trackList.width(),
					trackList.height(), lyricsFade);
		}
	}

	/** Вкладка настроек: те же действия, что в меню-гамбургере, но строками. */
	private void paintSettings(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
		int x = MenuShell.contentX(panelX);
		int w = MenuShell.contentW(panelW);
		for (int i = 0; i < settingsItems.size(); i++) {
			int rowY = settingsRowY(i);
			boolean hover = inside(mouseX, mouseY, x, rowY, w, SETTINGS_ROW_H);
			Theme.panel(graphics, x, rowY, w, SETTINGS_ROW_H, hover ? Theme.BTN_HOVER : Theme.BTN,
					hover ? Theme.ACCENT : Theme.BORDER);
			graphics.text(font, Text.fit(font, settingsItems.get(i).label(), w - 16), x + 8, rowY + 7,
					hover ? Theme.TEXT : Theme.TEXT_DIM, false);
		}
		// вход в сервис — здесь, а не строкой над списком: токен меняют редко,
		// и он не должен отнимать место у поиска
		graphics.text(font, Text.fit(font, providerKey("discbox.button.credentials",
				MusicProvider::credentialKey), w), x, settingsTokenY(), Theme.TEXT_DIM, false);
	}

	/** Верх блока токена: сразу под строками настроек. */
	private int settingsTokenY() {
		return panelY + 32 + settingsItems.size() * 25 + 8;
	}

	private static final int SETTINGS_ROW_H = 22;

	private int settingsRowY(int index) {
		// шаг 25 — как у их списков и вкладок
		return panelY + 32 + index * 25;
	}

	/** Строка настроек под курсором или -1. */
	private int settingsRowAt(double mouseX, double mouseY) {
		int x = MenuShell.contentX(panelX);
		int w = MenuShell.contentW(panelW);
		for (int i = 0; i < settingsItems.size(); i++) {
			if (inside(mouseX, mouseY, x, settingsRowY(i), w, SETTINGS_ROW_H)) {
				return i;
			}
		}
		return -1;
	}

	/** Переключение вкладки: виджеты пересобираются, список и очередь не путаются. */
	private void selectTab(int index) {
		if (index < 0 || index >= TAB_COUNT || index == tab) {
			return;
		}
		// плашка едет от текущего положения, даже если прошлый переезд не закончен
		tabSlideFrom = tabSlide();
		tabSlideAt = System.nanoTime();
		tab = index;
		closeMenus();
		if (index == TAB_QUEUE) {
			showQueue();
		} else if (index == TAB_LIST) {
			// возвращаемся к тому списку, который был до ухода в очередь
			if (queueMode) {
				waveMode = listWaveMode;
				paged = listPaged;
				lastQuery = listLastQuery;
			}
			queueMode = false;
		}
		rebuildWidgets();
	}

	/** Положение плашки выделения между вкладками; -1 от старта — стоит на месте. */
	private float tabSlide() {
		if (tabSlideFrom < 0f) {
			return tab;
		}
		float t = Math.min(1f, (System.nanoTime() - tabSlideAt) / (float) TAB_SLIDE_NS);
		if (t >= 1f) {
			tabSlideFrom = -1f;
			return tab;
		}
		// ease-out: трогается быстро и мягко встаёт на новое место
		float left = 1f - t;
		return tabSlideFrom + (tab - tabSlideFrom) * (1f - left * left * left);
	}

	/** Проявление и уход текста: четверть секунды, чтобы подмен не был рывком. */
	private void tickLyricsFade() {
		long now = System.nanoTime();
		float step = frameAt == 0 ? 0f : Math.min(0.1f, (now - frameAt) / 1_000_000_000f) / 0.25f;
		frameAt = now;
		float target = lyricsInList() ? 1f : 0f;
		lyricsFade = target > lyricsFade ? Math.min(target, lyricsFade + step)
				: Math.max(target, lyricsFade - step);
	}

	/** Текст уже накрыл список (или ещё уходит): трогать строки под ним нельзя. */
	private boolean lyricsCover() {
		return lyricsFade > 0.05f;
	}

	/** Запоминает, когда курсор в последний раз сдвинулся. */
	private void trackMouse(double mouseX, double mouseY) {
		if (mouseX == lastMouseX && mouseY == lastMouseY) {
			return;
		}
		lastMouseX = mouseX;
		lastMouseY = mouseY;
		mouseMovedAt = System.currentTimeMillis();
	}

	/**
	 * Текст песни вместо списка: отдельного окна на экране нет (его выключили
	 * или скрыт весь HUD), текст уже пришёл и мышь давно не двигалась. Любое
	 * движение мыши возвращает список — он важнее.
	 */
	private boolean lyricsInList() {
		DiscboxConfig config = DiscboxConfig.get();
		if (config.lyricsWindow && !config.hudHidden) {
			return false;
		}
		return System.currentTimeMillis() - mouseMovedAt >= LYRICS_IDLE_MS
				&& LyricsWindow.hasLines()
				&& PlayerController.get().state() != PlayerController.State.IDLE;
	}

	private void drawNowPlaying(GuiGraphicsExtractor graphics, PlayerController player) {
		MusicTrack current = player.displayTrack();
		int coverX = MenuShell.contentX(panelX);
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
			// ширина — по колонке контента, как у остальных элементов шапки
			int textWidth = Math.max(30,
					MenuShell.contentX(panelX) + MenuShell.contentW(panelW) - textX);
			// название крупнее на четверть: это главная строка экрана
			Text.scaled(graphics, font, Text.fit(font, current.title(), (int) (textWidth / 1.25f)),
					textX, nowTitleY, 1.25f, Theme.TEXT);
			graphics.text(font, Text.fit(font, current.artists(), textWidth), textX, nowArtistY,
					Theme.caption(Theme.TEXT_DIM));
		}

		double duration = player.displayDurationSeconds();
		double position = player.displayPositionSeconds();
		float progress = duration <= 0 ? 0f : (float) Math.min(1.0, position / duration);

		// время — по левому краю полосы, а не панели: иначе оно уезжало под сайдбар
		graphics.text(font, Text.time(position) + " / " + Text.time(duration), progressX, timeY,
				Theme.caption(Theme.TEXT_FAINT));
		if (Party.guest()) {
			// сразу видно, почему транспорт не работает
			String owner = Text.tr("discbox.party.controlled", Party.hostName());
			int ownerW = Math.min(font.width(owner), progressW / 2);
			graphics.text(font, Text.fit(font, owner, ownerW),
					progressX + progressW - ownerW, timeY, Theme.TEXT_FAINT);
		}

		Theme.bar(graphics, progressX, progressY, progressW, 3, progress, Theme.ACCENT, Theme.TRACK, true);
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
		Theme.bar(graphics, volumeBarX, volumeY, volumeBarW, 3, volume,
				active ? Theme.ACCENT : Theme.TEXT_DIM, Theme.TRACK, active);
		// значок центрируется по той же линии, что и полоса, — иначе он висел ниже
		Icons.speaker(graphics, volumeIconX, transportY + transportH / 2 - 6, volume,
				hovered || player.muted() ? Theme.ACCENT : Theme.TEXT_DIM);
	}

	// ---------------------------------------------------------------- ввод

	@Override
	public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
		event = scaled(event);
		// открытое меню забирает клик себе раньше вкладок и строк: иначе пункт
		// «ВК Музыка» одновременно нажимал бы кнопку под собой
		if (trackMenu.handleClick(event.x(), event.y()) || providerMenu.handleClick(event.x(), event.y())
				|| settingsMenu.handleClick(event.x(), event.y())) {
			return true;
		}
		int hitTab = MenuShell.tabAt(event.x(), event.y(), panelX, panelY, TAB_COUNT);
		if (hitTab >= 0) {
			selectTab(hitTab);
			return true;
		}
		if (tab == TAB_SETTINGS) {
			int row = settingsRowAt(event.x(), event.y());
			if (row >= 0) {
				closeMenus();
				settingsItems.get(row).action().run();
				return true;
			}
			return super.mouseClicked(event, doubleClick);
		}
		if (event.button() == RIGHT_BUTTON) {
			return openTrackMenu(event.x(), event.y());
		}
		if (event.button() != LEFT_BUTTON) {
			return super.mouseClicked(event, doubleClick);
		}

		double mx = event.x();
		double my = event.y();
		PlayerController player = PlayerController.get();

		// клик по строке текста — перемотка на её таймкод
		if (LyricsWindow.click(mx, my)) {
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

		if (lyricsCover()
				&& inside(mx, my, trackList.x(), trackList.y(), trackList.width(), trackList.height())) {
			// список накрыт текстом: клик по невидимым строкам ничего не делает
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
		event = scaled(event);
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
		mouseX /= zoom;
		mouseY /= zoom;
		if (overVolume(mouseX, mouseY)) {
			applyVolume(PlayerController.get().volume() + (float) Math.signum(vertical) * 0.05f);
			return true;
		}
		if (!lyricsCover()
				&& inside(mouseX, mouseY, trackList.x(), trackList.y(), trackList.width(), trackList.height())) {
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
			// текст песни часто отстаёт или спешит: сдвигаем на четверть секунды
			if (event.key() == InputConstants.KEY_LBRACKET
					|| event.key() == InputConstants.KEY_RBRACKET) {
				boolean later = event.key() == InputConstants.KEY_RBRACKET;
				if (LyricsWindow.shiftOffset(later ? 1 : -1)) {
					status = Text.tr("discbox.lyrics.offset",
							String.format("%+.1f", LyricsWindow.offset()).replace('.', ','));
					return true;
				}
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
		SESSION.listWave = listWaveMode;
		SESSION.listPaged = listPaged;
		SESSION.listQuery = listLastQuery;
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
		if (!typing || System.currentTimeMillis() - typedAt < TYPING_DELAY_MS) {
			return;
		}
		typing = false;
		if (typedQuery.isEmpty() || typedQuery.equalsIgnoreCase(lastQuery)) {
			return;
		}
		search(typedQuery, 0, false);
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
		providerMenu.placeAt(MenuShell.contentX(panelX) + MenuShell.contentW(panelW)
				- providerMenu.width(), y);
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
		if (lyricsCover()) {
			return false; // вместо списка текст: меню трека открывать не от чего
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
		// очередь живёт своим состоянием: режим списка запоминаем и вернём его
		// при возврате на вкладку «Список», иначе волна и поиск терялись
		listWaveMode = waveMode;
		listPaged = paged;
		listLastQuery = lastQuery;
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
		// текст песни — отдельным окном справа, если оно не наезжает на панель
		int logicalWidth = Math.round(width / zoom);
		if (LyricsWindow.fits(panelX + panelW, logicalWidth)) {
			LyricsWindow.render(graphics, panelX + panelW, logicalWidth, Math.round(height / zoom));
		}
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

	/** Курсор в координатах панели: их меню тоже делит его на свой масштаб. */
	private MouseButtonEvent scaled(MouseButtonEvent event) {
		if (zoom == 1f) {
			return event;
		}
		return new MouseButtonEvent(event.x() / zoom, event.y() / zoom, event.buttonInfo());
	}

	/** Зона громкости целиком: иконка и шкала — наведение, клик и колесо. */
	private boolean overVolume(double mouseX, double mouseY) {
		return inside(mouseX, mouseY, volumeIconX - 3, transportY,
				volumeBarX + volumeBarW - volumeIconX + 3, transportH);
	}

	private static boolean inside(double mouseX, double mouseY, int x, int y, int w, int h) {
		return mouseX >= x && mouseX < x + w && mouseY >= y && mouseY < y + h;
	}
}
