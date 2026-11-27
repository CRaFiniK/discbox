package dev.danik.discbox.player;

import java.util.Random;

/**
 * Правила порядка очереди без звука: что играть после текущего трека, в каком
 * порядке ходить по списку и как выбрать «другой» трек при перемешивании.
 *
 * <p>Вынесено из {@link PlayerController}: здесь нет ни OpenAL, ни сети, поэтому
 * переходы (повтор, конец очереди, догрузка волны) проверяются обычными тестами —
 * именно в этой логике раньше жили ошибки с повторами.</p>
 */
public final class QueueRules {
	/** Что делать после текущего трека. */
	public enum Step {
		/** Очередь пуста. */
		NONE,
		/** Играть трек по новому индексу. */
		PLAY,
		/** Тот же трек заново (повтор одного). */
		RESTART,
		/** Догрузить волну и продолжить с первого нового. */
		GROW,
		/** Остановиться: очередь кончилась, повтор выключен. */
		STOP
	}

	private static final Random RANDOM = new Random();

	private QueueRules() {
	}

	/**
	 * Решение о переходе дальше.
	 *
	 * @param automatic трек доиграл сам: повтор одного срабатывает только здесь
	 * @param last      текущий трек последний в очереди
	 * @param size      сколько всего треков
	 * @param endless   волна: очередь пополняется у сервиса
	 */
	public static Step advance(boolean automatic, boolean last, int size, boolean endless,
			Repeat repeat, boolean shuffle) {
		if (size <= 0) {
			return Step.NONE;
		}
		boolean restart = automatic && repeat == Repeat.ONE;
		if (restart) {
			return Step.RESTART;
		}
		if (endless && last) {
			return Step.GROW;
		}
		// при перемешивании порядок случайный: «конец списка» ничего не значит,
		// поэтому останавливаемся только в обычном порядке и не на одном треке
		if (repeat == Repeat.OFF && last && (size == 1 || !shuffle)) {
			return Step.STOP;
		}
		return Step.PLAY;
	}

	/** Следующий индекс: по кругу или случайный другой при перемешивании. */
	public static int nextIndex(int index, int size, boolean shuffle) {
		if (size <= 1) {
			return 0;
		}
		return shuffle ? otherIndex(index, size) : Math.floorMod(index + 1, size);
	}

	/** Предыдущий индекс по тем же правилам. */
	public static int previousIndex(int index, int size, boolean shuffle) {
		if (size <= 1) {
			return 0;
		}
		return shuffle ? otherIndex(index, size) : Math.floorMod(index - 1, size);
	}

	/** Случайный индекс, отличный от текущего. */
	public static int otherIndex(int index, int size, Random random) {
		if (size <= 1) {
			return 0;
		}
		// сдвиг на 1..size-1 от текущего: индекс гарантированно другой
		return (index + 1 + Math.floorMod(random.nextInt(size - 1), size - 1)) % size;
	}

	private static int otherIndex(int index, int size) {
		return otherIndex(index, size, RANDOM);
	}
}
