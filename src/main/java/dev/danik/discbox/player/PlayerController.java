package dev.danik.discbox.player;

import dev.danik.discbox.audio.AudioCache;
import dev.danik.discbox.audio.AudioEngine;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;
import dev.danik.discbox.util.WaveWindow;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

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

	private final List<MusicTrack> queue = new ArrayList<>();
	private int index = -1;
	private MusicTrack current;
	private byte[] currentAudio;
	private volatile State state = State.IDLE;
	private volatile String status = "";
	private volatile double pausedAt;
	private volatile int request;
	/** Волна: очередь пополняется сама. */
	private boolean endless;
	private boolean appending;
	private float lastAudible = 0.7f;
	/** Скачанный заранее следующий трек и тот, что качается прямо сейчас. */
	private MusicTrack prefetched;
	private byte[] prefetchedAudio;
	private MusicTrack prefetching;
	/** Неудачные загрузки подряд — чтобы не крутиться на битом списке. */
	private int failures;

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

	public double durationSeconds() {
		MusicTrack track = current();
		return track == null ? 0 : Math.max(0, track.durationMs()) / 1000.0;
	}

	public double positionSeconds() {
		return state == State.PLAYING ? audio.positionSeconds() : pausedAt;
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
		if (tracks == null || tracks.isEmpty()) {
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
		}
		playCurrent();
	}

	public void playNow(MusicTrack track) {
		playQueue(List.of(track), 0);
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
			grow = endless && index >= queue.size() - 2;
		}
		if (grow) {
			appendWave(null);
		}

		byte[] ready;
		synchronized (this) {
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
			status = "Сервис «" + track.providerId() + "» не подключён";
			return;
		}

		if (ready != null) {
			startPlayback(track, ready, token);
			return;
		}

		state = State.LOADING;
		status = "Загружаю: " + track.displayLine();
		io.submit(() -> {
			try {
				byte[] audioBytes = loadBytes(track);
				if (token != request) {
					return;
				}
				startPlayback(track, audioBytes, token);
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
	private static byte[] loadBytes(MusicTrack track) {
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
	private void startPlayback(MusicTrack track, byte[] bytes, int token) {
		synchronized (this) {
			if (token != request) {
				return;
			}
			currentAudio = bytes;
			pausedAt = 0;
			state = State.PLAYING;
			status = "";
			failures = 0;
		}
		audio.play(bytes, 0, () -> finishTrack(track), this::onAudioFailure);
		if (endless()) {
			sendFeedback("trackStarted", track, 0);
		}
		prefetchNext();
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
		status = "Пропускаю: " + track.displayLine();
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
			int nextIndex = index + 1;
			if (nextIndex >= queue.size()) {
				if (endless) {
					return; // волна ещё не догрузилась — предзагрузим со следующего трека
				}
				nextIndex = 0;
			}
			if (nextIndex == index) {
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
		// в волне ручной переход — это пропуск, на нём модель подбора учится
		if (endless()) {
			sendFeedback("skip", current(), positionSeconds());
		}
		advance();
	}

	/** Трек доиграл сам: без отзыва о пропуске, только переход дальше. */
	private void finishTrack(MusicTrack track) {
		if (endless()) {
			sendFeedback("trackFinished", track, Math.max(0, track.durationMs()) / 1000.0);
		}
		advance();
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

	private void advance() {
		boolean grow;
		synchronized (this) {
			if (queue.isEmpty()) {
				return;
			}
			grow = endless && index + 1 >= queue.size();
			if (!grow) {
				index = Math.floorMod(index + 1, queue.size());
			}
		}
		if (!grow) {
			playCurrent();
			return;
		}

		int known = queueSize();
		appendWave(() -> {
			synchronized (PlayerController.this) {
				index = queue.size() > known ? known : 0;
			}
			playCurrent();
		});
	}

	public void previous() {
		synchronized (this) {
			if (queue.isEmpty()) {
				return;
			}
			index = Math.floorMod(index - 1, queue.size());
		}
		playCurrent();
	}

	public void togglePause() {
		switch (state) {
			case PLAYING -> {
				pausedAt = audio.positionSeconds();
				audio.stop();
				state = State.PAUSED;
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
		state = State.PLAYING;
		audio.play(audioBytes, pausedAt, this::next, this::onAudioFailure);
	}

	/** Перемотка внутри текущего трека. */
	public void seek(double seconds) {
		double target = Math.max(0, Math.min(seconds, durationSeconds()));
		pausedAt = target;
		if (state == State.PLAYING && currentAudio != null) {
			audio.play(currentAudio, target, this::next, this::onAudioFailure);
		}
	}

	public void stop() {
		request++;
		audio.stop();
		state = State.IDLE;
		pausedAt = 0;
	}

	// ---------------------------------------------------------------- волна

	private synchronized int queueSize() {
		return queue.size();
	}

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
	private void appendWave(Runnable after) {
		MusicTrack last = current();
		if (last == null) {
			if (after != null) {
				after.run();
			}
			return;
		}

		MusicProvider provider = MusicProviders.byId(last.providerId());
		if (provider == null) {
			if (after != null) {
				after.run();
			}
			return;
		}

		List<MusicTrack> snapshot;
		synchronized (this) {
			if (appending) {
				if (after != null) {
					after.run();
				}
				return;
			}
			appending = true;
			snapshot = List.copyOf(queue);
		}

		if (status.isEmpty()) {
			status = "Догружаю волну…";
		}

		io.submit(() -> {
			List<MusicTrack> more = List.of();
			try {
				List<MusicTrack> fetched = provider.moreWave(snapshot).join();
				if (fetched != null) {
					more = fetched;
				}
			} catch (Exception ignored) {
				// сеть отвалилась — просто останемся на текущей очереди
			}

			synchronized (this) {
				appending = false;
				for (MusicTrack track : more) {
					if (track != null && !hasTrack(track)) {
						queue.add(track);
					}
				}
				trimWindow();
			}
			if (status.startsWith("Догружаю")) {
				status = "";
			}
			if (after != null) {
				after.run();
			}
		});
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
