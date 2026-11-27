package dev.danik.discbox.provider.spotify;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.util.Browser;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.time.Duration;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Вход в Spotify по PKCE: секрет приложения не нужен, поэтому каждый игрок
 * вписывает свой {@code client_id} из Spotify Dashboard.
 *
 * <p>Мод слушает только loopback ({@code 127.0.0.1:17654}), открывает браузер,
 * получает на {@code /callback} код и меняет его на refresh token. Токен
 * остаётся в памяти и в конфиге, access token обновляется сам.</p>
 */
final class SpotifyAuth {
	/** Порт фиксирован: Spotify сверяет redirect URI ровно с тем, что в Dashboard. */
	static final int PORT = 17654;
	static final String REDIRECT_URI = "http://127.0.0.1:" + PORT + "/callback";

	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final String AUTHORIZE_URL = "https://accounts.spotify.com/authorize";
	private static final String TOKEN_URL = "https://accounts.spotify.com/api/token";
	/** Чтение библиотеки и плейлистов; запись нужна только для лайков. */
	private static final String SCOPES = "user-library-read user-library-modify playlist-read-private"
			+ " playlist-read-collaborative user-read-private";
	private static final long LOGIN_TIMEOUT_MS = 180_000;
	/** Обновляем access token заранее, чтобы не ловить 401 посреди запроса. */
	private static final long EXPIRY_MARGIN_MS = 60_000;
	private static final SecureRandom RANDOM = new SecureRandom();

	private final HttpClient http = HttpClient.newBuilder()
			.connectTimeout(Duration.ofSeconds(15))
			.build();
	private final ExecutorService pool = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-spotify-auth");
		thread.setDaemon(true);
		return thread;
	});

	private volatile String clientId;
	private volatile String refreshToken;
	private volatile String accessToken = "";
	private volatile long expiresAt;

	SpotifyAuth() {
		DiscboxConfig config = DiscboxConfig.get();
		clientId = config.spotifyClientId == null ? "" : config.spotifyClientId.trim();
		String saved = config.tokens.get(SpotifyMusicProvider.ID);
		refreshToken = saved == null ? "" : saved.trim();
	}

	String clientId() {
		return clientId == null ? "" : clientId;
	}

	String refreshToken() {
		return refreshToken == null ? "" : refreshToken;
	}

	boolean hasToken() {
		return !clientId().isBlank() && !refreshToken().isBlank();
	}

	/** Забыть токены: после неудачного входа его нужно проходить заново. */
	void clear() {
		refreshToken = "";
		invalidate();
	}

	/** Выбросить access token: следующий запрос обновит его по refresh token. */
	void invalidate() {
		accessToken = "";
		expiresAt = 0;
	}

	// ---------------------------------------------------------------- вход

	CompletableFuture<String> login(String newClientId) {
		return CompletableFuture.supplyAsync(() -> {
			try {
				return loginBlocking(newClientId == null ? "" : newClientId.trim());
			} catch (RuntimeException error) {
				throw error;
			} catch (Exception error) {
				throw new IllegalStateException(String.valueOf(error.getMessage()), error);
			}
		}, pool);
	}

	private String loginBlocking(String newClientId) throws Exception {
		if (newClientId.isBlank()) {
			throw new IllegalStateException(I18n.get("discbox.spotify.noclient"));
		}
		String verifier = randomToken();
		String state = randomToken();
		try (ServerSocket server = openServer()) {
			String url = AUTHORIZE_URL
					+ "?client_id=" + encode(newClientId)
					+ "&response_type=code"
					+ "&redirect_uri=" + encode(REDIRECT_URI)
					+ "&scope=" + encode(SCOPES)
					+ "&code_challenge_method=S256"
					+ "&code_challenge=" + encode(challenge(verifier))
					+ "&state=" + encode(state);
			Browser.open(url);
			String code = awaitCode(server, state);
			JsonObject tokens = postForm("grant_type=authorization_code"
					+ "&code=" + encode(code)
					+ "&redirect_uri=" + encode(REDIRECT_URI)
					+ "&client_id=" + encode(newClientId)
					+ "&code_verifier=" + encode(verifier));
			apply(tokens);
			clientId = newClientId;
			LOGGER.info("discbox: вход в Spotify выполнен");
			return clientId;
		}
	}

	/** Только loopback: снаружи порт не виден, брандмауэр не спрашивает. */
	private static ServerSocket openServer() throws IOException {
		ServerSocket server = new ServerSocket();
		server.setReuseAddress(true);
		try {
			server.bind(new InetSocketAddress(InetAddress.getLoopbackAddress(), PORT), 1);
			return server;
		} catch (IOException busy) {
			server.close();
			throw new IllegalStateException(I18n.get("discbox.spotify.port", PORT));
		}
	}

	/** Ждём редирект браузера; таймаут сокета — просто тикаем дальше. */
	private String awaitCode(ServerSocket server, String expectedState) throws Exception {
		long deadline = System.currentTimeMillis() + LOGIN_TIMEOUT_MS;
		server.setSoTimeout(1000);
		while (System.currentTimeMillis() < deadline) {
			Socket socket;
			try {
				socket = server.accept();
			} catch (java.net.SocketTimeoutException idle) {
				continue;
			}
			try (Socket open = socket) {
				open.setSoTimeout(5000);
				BufferedReader reader = new BufferedReader(
						new InputStreamReader(open.getInputStream(), StandardCharsets.UTF_8));
				String request = reader.readLine();
				// заголовки дочитываем до пустой строки: иначе браузер видит сброс
				String header;
				while ((header = reader.readLine()) != null && !header.isEmpty()) {
					// тело запроса не нужно
				}
				if (request == null || !request.startsWith("GET /callback")) {
					// браузер иногда открывает соединение заранее — просто ждём дальше
					respond(open, 404, I18n.get("discbox.spotify.waiting"));
					continue;
				}
				Map<String, String> query = query(request);
				if (query.containsKey("error")) {
					respond(open, 200, I18n.get("discbox.spotify.denied"));
					throw new IllegalStateException(I18n.get("discbox.spotify.denied"));
				}
				String code = query.get("code");
				if (code == null || code.isBlank()) {
					respond(open, 400, I18n.get("discbox.spotify.state"));
					continue;
				}
				if (!expectedState.equals(query.get("state"))) {
					respond(open, 400, I18n.get("discbox.spotify.state"));
					throw new IllegalStateException(I18n.get("discbox.spotify.state"));
				}
				respond(open, 200, I18n.get("discbox.spotify.done"));
				return code;
			}
		}
		throw new IllegalStateException(I18n.get("discbox.spotify.timeout"));
	}

	private static Map<String, String> query(String requestLine) {
		Map<String, String> values = new HashMap<>();
		int start = requestLine.indexOf(' ');
		int end = requestLine.indexOf(' ', start + 1);
		if (start < 0 || end < 0) {
			return values;
		}
		String target = requestLine.substring(start + 1, end);
		int mark = target.indexOf('?');
		if (mark < 0) {
			return values;
		}
		for (String pair : target.substring(mark + 1).split("&")) {
			int split = pair.indexOf('=');
			if (split <= 0) {
				continue;
			}
			values.put(URLDecoder.decode(pair.substring(0, split), StandardCharsets.UTF_8),
					URLDecoder.decode(pair.substring(split + 1), StandardCharsets.UTF_8));
		}
		return values;
	}

	private static void respond(Socket socket, int status, String text) throws IOException {
		byte[] body = ("<!doctype html><meta charset=\"utf-8\"><title>Discbox</title>"
				+ "<body style=\"font:16px sans-serif;padding:2em;background:#1b1b1b;color:#ddd\">"
				+ escape(text) + "</body>").getBytes(StandardCharsets.UTF_8);
		String head = "HTTP/1.1 " + status + (status == 200 ? " OK" : " Error") + "\r\n"
				+ "Content-Type: text/html; charset=utf-8\r\n"
				+ "Content-Length: " + body.length + "\r\n"
				+ "Connection: close\r\n\r\n";
		OutputStream out = socket.getOutputStream();
		out.write(head.getBytes(StandardCharsets.US_ASCII));
		out.write(body);
		out.flush();
	}

	// ---------------------------------------------------------------- токены

	CompletableFuture<String> accessToken() {
		String cached = accessToken;
		if (!cached.isBlank() && System.currentTimeMillis() < expiresAt - EXPIRY_MARGIN_MS) {
			return CompletableFuture.completedFuture(cached);
		}
		return CompletableFuture.supplyAsync(this::refresh, pool);
	}

	/** Обновление под замком: несколько запросов не должны менять токен одновременно. */
	private synchronized String refresh() {
		String cached = accessToken;
		if (!cached.isBlank() && System.currentTimeMillis() < expiresAt - EXPIRY_MARGIN_MS) {
			return cached;
		}
		if (!hasToken()) {
			throw new IllegalStateException(I18n.get("discbox.spotify.need.login"));
		}
		try {
			JsonObject tokens = postForm("grant_type=refresh_token"
					+ "&refresh_token=" + encode(refreshToken())
					+ "&client_id=" + encode(clientId()));
			apply(tokens);
			return accessToken;
		} catch (Exception error) {
			// токен отозвали или client_id сменили — просим войти заново
			clear();
			throw new IllegalStateException(I18n.get("discbox.spotify.need.login"), error);
		}
	}

	private void apply(JsonObject tokens) {
		String access = text(tokens, "access_token");
		String refresh = text(tokens, "refresh_token");
		long expiresIn = tokens.has("expires_in") && !tokens.get("expires_in").isJsonNull()
				? tokens.get("expires_in").getAsLong()
				: 3600L;
		accessToken = access;
		expiresAt = System.currentTimeMillis() + expiresIn * 1000L;
		// новый refresh token Spotify отдаёт не всегда — тогда остаётся прежний
		if (!refresh.isBlank()) {
			refreshToken = refresh;
		}
	}

	private JsonObject postForm(String form) throws IOException, InterruptedException {
		HttpRequest request = HttpRequest.newBuilder(URI.create(TOKEN_URL))
				.timeout(Duration.ofSeconds(20))
				.header("Content-Type", "application/x-www-form-urlencoded")
				.POST(HttpRequest.BodyPublishers.ofString(form, StandardCharsets.UTF_8))
				.build();
		HttpResponse<String> response = http.send(request, HttpResponse.BodyHandlers.ofString(StandardCharsets.UTF_8));
		String body = response.body() == null ? "" : response.body();
		if (response.statusCode() != 200) {
			throw new IllegalStateException(errorText(response.statusCode(), body));
		}
		return JsonParser.parseString(body).getAsJsonObject();
	}

	/** Текст ошибки Spotify: описание из ответа, если оно есть. */
	static String errorText(int status, String body) {
		String error = description(body);
		if (status == 403) {
			// в dev mode 403 значит «приложению закрыт доступ», а не «неверный запрос»
			String hint = I18n.get("discbox.spotify.forbidden");
			error = error.isBlank() ? hint : hint + " (" + error + ")";
		}
		return I18n.get("discbox.spotify.error", status, error);
	}

	/** Описание ошибки из тела ответа; пусто, если тело не JSON. */
	static String description(String body) {
		try {
			JsonObject json = JsonParser.parseString(body).getAsJsonObject();
			String error = text(json, "error_description");
			if (error.isBlank()) {
				error = text(json, "error");
			}
			if (error.isBlank() && json.has("error") && json.get("error").isJsonObject()) {
				error = text(json.getAsJsonObject("error"), "message");
			}
			return error;
		} catch (Exception ignored) {
			return "";
		}
	}

	static String text(JsonObject json, String key) {
		return json.has(key) && !json.get(key).isJsonNull() ? json.get(key).getAsString() : "";
	}

	private static String randomToken() {
		byte[] bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	private static String challenge(String verifier) throws Exception {
		MessageDigest sha = MessageDigest.getInstance("SHA-256");
		return Base64.getUrlEncoder().withoutPadding()
				.encodeToString(sha.digest(verifier.getBytes(StandardCharsets.US_ASCII)));
	}

	private static String encode(String value) {
		// пробелы в scope Spotify ждёт как %20, а URLEncoder даёт «+»
		return URLEncoder.encode(value == null ? "" : value, StandardCharsets.UTF_8).replace("+", "%20");
	}

	private static String escape(String text) {
		return text == null ? "" : text.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;");
	}
}
