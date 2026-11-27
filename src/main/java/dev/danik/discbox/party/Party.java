package dev.danik.discbox.party;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicProviders;
import dev.danik.discbox.provider.MusicTrack;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.net.URI;
import java.security.SecureRandom;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

/**
 * Совместная прослушка: один игрок раздаёт свои треки, другой их слушает.
 *
 * <p>Сеанс идёт через релей на хостинге, поэтому локальная сеть и VPN не нужны:
 * хост выкладывает состояние и байты трека на сервер, а гость забирает их по
 * коду приглашения. Звук — ровно те байты, что играет хост, поэтому гостю не
 * нужны ни токены сервисов, ни подписка. Управляет транспортом только хост:
 * у гостя локальные команды плеера игнорируются.</p>
 */
public final class Party {
	public enum Role {
		NONE,
		HOST,
		GUEST
	}

	/** Сколько символов в коде приглашения: 32^6 вариантов, перебирать бессмысленно. */
	public static final int CODE_LEN = 6;

	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final SecureRandom RANDOM = new SecureRandom();
	/** Без похожих друг на друга символов: код диктуют голосом и вписывают руками. */
	private static final String CODE_ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789";
	/** Имя мода для версии в рукопожатии. */
	private static final String MOD_ID = "discbox";

	private static volatile Role role = Role.NONE;
	private static volatile String hostName = "";
	private static volatile String address = "";
	private static volatile String code = "";
	private static volatile String status = "";
	private static volatile String compat = "";
	private static volatile int listeners;
	/** Заявки гостей: список меняется потоком релея целиком, читается экраном. */
	private static volatile List<Request> requests = List.of();
	private static PartyRelay relay;
	private static PartyClient client;

	private Party() {
	}

	// ---------------------------------------------------------------- состояние

	public static Role role() {
		return role;
	}

	public static boolean hosting() {
		return role == Role.HOST;
	}

	public static boolean guest() {
		return role == Role.GUEST;
	}

	public static String hostName() {
		return hostName;
	}

	/** Адрес релея — то, что видит хост в приглашении. */
	public static String address() {
		return address;
	}

	/**
	 * Релей из конфига: адрес можно поменять в {@code config/discbox.json}, не
	 * пересобирая мод. Косые черты в конце убираем, чтобы не было двойных.
	 */
	public static String relay() {
		String url = DiscboxConfig.get().relayUrl;
		if (url == null || url.isBlank()) {
			url = DiscboxConfig.DEFAULT_RELAY;
		}
		url = url.trim();
		while (url.endsWith("/")) {
			url = url.substring(0, url.length() - 1);
		}
		return url;
	}

	/** Голый адрес релея без схемы — так он выглядит в окне приглашения. */
	public static String relayHost() {
		try {
			String host = URI.create(relay()).getHost();
			return host == null || host.isBlank() ? relay() : host;
		} catch (IllegalArgumentException error) {
			return relay();
		}
	}

	/** Код приглашения — единственное, что вписывает гость. */
	public static String code() {
		return code;
	}

	/** Готовая строка для экрана; уже переведена. */
	public static String status() {
		return status;
	}

	/** Предупреждение о разных версиях мода у хоста и гостя (пусто — всё совпало). */
	public static String compatWarning() {
		return compat;
	}

	static void setCompatWarning(String hostVersion) {
		compat = I18n.get("discbox.party.version", hostVersion, modVersion());
	}

	static void clearCompatWarning() {
		compat = "";
	}

	/** Версия мода для рукопожатия: гость видит, что у хоста другая сборка. */
	static String modVersion() {
		try {
			return FabricLoader.getInstance().getModContainer(MOD_ID)
					.map(container -> container.getMetadata().getVersion().getFriendlyString())
					.orElse("");
		} catch (Throwable error) {
			return "";
		}
	}

	public static int listeners() {
		return listeners;
	}

	static void setListeners(int count) {
		listeners = Math.max(0, count);
	}

	/** Меняется только из потоков сети, читается экраном. */
	static void setStatus(String key, Object... args) {
		status = I18n.get(key, args);
	}

	static void setHostName(String name) {
		hostName = name == null ? "" : name;
	}

	// ---------------------------------------------------------------- действия

	/** Открывает сеанс: код приглашения и выкладка треков на релей. */
	public static void startHosting() {
		stop();
		String newCode = newCode();
		String name = playerName();
		PartyRelay created = new PartyRelay(newCode, name);
		relay = created;
		role = Role.HOST;
		hostName = name;
		code = newCode;
		address = relayHost();
		setListeners(0);
		status = I18n.get("discbox.party.started");
		if (PlayerController.get().guest()) {
			PlayerController.get().endGuest();
		}
		created.start();
		LOGGER.info("discbox: совместная прослушка открыта, код {}", newCode);
	}

	/** Подключение по коду приглашения; релей у всех один и тот же. */
	public static void connect(String rawCode) {
		String pass = rawCode == null ? "" : rawCode.trim().toUpperCase();
		if (pass.isEmpty()) {
			status = I18n.get("discbox.party.enter");
			return;
		}
		if (pass.length() != CODE_LEN) {
			status = I18n.get("discbox.party.need.code");
			return;
		}

		stop();
		role = Role.GUEST;
		hostName = "";
		code = pass;
		address = relayHost();
		status = I18n.get("discbox.party.connecting");
		PlayerController.get().beginGuest();
		PartyClient created = new PartyClient(pass);
		client = created;
		created.start();
		LOGGER.info("discbox: подключаюсь к сеансу {}", pass);
	}

	/** Гость отключился или релей недоступен: состояние плеера возвращается к своему. */
	static void failGuest(String key) {
		PartyClient old = client;
		client = null;
		if (old != null) {
			old.stop();
		}
		if (role == Role.GUEST) {
			PlayerController.get().endGuest();
		}
		role = Role.NONE;
		hostName = "";
		code = "";
		address = "";
		compat = "";
		requests = List.of();
		setListeners(0);
		status = I18n.get(key);
		LOGGER.info("discbox: совместная прослушка прервана ({})", key);
	}

	/** Релей перестал отвечать: сеанс закрываем, приглашение больше не работает. */
	static void failHost(String key) {
		PartyRelay old = relay;
		relay = null;
		if (old != null) {
			old.stop();
		}
		role = Role.NONE;
		hostName = "";
		code = "";
		address = "";
		requests = List.of();
		setListeners(0);
		status = I18n.get(key);
		LOGGER.info("discbox: сеанс закрыт ({})", key);
	}

	/** Закрывает сеанс: и приём, и подключение. */
	public static void stop() {
		PartyClient oldClient = client;
		client = null;
		if (oldClient != null) {
			oldClient.stop();
		}
		PartyRelay oldRelay = relay;
		relay = null;
		if (oldRelay != null) {
			oldRelay.stop();
		}
		if (role == Role.GUEST) {
			PlayerController.get().endGuest();
		}
		role = Role.NONE;
		hostName = "";
		address = "";
		code = "";
		status = "";
		compat = "";
		requests = List.of();
		setListeners(0);
	}

	// ---------------------------------------------------------------- заявки

/** Заявка гостя: кто просит и какой трек. */
public record Request(int id, String name, MusicTrack track) {
}

/** Заявки, которые хост ещё не разобрал; порядок — как они пришли. */
public static List<Request> requests() {
	return requests;
}

static void setRequests(List<Request> list) {
	requests = list == null ? List.of() : List.copyOf(list);
}

/**
 * Гость просит поставить трек. Заявка уходит в сеть, поэтому строка для
 * статуса возвращается не сразу.
 */
public static CompletableFuture<String> request(MusicTrack track) {
	if (!guest() || track == null) {
		return CompletableFuture.completedFuture(I18n.get("discbox.party.request.guestonly"));
	}
	return PartyRequests.send(code, playerName(), track)
			.thenApply(id -> I18n.get("discbox.party.request.sent", track.title()))
			.exceptionally(error -> {
				LOGGER.debug("discbox: заявка не ушла: {}", error.toString());
				return I18n.get("discbox.party.request.failed");
			});
}

/** Хост ставит трек из заявки в очередь и убирает её со всех сторон. */
public static String accept(Request request) {
	if (request == null) {
		return "";
	}
	dismiss(request);
	MusicTrack track = request.track();
	MusicProvider provider = MusicProviders.byId(track.providerId());
	if (provider == null || !provider.isAuthorized()) {
		// трек из сервиса, которого у хоста нет: играть его нечем
		return I18n.get("discbox.status.noProvider", track.providerId());
	}
	PlayerController.get().addToQueue(track);
	return I18n.get("discbox.party.request.queued", track.displayLine());
}

/** Убирает заявку у хоста и на релее, чтобы гость не ждал ответа зря. */
public static void dismiss(Request request) {
	if (request == null) {
		return;
	}
	List<Request> left = new ArrayList<>(requests);
	left.removeIf(queued -> queued.id() == request.id());
	requests = List.copyOf(left);
	PartyRequests.forget(code, request.id());
}

// ---------------------------------------------------------------- мелочи

	/** Код приглашения без похожих символов: его диктуют, а не копируют. */
	private static String newCode() {
		StringBuilder builder = new StringBuilder(CODE_LEN);
		for (int i = 0; i < CODE_LEN; i++) {
			builder.append(CODE_ALPHABET.charAt(RANDOM.nextInt(CODE_ALPHABET.length())));
		}
		return builder.toString();
	}

	private static String playerName() {
		try {
			return Minecraft.getInstance().getUser().getName();
		} catch (Throwable error) {
			return "discbox";
		}
	}
}
