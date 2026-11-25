package dev.danik.discbox.util;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Достаёт читаемый текст из вложенных ошибок CompletableFuture. */
public final class Errors {
	private Errors() {
	}

	/** «Ошибка: …» для статусной строки. */
	public static String message(Throwable error) {
		return "Ошибка: " + text(error);
	}

	/** Текст причины без префикса. */
	public static String text(Throwable error) {
		Throwable cause = unwrap(error);
		String message = cause.getMessage();
		if (message == null || message.isBlank()) {
			message = cause.getClass().getSimpleName();
		}
		return message;
	}

	public static Throwable unwrap(Throwable error) {
		Throwable cause = error;
		while ((cause instanceof CompletionException || cause instanceof ExecutionException)
				&& cause.getCause() != null) {
			cause = cause.getCause();
		}
		return cause;
	}
}
