package dev.danik.yandexmusic.audio;

import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.JavaLayerException;
import javazoom.jl.player.AudioDevice;
import javazoom.jl.player.advanced.AdvancedPlayer;

import javax.sound.sampled.AudioFormat;
import javax.sound.sampled.AudioSystem;
import javax.sound.sampled.DataLine;
import javax.sound.sampled.SourceDataLine;
import java.io.ByteArrayInputStream;

/**
 * Проигрывание MP3 в отдельном потоке: JLayer декодирует, JavaSound выводит
 * PCM на устройство. Перемотка — по номеру MP3-фрейма.
 */
public final class AudioEngine {
	/** MPEG-1 Layer III: 38.28125 фрейма в секунду. */
	private static final double MP3_FRAMES_PER_SECOND = 38.28125;

	private volatile float volume = 0.7f;
	private LineDevice device;
	private AdvancedPlayer player;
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

	/** Позиция воспроизведения в секундах. */
	public double positionSeconds() {
		LineDevice current = device;
		return current == null ? 0 : current.startSeconds() + current.playedFrames() / current.sampleRate();
	}

	/**
	 * Запускает трек с указанной секунды.
	 *
	 * @param onFinished вызывается, если трек доиграл сам (не был остановлен)
	 */
	public synchronized void play(byte[] audio, double startSeconds, Runnable onFinished) {
		shutdown();

		// Новая генерация делает старые потоки «чужими»: они не смогут ни
		// очистить поля нового трека, ни вызвать лишний переход к следующему.
		int currentGeneration = ++generation;
		double from = Math.max(0, startSeconds);
		LineDevice newDevice = new LineDevice(this, from);
		device = newDevice;

		Thread thread = new Thread(() -> {
			AdvancedPlayer created = null;
			try {
				created = new AdvancedPlayer(new ByteArrayInputStream(audio), newDevice);
				AdvancedPlayer owner = created;
				synchronized (AudioEngine.this) {
					player = owner;
				}
				int startFrame = (int) (from * MP3_FRAMES_PER_SECOND);
				owner.play(Integer.MAX_VALUE, startFrame);
			} catch (Throwable ignored) {
				// конец трека или устройство закрыли при остановке
			} finally {
				newDevice.close();
				boolean finished;
				synchronized (AudioEngine.this) {
					if (player == created) {
						player = null;
					}
					if (device == newDevice) {
						device = null;
					}
					finished = generation == currentGeneration;
				}
				if (finished && onFinished != null) {
					onFinished.run();
				}
			}
		}, "yandexmusic-audio");
		thread.setDaemon(true);
		thread.start();
	}

	/** Останавливает воспроизведение (трек не считается доигранным). */
	public synchronized void stop() {
		generation++;
		shutdown();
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
	}

	/** Вывод PCM на устройство с учётом громкости. */
	private static final class LineDevice implements AudioDevice {
		private final AudioEngine engine;
		private final double startSeconds;
		private SourceDataLine line;
		private float sampleRate = 44100f;
		private int channels = 2;
		private float gain;
		private long frames;

		LineDevice(AudioEngine engine, double startSeconds) {
			this.engine = engine;
			this.startSeconds = startSeconds;
			this.gain = engine.volume;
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

		@Override
		public boolean isOpen() {
			SourceDataLine current = line;
			return current != null && current.isOpen();
		}

		@Override
		public void open(Decoder decoder) throws JavaLayerException {
			if (decoder == null) {
				throw new JavaLayerException("декодер не передан");
			}

			int frequency = decoder.getOutputFrequency() > 0 ? decoder.getOutputFrequency() : 44100;
			int channelCount = Math.max(1, decoder.getOutputChannels());
			AudioFormat format = new AudioFormat(frequency, 16, channelCount, true, false);

			close();
			try {
				SourceDataLine opened = (SourceDataLine) AudioSystem.getLine(new DataLine.Info(SourceDataLine.class, format));
				opened.open(format, 1 << 16);
				opened.start();
				line = opened;
				sampleRate = frequency;
				channels = channelCount;
			} catch (Exception error) {
				throw new JavaLayerException("нет доступного аудиоустройства: " + error.getMessage(), error);
			}
		}

		@Override
		public void write(short[] samples, int offset, int length) {
			SourceDataLine current = line;
			if (current == null) {
				return;
			}

			float volume = gain;
			byte[] buffer = new byte[length * 2];
			for (int i = 0; i < length; i++) {
				int value = (int) (samples[offset + i] * volume);
				if (value > Short.MAX_VALUE) {
					value = Short.MAX_VALUE;
				} else if (value < Short.MIN_VALUE) {
					value = Short.MIN_VALUE;
				}
				buffer[i * 2] = (byte) value;
				buffer[i * 2 + 1] = (byte) (value >> 8);
			}
			current.write(buffer, 0, buffer.length);
			frames += length / channels;
		}

		@Override
		public void close() {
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
