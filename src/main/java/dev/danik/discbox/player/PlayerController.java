package dev.danik.discbox.player;

import dev.danik.discbox.audio.AudioCache;
import dev.danik.discbox.audio.AudioEngine;
import dev.danik.discbox.audio.CrossfadeTiming;
import dev.danik.discbox.audio.Equalizer;
import dev.danik.discbox.audio.Loudness;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;
import dev.danik.discbox.util.WaveWindow;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.IntConsumer;

/**
 * Очередь воспроизведения и состояние плеера.
 *
 * <p>Очередь бывает двух видов: обычная (поиск, избранное) — играет по кругу,
 * и «волна» — когда треки заканчиваются, сервис отдаёт следующую порцию, поэтому
 * музыка идёт без остановки.</p>
 */
public final class PlayerController {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Сколько неудачных загрузок подряд терпим, прежде чем остановиться. */
	private static final int MAX_SKIPS = 3;
	/** Предел очереди волны и сколько треков позади текущего оставлять. */
	private static final int MAX_QUEUE = 120;
	private static final int KEEP_BEFORE = 20;

	public enum State {
		IDLE,
		LOADING,
		PLAYING,
		PAUSED
	}


	private static final PlayerController INSTANCE = new PlayerController();

	public static PlayerController get() {
		return INSTANCE;
	}

	private final AudioEngine audio = new AudioEngine();
	private final ExecutorService io = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-io");
		thread.setDaemon(true);
		return thread;
	});
	/** Предзагрузка — отдельным потоком, чтобы не задерживать загрузку текущего трека. */
	private final ExecutorService prefetchIo = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-prefetch");
		thread.setDaemon(true);
		return thread;
	});
	/** Измерение громкости трека: не должно задерживать ни загрузку, ни предзагрузку. */
	private final ExecutorService analysisIo = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-loudness");
		thread.setDaemon(true);
		return thread;
	});

	private final List<MusicTrack> queue = new ArrayList<>();
	private int index = -1;
	private MusicTrack current;
	private byte[] currentAudio;
	private volatile State state = State.IDLE;
	private volatile String status = "";
	private volatile double pausedAt;
	/** С какой секунды начинать трек при следующей загрузке (восстановление позиции). */
	private volatile double pendingStart;
	/** Выравнивание громкости текущего трека: переживает перемотку и паузу. */
	private volatile float trackGain = 1f;
	private volatile int request;
	/** Волна: очередь пополняется сама. */
	private boolean endless;
	/** Перемешивание и повтор обычной очереди. */
	private volatile boolean shuffle;
	private volatile Repeat repeat = Repeat.ALL;
	private boolean appending;
	/** Просьба догрузить волну, пришедшая, пока порция уже качается. */
	private IntConsumer pendingAppend;
	private float lastAudible = 0.7f;
	/** Скачанный заранее следующий трек и тот, что качается прямо сейчас. */
	private MusicTrack prefetched;
	private byte[] prefetchedAudio;
	private MusicTrack prefetching;
	/** Неудачные загрузки подряд — чтобы не крутиться на битом списке. */
	private int failures;
	/**
	 * Гость совместной прослушки: транспорт ведёт хост, поэтому локальные команды
	 * (переключение, пауза, перемотка) игнорируются, а состояние задают методы
	 * {@code *Remote}.
	 */
	private volatile boolean guest;
	/** Индекс трека, с которого кроссфейд уже ушёл: второй раз с него не уходим. */
	private volatile int crossfadedFrom = -1;
	/** Уходящий трек и момент, когда его хвост догорел: витрина держит его до этого. */
	private volatile MusicTrack shownTrack;
	private volatile long shownUntil;
	/** Индекс, про который уже предупредили, что следующий трек не предзагружен. */
	private int crossfadeWarned = -1;

	private PlayerController() {
	}

	// ---------------------------------------------------------------- состояние

	public State state() {
		return state;
	}

	public String status() {
		return status;
	}

	public MusicTrack current() {
		synchronized (this) {
			return current;
		}
	}

	public synchronized List<MusicTrack> queue() {
		return List.copyOf(queue);
	}

	public synchronized boolean endless() {
		return endless;
	}

	public boolean shuffle() {
		return shuffle;
	}

	public Repeat repeat() {
		return repeat;
	}

	/** Разбор значения из конфига; неизвестное значение — повтор всех. */
	public static Repeat parseRepeat(String value) {
		return Repeat.parse(value);
	}

	public void setShuffle(boolean value) {
		if (shuffle == value) {
			return;
		}
		shuffle = value;
		saveState();
	}

	public void toggleShuffle() {
		setShuffle(!shuffle);
	}

	public void setRepeat(Repeat value) {
		Repeat next = value == null ? Repeat.ALL : value;
		if (repeat == next) {
			return;
		}
		repeat = next;
		saveState();
	}

	/** Повтор переключается по кругу: все → один → выключен. */
	public void cycleRepeat() {
		repeat = repeat == Repeat.ALL ? Repeat.ONE : repeat == Repeat.ONE ? Repeat.OFF : Repeat.ALL;
		saveState();
	}

	public double durationSeconds() {
		MusicTrack track = current();
		return track == null ? 0 : Math.max(0, track.durationMs()) / 1000.0;
	}

	public double positionSeconds() {
		return state == State.PLAYING ? audio.positionSeconds() : pausedAt;
	}

	/**
	 * Трек для витрины: пока догорает хвост предыдущего, показываем именно его.
	 * Иначе карточка переключалась бы на следующий за crossfade секунд до конца трека.
	 */
	public MusicTrack displayTrack() {
		MusicTrack tail = shownTrack;
		return tail != null && System.currentTimeMillis() < shownUntil ? tail : current();
	}

	/** Длительность того трека, который сейчас показан. */
	public double displayDurationSeconds() {
		MusicTrack tail = shownTrack;
		if (tail != null && System.currentTimeMillis() < shownUntil) {
			return Math.max(0, tail.durationMs()) / 1000.0;
		}
		return durationSeconds();
	}

	/** Позиция показанного трека: хвост догорает ровно до своего конца. */
	public double displayPositionSeconds() {
		MusicTrack tail = shownTrack;
		long now = System.currentTimeMillis();
		if (tail != null && now < shownUntil) {
			double duration = Math.max(0, tail.durationMs()) / 1000.0;
			return Math.max(0, duration - (shownUntil - now) / 1000.0);
		}
		return positionSeconds();
	}

	public void setVolume(float volume) {
		float clamped = Math.max(0f, Math.min(1f, volume));
		audio.setVolume(clamped);
		DiscboxConfig.get().volume = clamped;
		if (clamped > 0.001f) {
			lastAudible = clamped;
		}
	}

	public float volume() {
		return audio.getVolume();
	}

	public boolean muted() {
		return volume() <= 0.001f;
	}

	/** Прибавить/убавить звук (шаг 0.05 за щелчок колеса). */
	public void changeVolume(float delta) {
		setVolume(volume() + delta);
	}

	public void toggleMute() {
		if (muted()) {
			setVolume(lastAudible > 0.001f ? lastAudible : 0.7f);
		} else {
			setVolume(0f);
		}
	}

	// ---------------------------------------------------------------- совместная прослушка

	/** Слушаем хоста: свои треки и транспорт недоступны. */
	public boolean guest() {
		return guest;
	}

	/** Переход в режим слушателя: собственное воспроизведение выключается. */
	public void beginGuest() {
		guest = true;
		request++;
		audio.stop();
		synchronized (this) {
			queue.clear();
			index = -1;
			current = null;
			currentAudio = null;
			prefetched = null;
			prefetchedAudio = null;
			prefetching = null;
			endless = false;
		}
		pausedAt = 0;
		state = State.IDLE;
		status = "";
	}

	/** Выход из режима слушателя: мод возвращается к своему воспроизведению. */
	public void endGuest() {
		guest = false;
		request++;
		audio.stop();
		synchronized (this) {
			queue.clear();
			index = -1;
			current = null;
			currentAudio = null;
		}
		pausedAt = 0;
		state = State.IDLE;
		status = "";
	}

	/**
	 * Трек от хоста: гость играет ровно присланные байты и ничего не докачивает.
	 *
	 * @param startSeconds с какой секунды начать (хост мог уже слушать трек)
	 */
	public void playRemote(MusicTrack track, byte[] bytes, double startSeconds, boolean paused) {
		if (!guest || track == null || bytes == null || bytes.length == 0) {
			return;
		}
		double from = Math.max(0, startSeconds);
		synchronized (this) {
			queue.clear();
			queue.add(track);
			index = 0;
			current = track;
			currentAudio = bytes;
			pausedAt = from;
			request++;
			failures = 0;
		}
		if (paused) {
			audio.stop();
			state = State.PAUSED;
			status = "";
		} else {
			state = State.PLAYING;
			status = "";
			audio.play(bytes, from, this::onRemoteFinished, this::onRemoteError);
		}
		LOGGER.info("discbox: слушаю с хостом — {}", track.displayLine());
	}

	/**
	 * Позиция и пауза от хоста. Небольшое расхождение не трогаем, большое —
	 * перезапускаем трек с нужной секунды: без этого звук уезжает за минуту.
	 */
	public void syncRemote(double position, boolean playing) {
		if (!guest) {
			return;
		}
		byte[] bytes = currentAudio;
		if (bytes == null) {
			return;
		}
		if (!playing) {
			if (state == State.PLAYING) {
				pausedAt = position;
				audio.stop();
				state = State.PAUSED;
			} else if (Math.abs(pausedAt - position) > 0.75) {
				pausedAt = position;
			}
			return;
		}
		if (state != State.PLAYING) {
			// трек у гостя уже доиграл, а хост ещё на нём: не крутим финал по кругу
			if (durationSeconds() > 0 && position >= durationSeconds() - 0.5) {
				pausedAt = position;
				return;
			}
			pausedAt = position;
			state = State.PLAYING;
			audio.play(bytes, Math.max(0, position), this::onRemoteFinished, this::onRemoteError);
			return;
		}
		double local = audio.positionSeconds();
		if (local > 0 && Math.abs(local - position) > 1.5) {
			pausedAt = position;
			audio.play(bytes, Math.max(0, position), this::onRemoteFinished, this::onRemoteError);
		}
	}

	/** Хост ничего не играет: у гостя тоже тишина, но подключение остаётся. */
	public void clearRemote() {
		if (!guest) {
			return;
		}
		if (current == null && state == State.IDLE) {
			return;
		}
		request++;
		audio.stop();
		synchronized (this) {
			current = null;
			currentAudio = null;
			queue.clear();
			index = -1;
		}
		pausedAt = 0;
		state = State.IDLE;
		status = "";
	}

	/** Трек закончился у гостя: следующий пришлёт хост, сам ничего не переключаем. */
	private void onRemoteFinished() {
		state = State.IDLE;
		pausedAt = durationSeconds();
	}

	private void onRemoteError(Throwable error) {
		state = State.IDLE;
		status = Errors.text(error);
	}

	// ---------------------------------------------------------------- управление

	/** Ставит список треков в очередь и сразу включает нужный (играет по кругу). */
	public void playQueue(List<MusicTrack> tracks, int startIndex) {
		playQueue(tracks, startIndex, false);
	}

	/**
	 * Ставит список в очередь.
	 *
	 * @param endless пополнять очередь у сервиса, когда треки заканчиваются
	 */
	public void playQueue(List<MusicTrack> tracks, int startIndex, boolean endless) {
		if (guest || tracks == null || tracks.isEmpty()) {
			return;
		}
		synchronized (this) {
			queue.clear();
			queue.addAll(tracks);
			index = Math.floorMod(startIndex, queue.size());
			this.endless = endless;
			appending = false;
			prefetched = null;
			prefetchedAudio = null;
			prefetching = null;
			failures = 0;
			pendingStart = 0;
		}
		saveState();
		playCurrent();
	}

	/**
	 * Добавляет трек в конец очереди, ничего не прерывая: так работает пункт
	 * «В очередь» в контекстном меню. Пустая очередь начинает играть сразу.
	 */
	public void addToQueue(MusicTrack track) {
		if (guest || track == null) {
			return;
		}
		boolean start;
		boolean endlessQueue;
		synchronized (this) {
			start = queue.isEmpty() || index < 0;
			endlessQueue = endless;
			if (!start) {
				queue.add(track);
			}
		}
		if (start) {
			playQueue(List.of(track), 0, endlessQueue);
		} else {
			saveState();
		}
	}

	public void playNow(MusicTrack track) {
		playQueue(List.of(track), 0);
	}

	/**
	 * Возвращает очередь из конфига: трек виден и готов играть, но сам не
	 * запускается — звук должен начинаться только по действию игрока.
	 */
	public void restore(List<MusicTrack> tracks, int at, boolean wave, double position) {
		if (tracks == null || tracks.isEmpty()) {
			return;
		}
		double from = Math.max(0, position);
		synchronized (this) {
			queue.clear();
			queue.addAll(tracks);
			index = Math.max(0, Math.min(at, queue.size() - 1));
			current = queue.get(index);
			endless = wave;
			currentAudio = null;
			pausedAt = from;
			pendingStart = from;
		}
		// звук всё равно не начинается без действия игрока: кнопка продолжит с места
		state = from > 0 ? State.PAUSED : State.IDLE;
	}

	/** Сохраняет очередь и режимы в конфиг, чтобы они пережили перезапуск. */
	public void saveState() {
		if (guest) {
			return;
		}
		DiscboxConfig config = DiscboxConfig.get();
		List<DiscboxConfig.SavedTrack> saved = new ArrayList<>();
		double position = positionSeconds();
		int at;
		boolean wave;
		synchronized (this) {
			for (MusicTrack track : queue) {
				saved.add(DiscboxConfig.SavedTrack.of(track));
			}
			at = index;
			wave = endless;
		}
		config.shuffle = shuffle;
		config.repeat = repeat.name().toLowerCase(Locale.ROOT);
		config.queue = saved;
		config.queueIndex = at;
		config.queueWave = wave;
		config.queuePosition = position;
		config.save();
	}

	private void playCurrent() {
		MusicTrack track;
		boolean grow;
		synchronized (this) {
			if (queue.isEmpty() || index < 0) {
				return;
			}
			track = queue.get(index);
			current = track;
			// новый трек — своё выравнивание громкости
			trackGain = 1f;
			grow = endless && index >= queue.size() - 2;
		}
		if (grow) {
			appendWave(null);
		}

		double from;
		byte[] ready;
		synchronized (this) {
			// после перезапуска игры трек продолжается с того же места
			from = pendingStart;
			pendingStart = 0;
			// заранее скачанный трек запускаем сразу — без паузы на загрузку
			if (sameTrack(prefetched, track)) {
				ready = prefetchedAudio;
				prefetched = null;
				prefetchedAudio = null;
			} else {
				ready = null;
			}
			// незавершённая предзагрузка уже неактуальна
			prefetching = null;
		}

		int token = ++request;
		MusicProvider provider = MusicProviders.byId(track.providerId());
		if (provider == null) {
			state = State.IDLE;
			status = I18n.get("discbox.status.noProvider", track.providerId());
			return;
		}

		if (ready != null) {
			startPlayback(track, ready, token, from);
			return;
		}

		state = State.LOADING;
		status = I18n.get("discbox.status.loading", track.displayLine());
		io.submit(() -> {
			try {
				byte[] audioBytes = loadBytes(track);
				if (token != request) {
					return;
				}
				startPlayback(track, audioBytes, token, from);
			} catch (Exception error) {
				if (token == request) {
					skipBroken(track, error);
				}
			}
		});
	}

	/**
	 * Байты трека: сначала диск-кэш, потом сеть. Скачанное кладём в кэш, чтобы
	 * повторное включение и предзагрузка после перезапуска шли без сети.
	 */
	public static byte[] loadBytes(MusicTrack track) {
		String key = track.providerId() + "-" + track.id();
		MusicProvider provider = MusicProviders.byId(track.providerId());
		if (provider == null) {
			throw new IllegalStateException("Сервис «" + track.providerId() + "» не подключён");
		}
		// у локальных файлов кэш не нужен: файл уже лежит на диске
		boolean cache = provider.cacheAudio();
		byte[] cached = cache ? AudioCache.get().get(key) : null;
		if (cached != null) {
			return cached;
		}
		byte[] bytes = provider.loadAudio(track).join();
		if (cache) {
			AudioCache.get().put(key, bytes);
		}
		return bytes;
	}

	/** Запускает уже полученные байты и сразу готовит следующий трек. */
	private void startPlayback(MusicTrack track, byte[] bytes, int token, double from) {
		synchronized (this) {
			if (token != request) {
				return;
			}
			currentAudio = bytes;
			pausedAt = from;
			state = State.PLAYING;
			status = "";
			failures = 0;
			crossfadedFrom = -1;
			shownTrack = null;
		}
		LOGGER.info("discbox: старт «{}» с {} с", track.title(), from);
		audio.play(bytes, from, () -> finishTrack(track), this::onAudioFailure);
		audio.setNormalization(trackGain);
		if (endless()) {
			sendFeedback("trackStarted", track, from);
		}
		normalizeVolume();
		prefetchNext();
		saveState();
	}

	/**
	 * Недоступный трек не останавливает музыку: переходим к следующему. После
	 * нескольких неудач подряд (обычно отвалилась сеть) всё же останавливаемся,
	 * чтобы не крутиться по очереди впустую.
	 */
	private void skipBroken(MusicTrack track, Throwable error) {
		int skipped;
		boolean canAdvance;
		synchronized (this) {
			skipped = ++failures;
			canAdvance = queue.size() > 1 || endless;
		}
		LOGGER.warn("discbox: трек пропущен ({}): {}", track.displayLine(), Errors.text(error));
		if (skipped > MAX_SKIPS || !canAdvance) {
			state = State.IDLE;
			status = Errors.message(error);
			return;
		}
		status = I18n.get("discbox.status.skipping", track.displayLine());
		next();
	}

	/** Один и тот же трек у разных источников: сравниваем сервис и id. */
	private static boolean sameTrack(MusicTrack first, MusicTrack second) {
		return first != null && second != null
				&& first.providerId().equals(second.providerId())
				&& first.id().equals(second.id());
	}

	/**
	 * Готовит следующий трек загодя: пока играет текущий, его байты уже качаются,
	 * поэтому между треками нет паузы на сеть. Держим не больше одного буфера.
	 */
	private void prefetchNext() {
		MusicTrack next;
		MusicProvider provider;
		synchronized (this) {
			if (queue.isEmpty() || index < 0) {
				return;
			}
			boolean last = index + 1 >= queue.size();
			QueueRules.Step step = QueueRules.advance(true, last, queue.size(), endless, repeat, shuffle);
			if (step != QueueRules.Step.PLAY) {
				return;
			}
			// shuffle выбирает случайный трек в advance(): заранее не угадаешь,
			// поэтому кроссфейд в перемешивании пропускаем
			if (shuffle) {
				return;
			}
			int nextIndex = QueueRules.nextIndex(index, queue.size(), shuffle);
			if (nextIndex < 0 || nextIndex >= queue.size() || nextIndex == index) {
				return;
			}
			next = queue.get(nextIndex);
			if (sameTrack(prefetched, next) || sameTrack(prefetching, next)) {
				return;
			}
			provider = MusicProviders.byId(next.providerId());
			if (provider == null) {
				return;
			}
			prefetching = next;
		}

		prefetchIo.submit(() -> {
			try {
				byte[] bytes = loadBytes(next);
				synchronized (PlayerController.this) {
					if (!sameTrack(prefetching, next)) {
						return; // трек уже сменился — результат не нужен
					}
					prefetched = next;
					prefetchedAudio = bytes;
				}
			} catch (Exception error) {
				// не страшно: следующий трек просто загрузится обычным путём
				LOGGER.debug("discbox: предзагрузка не удалась ({}): {}", next.displayLine(), error.toString());
			} finally {
				synchronized (PlayerController.this) {
					if (sameTrack(prefetching, next)) {
						prefetching = null;
					}
				}
			}
		});
	}

	/**
	 * Держит очередь волны в разумных пределах: иначе за долгую сессию она растёт
	 * бесконечно, а поиск дублей становится всё медленнее. Убираем только треки
	 * позади текущего, поэтому индексы впереди и воспроизведение не меняются.
	 */
	private synchronized void trimWindow() {
		index = WaveWindow.trim(queue, index, MAX_QUEUE, KEEP_BEFORE);
	}

	public void next() {
		if (guest) {
			return;
		}
		// сохранённая секунда относится только к восстановленному треку
		pendingStart = 0;
		// в волне ручной переход — это пропуск, на нём модель подбора учится
		if (endless()) {
			sendFeedback("skip", current(), positionSeconds());
		}
		advance(false);
	}

	/** Трек доиграл сам: без отзыва о пропуске, только переход дальше. */
	private void finishTrack(MusicTrack track) {
		LOGGER.info("discbox: трек «{}» доиграл", track == null ? "?" : track.title());
		// трек уже сменили кроссфейдом: чужой финиш не должен перескакивать дальше
		if (!sameTrack(track, current())) {
			return;
		}
		if (endless()) {
			sendFeedback("trackFinished", track, Math.max(0, track.durationMs()) / 1000.0);
		}
		advance(true);
	}

	/** Отправка отзыва сервису; ошибки сети не должны влиять на воспроизведение. */
	private static void sendFeedback(String event, MusicTrack track, double playedSeconds) {
		if (track == null) {
			return;
		}
		MusicProvider provider = MusicProviders.byId(track.providerId());
		if (provider == null) {
			return;
		}
		provider.feedback(event, track, playedSeconds).exceptionally(error -> {
			LOGGER.debug("discbox: отзыв {} не отправлен: {}", event, error.toString());
			return null;
		});
	}

	/**
	 * Переход к следующему треку.
	 *
	 * @param automatic трек доиграл сам; повтор одного трека срабатывает только
	 *                  здесь, иначе кнопка «следующий» не работала бы
	 */
	private void advance(boolean automatic) {
		QueueRules.Step step;
		synchronized (this) {
			if (queue.isEmpty()) {
				return;
			}
			boolean last = index + 1 >= queue.size();
			// правила перехода живут в QueueRules: их покрывают тесты
			step = QueueRules.advance(automatic, last, queue.size(), endless, repeat, shuffle);
			if (step == QueueRules.Step.PLAY) {
				index = QueueRules.nextIndex(index, queue.size(), shuffle);
			}
		}
		switch (step) {
			case NONE -> {
			}
			case RESTART -> replayCurrent();
			case STOP -> {
				audio.stop();
				pausedAt = 0;
				state = State.IDLE;
				status = "";
				saveState();
			}
			case PLAY -> playCurrent();
			case GROW -> growWave();
		}
	}

	/** Волна: догружаем порцию и продолжаем с первого нового трека. */
	private void growWave() {
		appendWave(added -> {
			if (added <= 0) {
				// новых треков сервис не дал: честно останавливаемся, а не начинаем
				// волну заново с уже сыгранного
				audio.stop();
				pausedAt = 0;
				state = State.IDLE;
				if (status.isEmpty()) {
					status = I18n.get("discbox.status.waveEnd");
				}
				saveState();
				return;
			}
			synchronized (PlayerController.this) {
				// первый из добавленных: окно подрезает начало очереди, поэтому
				// сравнивать размеры до и после нельзя — будет скачок в начало
				index = queue.size() - added;
			}
			playCurrent();
		});
	}

	/** Повтор одного трека: перезапускаем те же байты без загрузки. */
	private void replayCurrent() {
		MusicTrack track;
		byte[] bytes;
		synchronized (this) {
			track = current;
			bytes = currentAudio;
		}
		if (bytes == null) {
			playCurrent();
			return;
		}
		pausedAt = 0;
		state = State.PLAYING;
		audio.play(bytes, 0, () -> finishTrack(track), this::onAudioFailure);
		audio.setNormalization(trackGain);
	}


	public void previous() {
		if (guest) {
			return;
		}
		pendingStart = 0;
		synchronized (this) {
			if (queue.isEmpty()) {
				return;
			}
			index = QueueRules.previousIndex(index, queue.size(), shuffle);
		}
		playCurrent();
	}

	public void togglePause() {
		if (guest) {
			return;
		}
		switch (state) {
			case PLAYING -> {
				pausedAt = audio.positionSeconds();
				shownTrack = null;
				audio.stop();
				state = State.PAUSED;
				saveState();
			}
			case PAUSED -> resume();
			case IDLE, LOADING -> {
				if (current != null) {
					playCurrent();
				}
			}
		}
	}

	private void resume() {
		byte[] audioBytes = currentAudio;
		if (audioBytes == null) {
			if (current != null) {
				playCurrent();
			}
			return;
		}
		MusicTrack track = current;
		state = State.PLAYING;
		crossfadedFrom = -1;
		shownTrack = null;
		LOGGER.info("discbox: продолжение с {} с", pausedAt);
		// конец трека идёт тем же путём, что и обычно: повтор одного трека тоже работает
		audio.play(audioBytes, pausedAt, () -> finishTrack(track), this::onAudioFailure);
		audio.setNormalization(trackGain);
	}

	/** Перемотка внутри текущего трека. */
	public void seek(double seconds) {
		if (guest) {
			return;
		}
		// полоса в эти секунды показывает уходящий трек — берём ту же долю от настоящего
		MusicTrack tail = shownTrack;
		if (tail != null && System.currentTimeMillis() < shownUntil) {
			double tailDuration = Math.max(0.001, Math.max(0, tail.durationMs()) / 1000.0);
			seconds = seconds / tailDuration * durationSeconds();
		}
		shownTrack = null;
		double target = Math.max(0, Math.min(seconds, durationSeconds()));
		pausedAt = target;
		crossfadedFrom = -1;
		LOGGER.info("discbox: перемотка на {} с", target);
		byte[] audioBytes = currentAudio;
		if (state == State.PLAYING && audioBytes != null) {
			MusicTrack track = current;
			audio.play(audioBytes, target, () -> finishTrack(track), this::onAudioFailure);
			// перемотка запускает новую линию: выравнивание нужно вернуть
			audio.setNormalization(trackGain);
		}
	}

	/**
	 * Кроссфейд: за N секунд до конца следующий трек уже звучит, а прежний
	 * плавно уходит в тишину. Байты следующего берём из предзагрузки — иначе
	 * перекрытия не получится, и переход остался бы обычным.
	 */
	public void tick() {
		if (guest || state != State.PLAYING) {
			return;
		}
		float crossfade = DiscboxConfig.get().crossfadeSeconds;
		if (!CrossfadeTiming.enabled(crossfade) || repeat == Repeat.ONE) {
			return;
		}
		if (crossfadedFrom == index) {
			return;
		}
		// переход начинается за crossfade секунд до конца: новый трек звучит
		// вместе с затухающим хвостом текущего, а не сменяет его рывком
		if (!CrossfadeTiming.wantsNext(positionSeconds(), durationSeconds(), crossfade)) {
			return;
		}
		LOGGER.info("discbox: кроссфейд сработал: {} из {} с, индекс {}, очередь {}",
				positionSeconds(), durationSeconds(), index, queue.size());
		MusicTrack next;
		byte[] bytes;
		synchronized (this) {
			if (queue.isEmpty() || index < 0) {
				return;
			}
			boolean last = index + 1 >= queue.size();
			QueueRules.Step step = QueueRules.advance(true, last, queue.size(), endless, repeat, shuffle);
			if (step != QueueRules.Step.PLAY) {
				return;
			}
			// shuffle выбирает случайный трек в advance(): заранее не угадаешь,
			// поэтому кроссфейд в перемешивании пропускаем
			if (shuffle) {
				return;
			}
			int nextIndex = QueueRules.nextIndex(index, queue.size(), shuffle);
			if (nextIndex < 0 || nextIndex >= queue.size() || nextIndex == index) {
				return;
			}
			next = queue.get(nextIndex);
			if (!sameTrack(prefetched, next) || prefetchedAudio == null) {
				if (crossfadeWarned != index) {
					crossfadeWarned = index;
					LOGGER.info("discbox: кроссфейд не сработал — следующий трек не предзагружен (индекс {})", index);
				}
				// кроссфейд не успел подготовиться: подталкиваем предзагрузку,
				// чтобы следующий переход мог пройти без разрыва
				prefetchNext();
				return;
			}
			bytes = prefetchedAudio;
			// с этого трека кроссфейд уже ушёл: повторно с него не уходим
			crossfadedFrom = index;
			// уходящий трек ещё звучит: витрина держит его, пока не догорит хвост
			shownTrack = current;
			shownUntil = System.currentTimeMillis()
					+ (long) (Math.max(0, durationSeconds() - positionSeconds()) * 1000);
			prefetched = null;
			prefetchedAudio = null;
			index = nextIndex;
			current = next;
			currentAudio = bytes;
			pausedAt = 0;
			trackGain = 1f;
		}
		audio.play(bytes, 0, () -> finishTrack(next), this::onAudioFailure, crossfade);
		if (endless()) {
			sendFeedback("trackStarted", next, 0);
		}
		normalizeVolume();
		prefetchNext();
		saveState();
	}

	/** Полосы эквалайзера применяются сразу; в конфиг пишутся отдельно. */
	public void setEqualizer(float lowDb, float midDb, float highDb) {
		audio.setEqualizer(lowDb, midDb, highDb);
	}

	/** Сохраняет полосы: вызывается при отпускании ползунка и закрытии экрана. */
	public void saveEqualizer() {
		DiscboxConfig config = DiscboxConfig.get();
		Equalizer equalizer = audio.equalizer();
		config.eqLowDb = equalizer.low();
		config.eqMidDb = equalizer.mid();
		config.eqHighDb = equalizer.high();
		config.save();
	}

	public void stop() {
		if (guest) {
			return;
		}
		request++;
		audio.stop();
		state = State.IDLE;
		pausedAt = 0;
		pendingStart = 0;
		saveState();
	}

	// ---------------------------------------------------------------- волна

	private boolean hasTrack(MusicTrack track) {
		for (MusicTrack queued : queue) {
			if (queued.providerId().equals(track.providerId()) && queued.id().equals(track.id())) {
				return true;
			}
		}
		return false;
	}

	/**
	 * Догружает следующую порцию волны и вызывает {@code after} в потоке ввода-вывода.
	 * Без {@code after} работает как предзагрузка.
	 */
	private void appendWave(IntConsumer after) {
		MusicTrack last = current();
		if (last == null) {
			if (after != null) {
				after.accept(0);
			}
			return;
		}

		MusicProvider provider = MusicProviders.byId(last.providerId());
		if (provider == null) {
			if (after != null) {
				after.accept(0);
			}
			return;
		}

		List<MusicTrack> snapshot;
		synchronized (this) {
			if (appending) {
				// порция уже качается: выполним просьбу на ней, а не на пустом ответе
				pendingAppend = after;
				return;
			}
			appending = true;
			// продолжение берём от играющего трека, а не от конца очереди: пара
			// треков впереди ещё не звучала, и сервис продолжал бы с них
			snapshot = List.copyOf(queue.subList(0, Math.min(queue.size(), index + 1)));
		}

		if (status.isEmpty()) {
			status = I18n.get("discbox.status.appending");
		}

		io.submit(() -> {
			List<MusicTrack> more = List.of();
			String problem = "";
			// одна повторная попытка: короткий обрыв сети не должен обрывать волну
			for (int attempt = 1; attempt <= 2; attempt++) {
				try {
					List<MusicTrack> fetched = provider.moreWave(snapshot).join();
					if (fetched != null) {
						more = fetched;
					}
					problem = "";
					break;
				} catch (Exception error) {
					problem = Errors.text(error);
					LOGGER.warn("discbox: догрузка волны не удалась (попытка {}): {}", attempt, problem);
					if (attempt == 1) {
						sleepQuietly(400);
					}
				}
			}

			IntConsumer deferred;
			int added;
			synchronized (this) {
				appending = false;
				int before = queue.size();
				for (MusicTrack track : more) {
					if (track != null && !hasTrack(track)) {
						queue.add(track);
					}
				}
				added = queue.size() - before;
				trimWindow();
				deferred = pendingAppend;
				pendingAppend = null;
			}
			if (!problem.isEmpty()) {
				// причина видна в статусе, а не только в логе
				status = I18n.get("discbox.status.waveError", problem);
			} else if (status.equals(I18n.get("discbox.status.appending"))) {
				status = "";
			}
			if (after != null) {
				after.accept(added);
			}
			if (deferred != null) {
				deferred.accept(added);
			}
		});
	}

	/**
	 * Выравнивание громкости: пик трека измеряется в фоне, поэтому музыка
	 * начинает играть сразу, а громкость подтягивается коротким фейдом.
	 */
	private void normalizeVolume() {
		if (!DiscboxConfig.get().normalizeVolume) {
			return;
		}
		MusicTrack track;
		byte[] bytes;
		int token = request;
		synchronized (this) {
			track = current;
			bytes = currentAudio;
		}
		if (track == null || bytes == null) {
			return;
		}
		analysisIo.submit(() -> {
			float gain = Loudness.gainForPeak(Loudness.peak(bytes));
			// трек уже сменился — чужая громкость не нужна
			if (token == request) {
				// запоминаем: после перемотки и паузы усиление вернётся
				trackGain = gain;
				audio.setNormalization(gain);
			}
		});
	}

	/** Ожидание между попытками: прерывание не должно теряться. */
	private static void sleepQuietly(long millis) {
		try {
			Thread.sleep(millis);
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		}
	}

	private void onAudioFailure(Throwable error) {
		MusicTrack track = current();
		if (track != null) {
			skipBroken(track, error);
			return;
		}
		state = State.IDLE;
		status = Errors.text(error);
	}
}
