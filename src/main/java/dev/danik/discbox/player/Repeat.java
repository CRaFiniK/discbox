package dev.danik.discbox.player;

import java.util.Locale;

/** Что делать, когда треки в обычной очереди закончились. */
public enum Repeat {
	/** Остановиться на последнем. */
	OFF,
	/** Играть очередь по кругу (как было всегда). */
	ALL,
	/** Повторять текущий трек. */
	ONE;

	/** Разбор значения из конфига; неизвестное значение — повтор всех. */
	public static Repeat parse(String value) {
		if (value == null) {
			return ALL;
		}
		try {
			return valueOf(value.trim().toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException error) {
			return ALL;
		}
	}
}
