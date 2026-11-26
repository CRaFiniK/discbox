package dev.danik.discbox.party;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Приём на стороне хоста: два адреса, {@code /sync} и {@code /audio}.
 *
 * <p>{@code /sync} отдаёт текущий трек, позицию и паузу — по нему гость подтягивает
 * состояние. {@code /audio} отдаёт MP3 байтами с машины хоста, поэтому гостю не
 * нужны ни токен сервиса, ни подписка. Оба адреса требуют код сеанса.</p>
 */
final class PartyServer {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final Gson GSON = new GsonBuilder().create();
	/** Сколько гость считается слушателем после последнего запроса. */
	private static final long GUEST_TTL_MS = 10_000L;

	private final String code;
	private final String hostName;
	private final HttpServer http;
	private final ExecutorService pool;
	/** IP гостей и время последнего запроса — только для счётчика на экране. */
	private final Map<String, Long> guests = new ConcurrentHashMap<>();

	PartyServer(int port, String code, String hostName) throws IOException {
		this.code = code;
		this.hostName = hostName;
		this.http = HttpServer.create(new InetSocketAddress(port), 8);
		this.pool = Executors.newFixedThreadPool(3, task -> {
			Thread thread = new Thread(task, "discbox-party-http");
			thread.setDaemon(true);
			return thread;
		});
		http.setExecutor(pool);
		http.createContext("/sync", this::handleSync);
		http.createContext("/audio", this::handleAudio);
	}

	int port() {
		return http.getAddress().getPort();
	}

	void start() {
		http.start();
		LOGGER.info("discbox: приём совместной прослушки на порту {}", port());
	}

	void stop() {
		http.stop(0);
		pool.shutdownNow();
	}

	/** Сколько гостей опрашивало нас за последние секунды. */
	int listeners() {
		long now = System.currentTimeMillis();
		guests.entrySet().removeIf(entry -> now - entry.getValue() > GUEST_TTL_MS);
		return guests.size();
	}

	// ---------------------------------------------------------------- обработчики

	private void handleSync(HttpExchange exchange) {
		try {
			Map<String, String> query = query(exchange);
			if (!code.equals(query.get("code"))) {
				sendText(exchange, 403, "wrong code");
				return;
			}
			guests.put(exchange.getRemoteAddress().getAddress().getHostAddress(), System.currentTimeMillis());

			PlayerController player = PlayerController.get();
			MusicTrack track = player.current();
			Map<String, Object> body = new LinkedHashMap<>();
			body.put("host", hostName);
			// версия мода: гость сразу увидит, что сборки разные
			body.put("version", Party.modVersion());
			body.put("playing", player.state() == PlayerController.State.PLAYING);
			body.put("position", player.positionSeconds());
			body.put("track", track == null ? null : trackBody(track));
			sendJson(exchange, 200, body);
		} catch (Exception error) {
			LOGGER.debug("discbox: /sync не ответил: {}", error.toString());
		} finally {
			exchange.close();
		}
	}

	private void handleAudio(HttpExchange exchange) {
		try {
			Map<String, String> query = query(exchange);
			if (!code.equals(query.get("code"))) {
				sendText(exchange, 403, "wrong code");
				return;
			}
			guests.put(exchange.getRemoteAddress().getAddress().getHostAddress(), System.currentTimeMillis());

			MusicTrack current = PlayerController.get().current();
			// трек успел смениться — гость опросит состояние заново
			if (current == null
					|| !current.id().equals(query.get("id"))
					|| !current.providerId().equals(query.get("provider"))) {
				sendText(exchange, 409, "track changed");
				return;
			}

			byte[] bytes = PlayerController.loadBytes(current);
			exchange.getResponseHeaders().set("Content-Type", "audio/mpeg");
			exchange.sendResponseHeaders(200, bytes.length);
			try (OutputStream out = exchange.getResponseBody()) {
				out.write(bytes);
			}
		} catch (Exception error) {
			LOGGER.warn("discbox: трек для гостя не отдан: {}", error.toString());
			try {
				sendText(exchange, 500, "audio failed");
			} catch (IOException | IllegalStateException ignored) {
				// заголовки уже ушли — гость просто переподключится
			}
		} finally {
			exchange.close();
		}
	}

	// ---------------------------------------------------------------- утилиты

	private static Map<String, Object> trackBody(MusicTrack track) {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("providerId", track.providerId());
		body.put("id", track.id());
		body.put("albumId", track.albumId() == null ? "" : track.albumId());
		body.put("title", track.title());
		body.put("artists", track.artists());
		body.put("durationMs", track.durationMs());
		// обложка локального файла живёт только на машине хоста — её не передаём
		String artwork = track.artworkUrl();
		body.put("artworkUrl", artwork.startsWith("http") ? artwork : "");
		return body;
	}

	private static Map<String, String> query(HttpExchange exchange) {
		Map<String, String> result = new HashMap<>();
		String raw = exchange.getRequestURI().getRawQuery();
		if (raw == null || raw.isEmpty()) {
			return result;
		}
		for (String pair : raw.split("&")) {
			int equals = pair.indexOf('=');
			if (equals <= 0) {
				continue;
			}
			result.put(URLDecoder.decode(pair.substring(0, equals), StandardCharsets.UTF_8),
					URLDecoder.decode(pair.substring(equals + 1), StandardCharsets.UTF_8));
		}
		return result;
	}

	private static void sendJson(HttpExchange exchange, int status, Object body) throws IOException {
		byte[] bytes = GSON.toJson(body).getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "application/json; charset=utf-8");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}

	private static void sendText(HttpExchange exchange, int status, String text) throws IOException {
		byte[] bytes = text.getBytes(StandardCharsets.UTF_8);
		exchange.getResponseHeaders().set("Content-Type", "text/plain; charset=utf-8");
		exchange.sendResponseHeaders(status, bytes.length);
		try (OutputStream out = exchange.getResponseBody()) {
			out.write(bytes);
		}
	}
}
