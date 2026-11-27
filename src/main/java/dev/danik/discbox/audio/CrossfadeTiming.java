package dev.danik.discbox.audio;

/**
 * Момент перехода на следующий трек при кроссфейде.
 *
 * <p>Кроссфейд начинается за {@code crossfade} секунд до конца текущего трека:
 * старый успевает дозвучать до последнего кадра под плавное затухание, а новый
 * играет вместе с ним. Логика вынесена из плеера, чтобы тайминг проверялся
 * тестом, а не на слух.</p>
 */
public final class CrossfadeTiming {
	/** Меньше этого значения кроссфейд считается выключенным. */
	public static final float MIN_SECONDS = 0.05f;

	private CrossfadeTiming() {
	}

	public static boolean enabled(float crossfadeSeconds) {
		return crossfadeSeconds > MIN_SECONDS;
	}

	/** Пора ли запускать следующий трек поверх текущего. */
	public static boolean wantsNext(double positionSeconds, double durationSeconds, float crossfadeSeconds) {
		if (!enabled(crossfadeSeconds) || durationSeconds <= 0) {
			return false;
		}
		return durationSeconds - positionSeconds <= crossfadeSeconds;
	}

	/** С какой секунды текущего трека должен зазвучать следующий. */
	public static double nextStart(double durationSeconds, float crossfadeSeconds) {
		return Math.max(0, durationSeconds - Math.max(0, crossfadeSeconds));
	}
}
