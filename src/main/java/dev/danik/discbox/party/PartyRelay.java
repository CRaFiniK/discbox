package dev.danik.discbox.party;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Сторона хоста при работе через релей: раз в секунду отправляет на сервер
 * состояние плеера, а когда трек меняется — выкладывает его байты.
 *
 * <p>Хост за NAT ничего не открывает у себя, поэтому сеанс работает без
 * локальной сети и VPN. Гость видит на релее ровно тот же JSON, что раньше
 * отдавал локальный сервер хоста, и тот же MP3.</p>
 */
final class PartyRelay {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final Gson GSON = new GsonBuilder().create();
	/** Как часто обновляем состояние: по нему релей понимает, что сеанс жив. */
	private static final int PUSH_MS = 1000;
	/** Сколько ошибок подряд терпим, прежде чем закрыть сеанс. */
	private static final int MAX_FAILURES = 10;
	/** Как часто забираем заявки гостей: они приходят по одной, чаще не нужно. */
	private static final int REQUEST_MS = 2000;
	/** Столько принимает релей за одну загрузку (лимит прокси хостинга). */
	private static final long MAX_AUDIO = 12L * 1024 * 1024;
	/** Сколько раз пробуем выложить трек, прежде чем отложить его на паузу. */
	private static final int UPLOAD_TRIES = 3;
	/** Пауза между попытками: 2 с, потом 4 с. */
	private static final int UPLOAD_BACKOFF_MS = 2000;
	/** Отложенный трек повторяем позже: сеть могла пропасть на минуту. */
	private static final long UPLOAD_RETRY_MS = 60_000L;

	private final String code;
	private final String hostName;
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(5))
			.build();
	private final Thread worker;
	private volatile boolean running = true;
	/** Байты трека уходят отдельным потоком: состояние шлём каждую секунду. */
	private final ExecutorService uploads = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-party-audio");
		thread.setDaemon(true);
		return thread;
	});
	/** Ключ трека, который сейчас выкладывается. */
	private volatile String uploading = "";
	/** Ключ, который не удался: до {@link #retryAt} его не трогаем. */
	private volatile String failedKey = "";
	private volatile long retryAt;
	/** Сервис и id трека, который уже лежит на релее. */
	private String sentKey = "";
	/** Когда последний раз забирали заявки гостей. */
	private long lastRequests;

	PartyRelay(String code, String hostName) {
		this.code = code;
		this.hostName = hostName;
		this.worker = new Thread(this::loop, "discbox-party-relay");
		this.worker.setDaemon(true);
	}

	void start() {
		worker.start();
	}

	void stop() {
		running = false;
		worker.interrupt();
		uploads.shutdownNow();
		endSession();
	}

	/**
	 * Ставит трек на релей, не задерживая цикл состояния.
	 *
	 * <p>Раньше байты грузились прямо в цикле: пока шёл трек на 10 МБ, состояние
	 * не обновлялось, и релей мог счесть сеанс брошенным. Теперь загрузка идёт
	 * своим потоком, а {@link #sentKey} ставится только после успеха — неудачный
	 * трек повторится, а не пропадёт навсегда.</p>
	 */
	private void startUpload(MusicTrack track) {
		if (track == null) {
			return;
		}
		String key = key(track);
		if (key.equals(sentKey) || key.equals(uploading)) {
			return;
		}
		if (key.equals(failedKey) && System.currentTimeMillis() < retryAt) {
			return;
		}
		uploading = key;
		MusicTrack copy = track;
		uploads.execute(() -> upload(copy, key));
	}

	/** Попытки загрузки с паузами: сеть часто отваливается на секунду-две. */
	private void upload(MusicTrack track, String key) {
		try {
			for (int attempt = 1; attempt <= UPLOAD_TRIES && running; attempt++) {
				if (pushAudio(track)) {
					sentKey = key;
					failedKey = "";
					return;
				}
				if (attempt < UPLOAD_TRIES) {
					sleep(UPLOAD_BACKOFF_MS << (attempt - 1));
				}
			}
			failedKey = key;
			retryAt = System.currentTimeMillis() + UPLOAD_RETRY_MS;
		} finally {
			uploading = "";
		}
	}

	private void loop() {
		int failures = 0;
		while (running) {
			try {
				PlayerController player = PlayerController.get();
				MusicTrack track = player.current();
				if (track != null) {
					startUpload(track);
				}
				int listeners = pushState(player, track);
				if (listeners >= 0) {
					failures = 0;
					Party.setListeners(listeners);
				} else {
					failures++;
				}
				if (System.currentTimeMillis() - lastRequests >= REQUEST_MS) {
					lastRequests = System.currentTimeMillis();
					pullRequests();
				}
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			} catch (Exception error) {
				failures++;
				LOGGER.debug("discbox: релей не принял состояние ({}): {}", failures, error.toString());
			}
			if (failures >= MAX_FAILURES) {
				Party.failHost("discbox.party.relay.down");
				return;
			}
			if (!sleep(PUSH_MS)) {
				return;
			}
		}
	}

	/**
	 * Заявки гостей. Старый релей на /request отвечает 404 — это не ошибка
	 * сеанса: мод просто остаётся без заявок, и приглашение работает как раньше.
	 */
	private void pullRequests() {
		try {
			Party.setRequests(PartyRequests.fetch(code));
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
		} catch (Exception error) {
			LOGGER.debug("discbox: заявки не пришли: {}", error.toString());
		}
	}

	/** Байты трека на релей; {@code true} — гость сможет его скачать. */
	private boolean pushAudio(MusicTrack track) {
		byte[] bytes;
		try {
			bytes = PlayerController.loadBytes(track);
		} catch (Exception error) {
			LOGGER.warn("discbox: трек для релея не загрузился: {}", error.toString());
			Party.setStatus("discbox.party.audio.failed");
			return false;
		}
		if (bytes == null || bytes.length == 0) {
			Party.setStatus("discbox.party.audio.failed");
			return false;
		}
		if (bytes.length > MAX_AUDIO) {
			Party.setStatus("discbox.party.too.large");
			return false;
		}
		try {
			HttpResponse<String> response = http.send(
					HttpRequest.newBuilder(URI.create(Party.relay() + "/audio?code=" + encode(code)
									+ "&provider=" + encode(track.providerId())
									+ "&id=" + encode(track.id())))
							.timeout(Duration.ofSeconds(60))
							.header("Content-Type", "audio/mpeg")
							.POST(HttpRequest.BodyPublishers.ofByteArray(bytes))
							.build(),
					HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
			if (response.statusCode() != 200) {
				LOGGER.warn("discbox: релей не принял трек: {}", response.statusCode());
				Party.setStatus(response.statusCode() == 413
						? "discbox.party.too.large"
						: "discbox.party.audio.failed");
				return false;
			}
			return true;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		} catch (Exception error) {
			LOGGER.warn("discbox: трек на релей не ушёл: {}", error.toString());
			return false;
		}
	}

	/** Состояние плеера; {@code -1} — релей не ответил, иначе число слушателей. */
	private int pushState(PlayerController player, MusicTrack track) throws Exception {
		Map<String, Object> body = new LinkedHashMap<>();
		body.put("host", hostName);
		// версия мода: гость сразу увидит, что сборки разные
		body.put("version", Party.modVersion());
		body.put("playing", player.state() == PlayerController.State.PLAYING);
		body.put("position", player.positionSeconds());
		body.put("track", track == null ? null : trackBody(track));
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(URI.create(Party.relay() + "/state?code=" + encode(code)))
						.timeout(Duration.ofSeconds(8))
						.header("Content-Type", "application/json; charset=utf-8")
						.POST(HttpRequest.BodyPublishers.ofString(GSON.toJson(body), StandardCharsets.UTF_8))
						.build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() != 200) {
			return -1;
		}
		JsonObject json = JsonParser.parseString(response.body()).getAsJsonObject();
		return json.has("listeners") ? json.get("listeners").getAsInt() : 0;
	}

	/** Сообщаем релею, что сеанс закрыт: комната и файл удаляются сразу. */
	private void endSession() {
		Thread closing = new Thread(() -> {
			try {
				http.send(HttpRequest.newBuilder(URI.create(Party.relay() + "/end?code=" + encode(code)))
								.timeout(Duration.ofSeconds(5))
								.POST(HttpRequest.BodyPublishers.noBody())
								.build(),
						HttpResponse.BodyHandlers.discarding());
			} catch (Exception ignored) {
				// релей сам уберёт комнату по таймауту
			}
		}, "discbox-party-end");
		closing.setDaemon(true);
		closing.start();
	}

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

	private static String key(MusicTrack track) {
		return track.providerId() + "-" + track.id();
	}

	/** Пауза между отправками; {@code false} — поток попросили остановить. */
	private boolean sleep(int millis) {
		try {
			Thread.sleep(millis);
			return running;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static String encode(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
