package dev.danik.discbox.player;

import dev.danik.discbox.audio.AudioEngine;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.Errors;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Очередь воспроизведения и состояние плеера. */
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

	public double durationSeconds() {
		MusicTrack track = current();
		return track == null ? 0 : Math.max(0, track.durationMs()) / 1000.0;
	}

	public double positionSeconds() {
		return state == State.PLAYING ? audio.positionSeconds() : pausedAt;
	}

	public void setVolume(float volume) {
		audio.setVolume(volume);
	}

	public float volume() {
		return audio.getVolume();
	}

	// ---------------------------------------------------------------- управление

	/** Ставит список треков в очередь и сразу включает нужный. */
	public void playQueue(List<MusicTrack> tracks, int startIndex) {
		if (tracks == null || tracks.isEmpty()) {
			return;
		}
		synchronized (this) {
			queue.clear();
			queue.addAll(tracks);
			index = Math.floorMod(startIndex, queue.size());
		}
		playCurrent();
	}

	public void playNow(MusicTrack track) {
		playQueue(List.of(track), 0);
	}

	private void playCurrent() {
		MusicTrack track;
		synchronized (this) {
			if (queue.isEmpty() || index < 0) {
				return;
			}
			track = queue.get(index);
			current = track;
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
		synchronized (this) {
			if (queue.isEmpty()) {
				return;
			}
			index = Math.floorMod(index + 1, queue.size());
		}
		playCurrent();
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

	private void onAudioFailure(Throwable error) {
		state = State.IDLE;
		status = Errors.text(error);
	}
}
