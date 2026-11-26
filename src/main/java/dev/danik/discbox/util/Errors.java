package dev.danik.discbox.util;

import net.minecraft.client.resources.language.I18n;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/** Достаёт читаемый текст из вложенных ошибок CompletableFuture. */
public final class Errors {
	private Errors() {
	}

	/** «Ошибка: …» для статусной строки — с переводом префикса. */
	public static String message(Throwable error) {
		return I18n.get("discbox.error", text(error));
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
