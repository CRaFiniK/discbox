package dev.danik.discbox.audio;

import javazoom.jl.decoder.Bitstream;
import javazoom.jl.decoder.Decoder;
import javazoom.jl.decoder.Header;
import javazoom.jl.decoder.SampleBuffer;

import java.io.ByteArrayInputStream;

/**
 * Выравнивание громкости между треками: измеряем пик и подбираем усиление.
 *
 * <p>Разный мастеринг слышно сразу: тихий трек после громкого почти не слышен.
 * Пик измеряется один раз на трек и заметно быстрее реального времени, а
 * усиление ограничено сверху — иначе шум на тихой записи выкручивался бы до
 * клиппинга.</p>
 */
public final class Loudness {
	/** Пик, к которому приводим трек: чуть ниже полной шкалы. */
	public static final float TARGET_PEAK = 0.89f;
	/** Предел усиления для тихих треков: больше — уже слышно шум и клиппинг. */
	public static final float MAX_GAIN = 1.6f;
	/** Ниже этого пика считаем, что измерить не удалось. */
	private static final float SILENCE = 0.01f;

	private Loudness() {
	}

	/** Усиление к целевому пику; для тишины и ошибок измерения — 1 (без правки). */
	public static float gainForPeak(float peak) {
		if (!(peak > SILENCE)) {
			return 1f;
		}
		return Math.min(MAX_GAIN, TARGET_PEAK / peak);
	}

	/** Пик трека в долях полной шкалы (0..1); 0 — измерить не удалось. */
	public static float peak(byte[] audio) {
		if (audio == null || audio.length == 0) {
			return 0f;
		}
		float peak = 0f;
		Bitstream bitstream = null;
		try {
			bitstream = new Bitstream(new ByteArrayInputStream(audio));
			Decoder decoder = new Decoder();
			Header frame;
			while ((frame = bitstream.readFrame()) != null) {
				SampleBuffer samples = (SampleBuffer) decoder.decodeFrame(frame, bitstream);
				if (samples != null) {
					short[] buffer = samples.getBuffer();
					int length = samples.getBufferLength();
					for (int i = 0; i < length; i++) {
						float value = Math.abs(buffer[i]) / 32768f;
						if (value > peak) {
							peak = value;
						}
					}
				}
				bitstream.closeFrame();
			}
		} catch (Throwable error) {
			// битый файл: играем как есть, без выравнивания
			return peak;
		} finally {
			if (bitstream != null) {
				try {
					bitstream.close();
				} catch (Throwable ignored) {
					// закрытие битого потока не должно ломать воспроизведение
				}
			}
		}
		return peak;
	}
}
