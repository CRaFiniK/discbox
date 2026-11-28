package dev.danik.discbox.util;

import java.net.http.HttpClient;
import java.time.Duration;

/**
 * Один HTTP-клиент на весь мод: у каждого сервиса раньше был свой, а вместе они
 * держали семь пулов соединений и по потоку на каждый.
 *
 * <p>Клиент потокобезопасен, редиректы включены — этого хватает и API сервисов,
 * и загрузке обложек. Таймауты запросов по-прежнему задаёт сам запрос: у
 * поиска и у скачивания трека они разные.</p>
 */
public final class Http {
	private static final HttpClient CLIENT = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(10))
			.followRedirects(HttpClient.Redirect.NORMAL)
			.build();

	private Http() {
	}

	public static HttpClient client() {
		return CLIENT;
	}
}
