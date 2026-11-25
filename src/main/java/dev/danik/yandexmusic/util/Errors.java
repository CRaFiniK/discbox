package dev.danik.yandexmusic.util;

import java.util.concurrent.CompletionException;

/** Достаёт читаемый текст из вложенных ошибок CompletableFuture. */
public final class Errors {
	private Errors() {
	}

	public static String message(Throwable error) {
		Throwable cause = unwrap(error);
		String text = cause.getMessage();
		if (text == null || text.isBlank()) {
			text = cause.getClass().getSimpleName();
		}
		return "Ошибка: " + text;
	}

	public static Throwable unwrap(Throwable error) {
		Throwable cause = error;
		while ((cause instanceof CompletionException || cause instanceof java.util.concurrent.ExecutionException)
				&& cause.getCause() != null) {
			cause = cause.getCause();
		}
		return cause;
	}
}
