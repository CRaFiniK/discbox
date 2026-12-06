package dev.danik.discbox.audio;

import dev.danik.discbox.util.Mp3;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.JavaLayerException;
import javazoom.jl.player.AudioDevice;
import javazoom.jl.player.advanced.AdvancedPlayer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.ByteArrayInputStream;
import java.util.function.Consumer;

/**
 * Проигрывание MP3 в отдельном потоке: JLayer декодирует, JavaSound выводит
 * PCM на устройство. Перемотка — по номеру MP3-фрейма.
 *
 * <p>Важная деталь JLayer: {@code AudioDevice.open(Decoder)} вызывается до
 * декодирования первого фрейма, когда частота и число каналов ещё нули.
 * Поэтому линию открываем лениво — на первой записи, когда формат уже известен.</p>
 *
 * <p>Громкость меняется не рывком, а коротким фейдом: в начале трека она
 * поднимается с нуля, на паузе и стопе плавно уходит в ноль. Так на границах
 * воспроизведения нет щелчков.</p>
 */
public final class AudioEngine {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Длительность фейда. */
	private static final int FADE_MS = 120;
	private static final float FADE_SECONDS = FADE_MS / 1000f;
	/** Номер аудиолинии: по логу видно, новая это дорожка или переоткрытие той же. */
	private static final java.util.concurrent.atomic.AtomicInteger LINES =
			new java.util.concurrent.atomic.AtomicInteger();

	private volatile float volume = 0.7f;
	/** Усиление выравнивания громкости текущего трека (1 — без правки). */
	private volatile float normalization = 1f;
	/** Эквалайзер общий на все дорожки: полосы у них одни и те же. */
	private final Equalizer equalizer = new Equalizer();
	/** Уровни полос для виджета: пишет аудиопоток, читает интерфейс. */
	private final AudioLevel meter = new AudioLevel();
	private LineDevice device;
	private AdvancedPlayer player;
	/** Дорожка, которая доигрывает хвост на кроссфейде в своей линии. */
	private LineDevice previousDevice;
	private int generation;

	public void setVolume(float volume) {
		float clamped = Math.max(0f, Math.min(1f, volume));
		this.volume = clamped;
		LineDevice current = device;
		if (current != null) {
			current.setGain(clamped);
		}
	}

	public float getVolume() {
		return volume;
	}

	/**
	 * Выравнивание громкости: усиление подтягивается тем же коротким фейдом,
	 * что и обычная громкость, поэтому трек не «прыгает».
	 */
	public void setNormalization(float gain) {
		float clamped = Math.max(0.05f, Math.min(2f, gain));
		normalization = clamped;
		LineDevice current = device;
		if (current != null) {
			current.setNormalization(clamped);
		}
	}

	public float getNormalization() {
		return normalization;
	}

	/** Полосы эквалайзера: следующая запись PCM пойдёт уже через фильтры. */
	public Equalizer equalizer() {
		return equalizer;
	}

	/** Уровни полос для столбиков в карточке: настоящая амплитуда выводимого звука. */
	public AudioLevel meter() {
		return meter;
	}

	public void setEqualizer(float lowDb, float midDb, float highDb) {
		equalizer.set(lowDb, midDb, highDb);
	}

	/** Позиция воспроизведения в секундах. */
	public double positionSeconds() {
		LineDevice current = device;
		return current == null ? 0 : current.startSeconds() + current.playedFrames() / current.sampleRate();
	}

	/**
	 * Запускает трек с указанной секунды.
	 *
	 * @param onFinished вызывается, если трек доиграл сам (не был остановлен)
	 * @param onError    вызывается, если воспроизведение не удалось начать
	 */
	public synchronized void play(byte[] audio, double startSeconds, Runnable onFinished, Consumer<Throwable> onError) {
		play(audio, startSeconds, onFinished, onError, 0f);
	}

	/**
	 * Запускает трек с указанной секунды.
	 *
	 * @param crossfadeSeconds сколько секунд прежний трек ещё звучит вместе с новым
	 */
	public synchronized void play(byte[] audio, double startSeconds, Runnable onFinished,
			Consumer<Throwable> onError, float crossfadeSeconds) {
		LineDevice fading = device;
		if (crossfadeSeconds > 0.05f && fading != null) {
			// у прежней дорожки своя линия: она дозвучивает остаток трека и
			// уходит в тишину за весь кроссфейд, а новая поднимается на своей —
			// переход без обрыва. Хвост прошлого перехода уже не нужен.
			LineDevice tail = previousDevice;
			fading.fadeOut(crossfadeSeconds);
			previousDevice = fading;
			if (tail != null && tail != fading) {
				tail.close();
			}
		} else {
			shutdown();
		}

		// Новая генерация делает старые потоки «чужими»: они не смогут ни
		// очистить поля нового трека, ни вызвать лишний переход к следующему.
		int currentGeneration = ++generation;
		double from = Math.max(0, startSeconds);
		float fadeInSeconds = Math.max(FADE_SECONDS, crossfadeSeconds);
		LOGGER.info("discbox-audio: пуск с {} с, кроссфейд {} с, поколение {}",
				String.format(java.util.Locale.ROOT, "%.2f", from), crossfadeSeconds, currentGeneration);
		// новый трек — новое выравнивание: старое к нему не относится
		normalization = 1f;
		// новый трек поднимается всю длительность кроссфейда — так оба трека
		// звучат одновременно, а не «новый сразу поверх затухающего»
		LineDevice newDevice = new LineDevice(this, from, fadeInSeconds);
		device = newDevice;

		Thread thread = new Thread(() -> {
			AdvancedPlayer created = null;
			Throwable failure = null;
			try {
				created = new AdvancedPlayer(new ByteArrayInputStream(audio), newDevice);
				AdvancedPlayer owner = created;
				synchronized (AudioEngine.this) {
					player = owner;
				}
				// Внимание: у AdvancedPlayer это play(startFrame, endFrame):
				// сначала пропускаются фреймы до startFrame, затем играем до endFrame.
				int startFrame = Mp3.frameForSeconds(audio, from);
				owner.play(startFrame, Integer.MAX_VALUE);
			} catch (Throwable error) {
				failure = error;
			} finally {
				newDevice.close();
				boolean finished;
				boolean ownsPlayback;
				synchronized (AudioEngine.this) {
					if (player == created) {
						player = null;
					}
					if (device == newDevice) {
						device = null;
					}
					ownsPlayback = generation == currentGeneration;
					finished = ownsPlayback && failure == null;
				}

				if (ownsPlayback) {
					if (failure != null) {
						LOGGER.error("Не удалось воспроизвести трек", failure);
						if (onError != null) {
							onError.accept(failure);
						}
					} else if (finished && onFinished != null) {
						onFinished.run();
					}
				}
			}
		}, "discbox-audio");
		thread.setDaemon(true);
		thread.start();
	}

	/**
	 * Останавливает воспроизведение (трек не считается доигранным): громкость
	 * уходит в ноль, и только потом линия закрывается — так стоп не щёлкает.
	 */
	public synchronized void stop() {
		int expected = ++generation;
		// хвост кроссфейда тоже должен замолчать сразу
		LineDevice fading = previousDevice;
		if (fading != null) {
			fading.fadeOut(0.05f);
		}
		LineDevice current = device;
		if (current == null) {
			shutdown();
			return;
		}
		current.fadeOut();
		Thread closer = new Thread(() -> {
			try {
				Thread.sleep(FADE_MS + 40L);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			}
			synchronized (AudioEngine.this) {
				if (generation == expected) {
					shutdown();
				}
			}
		}, "discbox-fade");
		closer.setDaemon(true);
		closer.start();
	}

	private void shutdown() {
		AdvancedPlayer currentPlayer = player;
		player = null;
		if (currentPlayer != null) {
			try {
				currentPlayer.stop();
			} catch (Throwable ignored) {
			}
			try {
				currentPlayer.close();
			} catch (Throwable ignored) {
			}
		}

		LineDevice currentDevice = device;
		device = null;
		if (currentDevice != null) {
			currentDevice.close();
		}
		LineDevice fading = previousDevice;
		previousDevice = null;
		if (fading != null) {
			fading.close();
		}
	}

	/** Вывод PCM на устройство с учётом громкости и фейда. */
	private static final class LineDevice implements AudioDevice {
		private final AudioEngine engine;
		private final double startSeconds;
		private Decoder decoder;
		private SourceDataLine line;
		private volatile float sampleRate = 44100f;
		private int channels = 2;
		/** Целевая громкость. */
		private volatile float gain;
		/** Множитель выравнивания громкости трека. */
		private volatile float normalization = 1f;
		/** Текущая громкость: меняется по времени, а не по шагам в долях шкалы. */
		private final Fade fade = new Fade(0f);
		/** Сколько длится подъём в начале трека: на кроссфейде — весь кроссфейд. */
		private final float fadeInSeconds;
		/** Первый блок обработан: стартовый подъём уже запущен. */
		private boolean started;
		private long frames;
		/** Линия закрыта (стоп или конец хвоста): писать больше некуда. */
		private volatile boolean closed;
		/** Идёт намеренный уход в тишину: только тогда закрываем линию по нулю. */
		private volatile boolean fadingOut;
		private Equalizer.Stage equalizerStage;
		/** Номер этой линии в логе. */
		private final int lineId = LINES.incrementAndGet();

		LineDevice(AudioEngine engine, double startSeconds, float fadeInSeconds) {
			this.engine = engine;
			this.startSeconds = startSeconds;
			this.gain = engine.volume;
			this.fadeInSeconds = Math.max(FADE_SECONDS, fadeInSeconds);
		}

		double startSeconds() {
			return startSeconds;
		}

		double playedFrames() {
			return frames;
		}

		double sampleRate() {
			return sampleRate <= 0 ? 44100 : sampleRate;
		}

		void setGain(float gain) {
			this.gain = gain;
		}

		void setNormalization(float value) {
			this.normalization = value;
		}

		void fadeOut() {
			fadeOut(FADE_SECONDS);
		}

		/** Плавный уход в тишину за указанное время (влезает в кроссфейд целиком). */
		void fadeOut(float seconds) {
			this.fadingOut = true;
			this.gain = 0f;
			this.fade.retarget(0f, Math.max(0.05f, seconds));
			this.started = true;
		}

		@Override
		public boolean isOpen() {
			SourceDataLine current = line;
			return current != null && current.isOpen();
		}

		/**
		 * Формат на этом этапе ещё неизвестен (декодер не видел ни одного фрейма),
		 * поэтому только запоминаем декодер и открываем линию позже.
		 */
		@Override
		public void open(Decoder decoder) {
			this.decoder = decoder;
			this.gain = engine.volume;
		}

		private void ensureLine() throws JavaLayerException {
			SourceDataLine current = line;
			if (current != null && current.isOpen()) {
				return;
			}

			int frequency = decoder != null && decoder.getOutputFrequency() > 0 ? decoder.getOutputFrequency() : 44100;
			int channelCount = decoder != null && decoder.getOutputChannels() > 0 ? decoder.getOutputChannels() : 2;
			AudioFormat format = new AudioFormat(frequency, 16, channelCount, true, false);

			try {
				SourceDataLine opened = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format));
				opened.open(format, 1 << 16);
				opened.start();
				line = opened;
				sampleRate = frequency;
				channels = channelCount;
				LOGGER.info("Аудиовыход #{} открыт: {} Гц, {} канал(а)", lineId, frequency, channelCount);
			} catch (Exception error) {
				throw new JavaLayerException("нет доступного аудиоустройства: " + error.getMessage(), error);
			}
		}

		@Override
		public void write(short[] samples, int offset, int length) throws JavaLayerException {
			if (closed) {
				return;
			}
			ensureLine();

			SourceDataLine current = line;
			if (current == null) {
				return;
			}

			// метрика снимается до регулятора громкости и выравнивания: столбики
			// показывают саму музыку и не зависят от положения ползунка
			engine.meter.analyze(samples, offset, length, channels, sampleRate());


			// громкость меняем по времени: кривая проходит путь до цели за
			// заданные секунды независимо от того, тихий трек или громкий
			// выравнивание умножает громкость, но не выводит её за полную шкалу
			float target = Math.min(1f, gain * normalization);
			if (!started) {
				started = true;
				fade.retarget(target, fadeInSeconds);
			} else if (Math.abs(target - fade.target()) > 0.0005f) {
				// на кроссфейде новый трек ещё поднимается: смена выравнивания не
				// должна обрывать подъём на первой же стомиллисекундной ступени
				fade.retarget(target, Math.max(FADE_SECONDS, fade.remainingSeconds()));
			}
			float currentGain = fade.advance(length / (double) Math.max(1, channels), sampleRate());
			// дорожка уже в тишине (стоп или хвост кроссфейда): закрываем линию,
			// иначе она держала бы устройство до конца трека. Нулевую громкость
			// (mute) сюда не пускаем: молчащий трек должен доиграть свой срок
			if (fadingOut && fade.finished()) {
				close();
				return;
			}

			// сначала громкость, потом эквалайзер: иначе подъём полос клипповал бы
			// о полную шкалу ещё до регулятора громкости
			if (currentGain < 1f) {
				for (int i = 0; i < length; i++) {
					samples[offset + i] = (short) (samples[offset + i] * currentGain);
				}
			}
			Equalizer equalizer = engine.equalizer;
			if (equalizerStage == null || equalizerStage.version() != equalizer.version()) {
				equalizerStage = equalizer.stage((int) sampleRate(), channels);
			}
			equalizerStage.process(samples, offset, length);

			byte[] buffer = new byte[length * 2];
			for (int i = 0; i < length; i++) {
				int value = samples[offset + i];
				if (value > Short.MAX_VALUE) {
					value = Short.MAX_VALUE;
				} else if (value < Short.MIN_VALUE) {
					value = Short.MIN_VALUE;
				}
				buffer[i * 2] = (byte) value;
				buffer[i * 2 + 1] = (byte) (value >> 8);
			}
			current.write(buffer, 0, buffer.length);
			frames += length / Math.max(1, channels);
		}

		@Override
		public void close() {
			closed = true;
			SourceDataLine current = line;
			line = null;
			if (current != null) {
				try {
					current.stop();
				} catch (Throwable ignored) {
				}
				current.close();
			}
		}

		@Override
		public void flush() {
			SourceDataLine current = line;
			if (current != null) {
				current.flush();
			}
		}

		@Override
		public int getPosition() {
			return (int) (playedFrames() * 1000 / sampleRate());
		}
	}
}
