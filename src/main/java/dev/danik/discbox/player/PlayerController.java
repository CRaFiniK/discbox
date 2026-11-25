package dev.danik.discbox.player;

import dev.danik.discbox.audio.AudioEngine;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;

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
		}
		playCurrent();
	}

	public void playNow(MusicTrack track) {
		playQueue(List.of(track), 0);
	}

	private void playCurrent() {
		MusicTrack track;
		boolean prefetch;
		synchronized (this) {
			if (queue.isEmpty() || index < 0) {
				return;
			}
			track = queue.get(index);
			current = track;
			prefetch = endless && index >= queue.size() - 2;
		}
		if (prefetch) {
			appendWave(null);
		}

		int token = ++request;
		state = State.LOADING;
		status = "Загружаю: " + track.displayLine();

		MusicProvider provider = MusicProviders.byId(track.providerId());
		if (provider == null) {
			state = State.IDLE;
			status = "Сервис «" + track.providerId() + "» не подключён";
			return;
		}

		io.submit(() -> {
			try {
				byte[] audioBytes = provider.loadAudio(track).join();
				if (token != request) {
					return;
				}
				currentAudio = audioBytes;
				pausedAt = 0;
				state = State.PLAYING;
				status = "";
				audio.play(audioBytes, 0, this::next, this::onAudioFailure);
			} catch (Exception error) {
				if (token != request) {
					return;
				}
				state = State.IDLE;
				status = Errors.message(error);
			}
		});
	}

	public void next() {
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
		state = State.IDLE;
		status = Errors.text(error);
	}
}
