package dev.danik.discbox.audio;

/**
 * Плавное изменение громкости по времени.
 *
 * <p>Раньше шаг считался в долях полной шкалы (прибавка за блок), поэтому
 * длительность затухания зависела от текущей громкости: тихий трек уходил в
 * тишину за десятую долю секунды вместо всего кроссфейда и звучал обрывом.
 * Здесь кривая задаётся временем: за {@code seconds} значение проходит от
 * стартового до целевого независимо от того, насколько они малы.</p>
 */
public final class Fade {
	/** Откуда началось текущее изменение. */
	private float from;
	/** Куда идём. */
	private float to;
	/** Сколько секунд длится изменение. */
	private float seconds;
	/** Сколько уже прошло. */
	private double elapsed;
	/** Текущее значение. */
	private float value;

	public Fade(float value) {
		this.value = value;
		this.from = value;
		this.to = value;
	}

	public float value() {
		return value;
	}

	public float target() {
		return to;
	}

	/** Значение уже дошло до целевого. */
	public boolean finished() {
		return value == to;
	}

	/** Сколько секунд осталось до цели. */
	public float remainingSeconds() {
		if (finished()) {
			return 0f;
		}
		return (float) Math.max(0, seconds - elapsed);
	}

	/**
	 * Новое целевое значение: кривая начинается с текущего значения, без скачка.
	 *
	 * @param target  куда идти
	 * @param seconds за сколько секунд (не меньше миллисекунды)
	 */
	public void retarget(float target, float seconds) {
		if (target == to && !finished()) {
			return; // уже идём туда — не сбрасываем прогресс
		}
		from = value;
		to = target;
		this.seconds = Math.max(0.001f, seconds);
		elapsed = 0;
	}

	/**
	 * Сдвигает кривую на прошедшие кадры и возвращает громкость для этого блока.
	 *
	 * @param frames     кадров в блоке (сэмплов на канал)
	 * @param sampleRate частота дискретизации
	 */
	public float advance(double frames, double sampleRate) {
		if (finished()) {
			return value;
		}
		double rate = sampleRate > 0 ? sampleRate : 44100;
		elapsed += frames / rate;
		float progress = (float) Math.min(1.0, elapsed / seconds);
		value = from + (to - from) * progress;
		if (progress >= 1f) {
			value = to;
		}
		return value;
	}
}
