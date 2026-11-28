package dev.danik.discbox.party;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Сторона гостя: раз в полсекунды спрашивает у релея, что играет хост, и
 * подтягивает звук и позицию.
 *
 * <p>Трек при смене скачивается целиком — кэш мода при этом работает как обычно,
 * поэтому повторное включение и перемотка уже не требуют сети. Дальше позиция
 * сверяется с хостом: расхождение больше полутора секунд перезапускает трек с
 * нужной секунды.</p>
 */
final class PartyClient {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	/** Как часто спрашиваем состояние: чаще — точнее синхронизация. */
	private static final int POLL_MS = 500;
	/** На паузе синхронизация не нужна так часто: экономим запросы к релею. */
	private static final int POLL_PAUSED_MS = 2000;
	/** Предел паузы при обрыве связи. */
	private static final int MAX_BACKOFF_MS = 30000;

	private final String base;
	private final String code;
	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(4))
			.build();
	private final Thread worker;
	private volatile boolean running = true;
	/** Имя хоста из последнего состояния: нужно для подписи после скачивания. */
	private volatile String hostName = "";
	/** Сервис и id трека, который уже играет: по нему ловим смену трека. */
	private volatile String currentKey = "";
	/** Ключ трека, который сейчас качается. */
	private volatile String downloading = "";
	/** Скачивание трека идёт отдельно от опроса состояния. */
	private final ExecutorService downloads = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-party-download");
		thread.setDaemon(true);
		return thread;
	});

	PartyClient(String code) {
		this.base = Party.relay();
		this.code = code;
		this.worker = new Thread(this::loop, "discbox-party-client");
		this.worker.setDaemon(true);
	}

	void start() {
		worker.start();
	}

	void stop() {
		running = false;
		worker.interrupt();
		downloads.shutdownNow();
	}

	private void loop() {
		int failures = 0;
		while (running) {
			int wait = POLL_MS;
			try {
				JsonObject sync = fetchSync();
				if (!running) {
					return;
				}
				// 403/404 уже закрыли сеанс: повторять нечего
				if (!Party.guest()) {
					return;
				}
				if (sync == null) {
					failures++;
					wait = backoff(failures);
					// обрыв не рвёт вечеринку: ждём и возвращаемся, когда связь есть
					Party.setStatus("discbox.party.reconnecting", retrySeconds(wait));
				} else {
					if (failures > 0) {
						LOGGER.info("discbox: связь с хостом восстановлена");
					}
					failures = 0;
					wait = handleSync(sync);
				}
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			} catch (Exception error) {
				if (!running) {
					return;
				}
				failures++;
				LOGGER.debug("discbox: опрос хоста не удался ({}): {}", failures, error.toString());
				wait = backoff(failures);
				Party.setStatus("discbox.party.reconnecting", retrySeconds(wait));
			}

			if (!sleep(wait)) {
				return;
			}
		}
	}

	/**
	 * Разбор состояния хоста.
	 *
	 * @return пауза до следующего опроса: на паузе спрашиваем реже
	 */
	private int handleSync(JsonObject sync) throws IOException, InterruptedException {
		String host = text(sync, "host");
		if (!host.isEmpty()) {
			Party.setHostName(host);
			hostName = host;
		}
		// одинаковые ли сборки: от версии зависит формат /sync и /audio
		String version = text(sync, "version");
		if (!version.isEmpty() && !version.equals(Party.modVersion())) {
			Party.setCompatWarning(version);
		} else {
			Party.clearCompatWarning();
		}

		JsonObject trackJson = sync.has("track") && sync.get("track").isJsonObject()
				? sync.getAsJsonObject("track")
				: null;
		if (trackJson == null) {
			PlayerController.get().clearRemote();
			currentKey = "";
			Party.setStatus("discbox.party.waiting", host);
			return POLL_PAUSED_MS;
		}
		boolean playing = sync.has("playing") && sync.get("playing").getAsBoolean();
		playTrack(trackJson, sync, host);
		return playing ? POLL_MS : POLL_PAUSED_MS;
	}

	/** Пауза при обрыве: 1, 2, 4, 8, 16 с, дальше — не дольше 30 с. */
	private static int backoff(int failures) {
		int shift = Math.min(Math.max(0, failures - 1), 5);
		return Math.min(MAX_BACKOFF_MS, 1000 << shift);
	}

	private static int retrySeconds(int millis) {
		return Math.max(1, Math.round(millis / 1000f));
	}

	/** Смена трека — качаем байты в фоне; тот же трек — только сверяем позицию. */
	private void playTrack(JsonObject trackJson, JsonObject sync, String host) throws IOException, InterruptedException {
		MusicTrack track = parseTrack(trackJson);
		String key = track.providerId() + "-" + track.id();
		double position = sync.get("position").getAsDouble();
		boolean playing = sync.get("playing").getAsBoolean();

		if (key.equals(currentKey)) {
			PlayerController.get().syncRemote(position, playing);
			return;
		}
		startDownload(track, key, host);
	}

	/**
	 * Скачивание трека отдельным потоком.
	 *
	 * <p>Раньше байты тянулись прямо в цикле опроса: на медленной сети гость
	 * секундами не видел ни нового состояния, ни паузы хоста. Теперь опрос идёт
	 * своим темпом, а трек подхватывается, как только скачался.</p>
	 */
	private void startDownload(MusicTrack track, String key, String host) {
		if (key.equals(downloading)) {
			return;
		}
		downloading = key;
		Party.setStatus("discbox.party.downloading");
		downloads.execute(() -> {
			try {
				byte[] bytes = fetchAudio(track);
				if (!running || bytes == null) {
					// хост уже переключил трек: следующий опрос принесёт новый
					return;
				}
				// пока качали, хост мог уехать вперёд — берём свежую позицию
				JsonObject fresh = fetchSync();
				if (fresh == null || !fresh.has("track") || !fresh.get("track").isJsonObject()) {
					return;
				}
				MusicTrack freshTrack = parseTrack(fresh.getAsJsonObject("track"));
				if (!(freshTrack.providerId() + "-" + freshTrack.id()).equals(key)) {
					return;
				}
				double position = fresh.get("position").getAsDouble();
				boolean playing = fresh.get("playing").getAsBoolean();
				PlayerController.get().playRemote(freshTrack, bytes, position, !playing);
				currentKey = key;
				Party.setStatus("discbox.party.guest", host);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
			} catch (Exception error) {
				LOGGER.debug("discbox: трек хоста не скачался: {}", error.toString());
			} finally {
				if (key.equals(downloading)) {
					downloading = "";
				}
			}
		});
	}

	private JsonObject fetchSync() throws IOException, InterruptedException {
		HttpResponse<String> response = http.send(
				HttpRequest.newBuilder(URI.create(base + "/sync?code=" + encode(code)))
						.timeout(Duration.ofSeconds(10))
						.GET()
						.build(),
				HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		if (response.statusCode() == 403) {
			Party.failGuest("discbox.party.badcode");
			return null;
		}
		// 404 — сеанс закрыли или код неверный: ретраи уже не помогут
		if (response.statusCode() == 404) {
			Party.failGuest("discbox.party.gone");
			return null;
		}
		if (response.statusCode() != 200) {
			return null;
		}
		return JsonParser.parseString(response.body()).getAsJsonObject();
	}

	/** Байты трека с машины хоста; {@code null} — трек успел смениться. */
	private byte[] fetchAudio(MusicTrack track) throws IOException, InterruptedException {
		String path = "/audio?code=" + encode(code)
				+ "&provider=" + encode(track.providerId())
				+ "&id=" + encode(track.id());
		HttpResponse<byte[]> response = http.send(
				HttpRequest.newBuilder(URI.create(base + path))
						.timeout(Duration.ofSeconds(60))
						.GET()
						.build(),
				HttpResponse.BodyHandlers.ofByteArray());
		if (response.statusCode() != 200) {
			return null;
		}
		byte[] bytes = response.body();
		return bytes == null || bytes.length == 0 ? null : bytes;
	}

	/** Пауза между опросами; {@code false} — поток попросили остановить. */
	private boolean sleep(int millis) {
		try {
			Thread.sleep(millis);
			return running;
		} catch (InterruptedException interrupted) {
			Thread.currentThread().interrupt();
			return false;
		}
	}

	private static MusicTrack parseTrack(JsonObject json) {
		return new MusicTrack(
				text(json, "providerId"),
				text(json, "id"),
				text(json, "albumId"),
				text(json, "title"),
				text(json, "artists"),
				json.has("durationMs") ? json.get("durationMs").getAsLong() : 0L,
				text(json, "artworkUrl"));
	}

	private static String text(JsonObject json, String key) {
		return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : "";
	}

	private static String encode(String value) {
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8);
	}
}
