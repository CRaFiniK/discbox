package dev.danik.discbox.party;

import dev.danik.discbox.player.PlayerController;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.language.I18n;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.NetworkInterface;
import java.security.SecureRandom;
import java.util.Collections;

/**
 * Совместная прослушка: один игрок раздаёт свои треки, второй их слушает.
 *
 * <p>Хост поднимает маленький HTTP-сервер на своём компьютере, гость подключается
 * по {@code IP:порт} и коду. Звук идёт напрямую с машины хоста, поэтому гостю не
 * нужны ни токены сервисов, ни подписка — он слышит ровно те байты, что играет
 * хост. Управляет транспортом только хост: у гостя локальные команды плеера
 * игнорируются.</p>
 */
public final class Party {
	public enum Role {
		NONE,
		HOST,
		GUEST
	}

	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final SecureRandom RANDOM = new SecureRandom();
	/** Случайный высокий порт: не пересекается с типовыми сервисами. */
	private static final int PORT_MIN = 20_000;
	private static final int PORT_RANGE = 20_000;
	/** Порт, если гость вписал адрес без него. */
	private static final int DEFAULT_PORT = 8787;

	private static volatile Role role = Role.NONE;
	private static volatile String hostName = "";
	private static volatile String address = "";
	private static volatile String code = "";
	private static volatile String status = "";
	private static PartyServer server;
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

	/** «IP:порт» хоста — то, что вписывает гость. */
	public static String address() {
		return address;
	}

	public static String code() {
		return code;
	}

	/** Готовая строка для экрана; уже переведена. */
	public static String status() {
		return status;
	}

	public static int listeners() {
		PartyServer current = server;
		return current == null ? 0 : current.listeners();
	}

	/** Меняется только из потоков сети, читается экраном. */
	static void setStatus(String key, Object... args) {
		status = I18n.get(key, args);
	}

	static void setHostName(String name) {
		hostName = name == null ? "" : name;
	}

	// ---------------------------------------------------------------- действия

	/** Открывает приём: случайный порт и код, при неудаче пробует ещё раз. */
	public static void startHosting() {
		stop();
		String newCode = String.format("%04d", RANDOM.nextInt(10_000));
		String name = playerName();
		PartyServer created = null;
		for (int attempt = 0; attempt < 8 && created == null; attempt++) {
			int port = PORT_MIN + RANDOM.nextInt(PORT_RANGE);
			try {
				created = new PartyServer(port, newCode, name);
				created.start();
			} catch (IOException error) {
				LOGGER.debug("discbox: порт {} не открылся: {}", port, error.toString());
				created = null;
			}
		}
		if (created == null) {
			status = I18n.get("discbox.party.failed");
			return;
		}
		server = created;
		role = Role.HOST;
		hostName = name;
		code = newCode;
		address = localAddress() + ":" + created.port();
		status = I18n.get("discbox.party.started");
		if (PlayerController.get().guest()) {
			PlayerController.get().endGuest();
		}
		LOGGER.info("discbox: совместная прослушка открыта на {}", address);
	}

	/** Подключение к хосту: {@code address} — «IP:порт» (порт можно опустить). */
	public static void connect(String rawAddress, String rawCode) {
		String typed = rawAddress == null ? "" : rawAddress.trim();
		String pass = rawCode == null ? "" : rawCode.trim();
		if (typed.isEmpty() || pass.isEmpty()) {
			status = I18n.get("discbox.party.enter");
			return;
		}

		String host = typed;
		int port = DEFAULT_PORT;
		int colon = typed.lastIndexOf(':');
		if (colon > 0 && colon < typed.length() - 1) {
			try {
				port = Integer.parseInt(typed.substring(colon + 1).trim());
				host = typed.substring(0, colon).trim();
			} catch (NumberFormatException ignored) {
				// оставляем адрес как есть: порт по умолчанию
			}
		}
		if (host.isEmpty() || port <= 0 || port > 65535) {
			status = I18n.get("discbox.party.enter");
			return;
		}

		stop();
		role = Role.GUEST;
		hostName = "";
		status = I18n.get("discbox.party.connecting");
		PlayerController.get().beginGuest();
		PartyClient created = new PartyClient(host, port, pass);
		client = created;
		created.start();
		LOGGER.info("discbox: подключаюсь к {}:{}", host, port);
	}

	/** Гость отключился или хост недоступен: состояние плеера возвращается к своему. */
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
		status = I18n.get(key);
		LOGGER.info("discbox: совместная прослушка прервана ({})", key);
	}

	/** Закрывает сеанс: и приём, и подключение. */
	public static void stop() {
		PartyClient oldClient = client;
		client = null;
		if (oldClient != null) {
			oldClient.stop();
		}
		PartyServer oldServer = server;
		server = null;
		if (oldServer != null) {
			oldServer.stop();
		}
		if (role == Role.GUEST) {
			PlayerController.get().endGuest();
		}
		role = Role.NONE;
		hostName = "";
		address = "";
		code = "";
		status = "";
	}

	// ---------------------------------------------------------------- мелочи

	private static String playerName() {
		try {
			return Minecraft.getInstance().getUser().getName();
		} catch (Throwable error) {
			return "discbox";
		}
	}

	/** Первый локальный адрес IPv4 — его видят другие в той же сети. */
	private static String localAddress() {
		try {
			for (NetworkInterface network : Collections.list(NetworkInterface.getNetworkInterfaces())) {
				if (!network.isUp() || network.isLoopback()) {
					continue;
				}
				for (InetAddress inet : Collections.list(network.getInetAddresses())) {
					if (inet instanceof Inet4Address && inet.isSiteLocalAddress()) {
						return inet.getHostAddress();
					}
				}
			}
		} catch (Exception error) {
			LOGGER.debug("discbox: не удалось узнать локальный адрес: {}", error.toString());
		}
		return "127.0.0.1";
	}
}
