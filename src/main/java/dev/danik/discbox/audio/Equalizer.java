package dev.danik.discbox.audio;

/**
 * Трёхполосный эквалайзер поверх PCM: 120 Гц, 1 кГц и 6 кГц, ±12 дБ.
 *
 * <p>Каждая полоса — пиковый фильтр (RBJ cookbook) со своим состоянием на канал:
 * без фильтров «эквалайзер» оставался бы просто значком. При 0 дБ фильтры не
 * считают вовсе, поэтому по умолчанию звук идёт ровно как в файле.</p>
 */
public final class Equalizer {
	public static final float MAX_DB = 12f;
	private static final int BANDS = 3;
	private static final double[] FREQUENCY = {120, 1000, 6000};
	/** Добротность полосы: 0.7 — соседние полосы заметно не перекрываются. */
	private static final double Q = 0.7;

	private final float[] bands = new float[BANDS];
	/** Меняется при каждой правке: по нему линия пересобирает фильтры. */
	private volatile int version;

	/** Полосы в дБ: низ, середина, верх. */
	public void set(float lowDb, float midDb, float highDb) {
		float low = clamp(lowDb);
		float mid = clamp(midDb);
		float high = clamp(highDb);
		if (low == bands[0] && mid == bands[1] && high == bands[2]) {
			return;
		}
		bands[0] = low;
		bands[1] = mid;
		bands[2] = high;
		version++;
	}

	public float low() {
		return bands[0];
	}

	public float mid() {
		return bands[1];
	}

	public float high() {
		return bands[2];
	}

	public int version() {
		return version;
	}

	/** Все полосы в нуле: обработку можно пропустить целиком. */
	public boolean flat() {
		return bands[0] == 0f && bands[1] == 0f && bands[2] == 0f;
	}

	/** Фильтры под конкретный формат вывода (частота и число каналов). */
	public Stage stage(int sampleRate, int channels) {
		return new Stage(sampleRate, Math.max(1, channels), bands, version);
	}

	private static float clamp(float db) {
		return Math.max(-MAX_DB, Math.min(MAX_DB, db));
	}

	/** Фильтры, привязанные к формату: своё состояние на каждый канал. */
	public static final class Stage {
		private final Biquad[][] filters;
		private final int channels;
		private final boolean flat;
		private final int version;

		private Stage(int sampleRate, int channels, float[] bands, int version) {
			this.channels = channels;
			this.version = version;
			this.flat = bands[0] == 0f && bands[1] == 0f && bands[2] == 0f;
			this.filters = new Biquad[BANDS][channels];
			if (flat) {
				return;
			}
			for (int band = 0; band < BANDS; band++) {
				for (int channel = 0; channel < channels; channel++) {
					filters[band][channel] = Biquad.peaking(sampleRate, FREQUENCY[band], Q, bands[band]);
				}
			}
		}

		public int version() {
			return version;
		}

		public boolean flat() {
			return flat;
		}

		/** Обрабатывает блок interleaved PCM на месте. */
		public void process(short[] samples, int offset, int length) {
			if (flat) {
				return;
			}
			for (int i = 0; i < length; i++) {
				int channel = i % channels;
				double value = samples[offset + i];
				for (int band = 0; band < BANDS; band++) {
					value = filters[band][channel].apply(value);
				}
				int out = (int) Math.round(value);
				if (out > Short.MAX_VALUE) {
					out = Short.MAX_VALUE;
				} else if (out < Short.MIN_VALUE) {
					out = Short.MIN_VALUE;
				}
				samples[offset + i] = (short) out;
			}
		}
	}

	/** Пиковый фильтр второго порядка (transposed direct form II). */
	static final class Biquad {
		private final double b0;
		private final double b1;
		private final double b2;
		private final double a1;
		private final double a2;
		private double z1;
		private double z2;

		private Biquad(double b0, double b1, double b2, double a0, double a1, double a2) {
			this.b0 = b0 / a0;
			this.b1 = b1 / a0;
			this.b2 = b2 / a0;
			this.a1 = a1 / a0;
			this.a2 = a2 / a0;
		}

		static Biquad peaking(int sampleRate, double frequency, double q, float gainDb) {
			double a = Math.pow(10, gainDb / 40.0);
			double w0 = 2 * Math.PI * frequency / Math.max(1, sampleRate);
			double alpha = Math.sin(w0) / (2 * q);
			double cos = Math.cos(w0);
			return new Biquad(1 + alpha * a, -2 * cos, 1 - alpha * a,
					1 + alpha / a, -2 * cos, 1 - alpha / a);
		}

		double apply(double x) {
			double y = b0 * x + z1;
			z1 = b1 * x - a1 * y + z2;
			z2 = b2 * x - a2 * y;
			return y;
		}
	}
}
