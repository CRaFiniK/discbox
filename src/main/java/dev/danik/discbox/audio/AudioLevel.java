package dev.danik.discbox.audio;

/**
 * Уровни полос для столбиков в карточке «сейчас играет».
 *
 * <p>Считаются из настоящего PCM, который уходит в звуковую карту: сигнал
 * делится тремя простыми фильтрами на четыре полосы (низ, нижняя и верхняя
 * середина, верх), для каждой берётся RMS блока. Поэтому столбики прыгают
 * в такт музыке, а не «дышат» синусом от громкости.</p>
 *
 * <p>Блоки приходят только пока звук играет, поэтому затухание считается по
 * времени от последнего блока: после паузы, стопа или в тишине столбики сами
 * опадают до нуля за {@link #FALL_SECONDS}.</p>
 *
 * <p>Пишет метрику аудиопоток, читает интерфейс — оба хода короткие и
 * синхронизированы, поэтому гонки за массивы тут не страшны.</p>
 */
public final class AudioLevel {
	public static final int BANDS = 4;
	/** За сколько секунд столбик падает от полной шкалы до нуля. */
	private static final float FALL_SECONDS = 0.45f;
	/** Частоты раздела полос, Гц: низ, середина-низ, середина-верх. */
	private static final double[] EDGES = {180, 700, 2600};
	/**
	 * Нижняя граница шкалы, дБ: всё тише неё — нуль. В логарифме полосы
	 * читаются ровнее, чем в линейном RMS: тихие куски не пропадают, громкие
	 * не липнут к потолку.
	 */
	private static final double FLOOR_DB = -54;

	/** Показанные уровни: поднимаются сразу, опадают по времени. */
	private final float[] shown = new float[BANDS];
	/** Состояние фильтров: по одному однополюсному ФНЧ на частоту раздела. */
	private final double[] lowpass = new double[EDGES.length];
	/** Суммы квадратов по полосам блока — поля, чтобы не мусорить в аудиопотоке. */
	private final double[] sums = new double[BANDS];
	/** Куда пишем цели блока, чтобы не создавать массив на каждый блок. */
	private final float[] targets = new float[BANDS];
	/** Когда метрику обновляли в последний раз (наносекунды). */
	private long at;

	/**
	 * Разбирает блок PCM, который уже прошёл громкость и эквалайзер.
	 *
	 * @param channels   число каналов в блоке
	 * @param sampleRate частота дискретизации
	 */
	public void analyze(short[] samples, int offset, int length, int channels, double sampleRate) {
		analyze(samples, offset, length, channels, sampleRate, System.nanoTime());
	}

	/** То же с явным временем: так затухание проверяется тестом без ожиданий. */
	void analyze(short[] samples, int offset, int length, int channels, double sampleRate, long nowNanos) {
		synchronized (this) {
			int frames = channels <= 0 ? 0 : length / channels;
			for (int band = 0; band < BANDS; band++) {
				targets[band] = 0f;
				sums[band] = 0;
			}
			if (frames > 0 && sampleRate > 0) {
				double rate = sampleRate;
				// коэффициенты однополюсных фильтров — по времени, а не по блокам
				double a0 = 1 - Math.exp(-2 * Math.PI * EDGES[0] / rate);
				double a1 = 1 - Math.exp(-2 * Math.PI * EDGES[1] / rate);
				double a2 = 1 - Math.exp(-2 * Math.PI * EDGES[2] / rate);
				double scale = 1.0 / 32768.0;
				for (int frame = 0; frame < frames; frame++) {
					int base = offset + frame * channels;
					double mono = 0;
					for (int channel = 0; channel < channels; channel++) {
						mono += samples[base + channel];
					}
					mono = mono * scale / channels;
					lowpass[0] += a0 * (mono - lowpass[0]);
					lowpass[1] += a1 * (mono - lowpass[1]);
					lowpass[2] += a2 * (mono - lowpass[2]);
					// полосы — разности фильтров: так один проход даёт четыре участка
					double low = lowpass[0];
					double lowMid = lowpass[1] - lowpass[0];
					double highMid = lowpass[2] - lowpass[1];
					double high = mono - lowpass[2];
					sums[0] += low * low;
					sums[1] += lowMid * lowMid;
					sums[2] += highMid * highMid;
					sums[3] += high * high;
				}
				for (int band = 0; band < BANDS; band++) {
					double rms = Math.sqrt(sums[band] / frames);
					// шкала в децибелах: -54 дБ — низ столбика, 0 дБ — полная высота
					double db = rms <= 0 ? FLOOR_DB : 20 * Math.log10(rms);
					targets[band] = (float) Math.max(0, Math.min(1, (db - FLOOR_DB) / -FLOOR_DB));
				}
			}
			update(nowNanos);
		}
	}

	/** Уровень полосы 0..1: уже с учётом затухания с последнего блока. */
	public float level(int band) {
		return level(band, System.nanoTime());
	}

	float level(int band, long nowNanos) {
		synchronized (this) {
			if (band < 0 || band >= BANDS) {
				return 0f;
			}
			return fallen(band, nowNanos);
		}
	}

	/** Новые цели блока: мгновенный подъём, спад — по прошедшему времени. */
	private void update(long nowNanos) {
		float elapsed = elapsedSeconds(nowNanos);
		at = nowNanos;
		for (int band = 0; band < BANDS; band++) {
			float decayed = Math.max(0f, shown[band] - elapsed / FALL_SECONDS);
			shown[band] = Math.max(decayed, targets[band]);
		}
	}

	/** Уровень с учётом времени после последнего блока, без изменения состояния. */
	private float fallen(int band, long nowNanos) {
		float elapsed = elapsedSeconds(nowNanos);
		return Math.max(0f, shown[band] - elapsed / FALL_SECONDS);
	}

	private float elapsedSeconds(long nowNanos) {
		if (at == 0 || nowNanos <= at) {
			return 0f;
		}
		return (float) ((nowNanos - at) / 1.0e9);
	}
}
