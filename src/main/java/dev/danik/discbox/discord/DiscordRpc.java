package dev.danik.discbox.discord;

import com.google.gson.JsonObject;
import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.player.PlayerController;
import dev.danik.discbox.provider.MusicTrack;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;

/**
 * Discord Rich Presence: карточка «сейчас играет» в профиле Discord.
 *
 * <p>Discord принимает её по локальному IPC-сокету (named pipe на Windows),
 * поэтому интернет и токены не нужны. Нужен только client_id приложения Discord
 * — его владелец мода вписывает в конфиг ({@code discordClientId}), без него
 * карточка просто не включается.</p>
 *
 * <p>Вся работа идёт в своём потоке: сокет может молчать, а игра не должна ждать.
 * Состояние читается из {@link PlayerController} раз в секунду, отправляется
 * только изменившееся.</p>
 */
public final class DiscordRpc {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final DiscordRpc INSTANCE = new DiscordRpc();

	/** Discord сам не показывает чаще: обновляем не чаще раза в 15 секунд. */
	private static final long UPDATE_MS = 15_000;
	/** Пауза между попытками подключиться, когда Discord не запущен. */
	private static final long RETRY_MS = 60_000;
	/** Discord обрезает длинные строки, поэтому режем заранее. */
	private static final int MAX_TEXT = 128;
	/** Op-коды кадра Discord IPC. */
	private static final int OP_HANDSHAKE = 0;
	private static final int OP_SET_ACTIVITY = 1;

	private RandomAccessFile pipe;
	private Thread worker;
	/** Последний отправленный набор полей: одинаковое повторно не отправляем. */
	private String sent = "";

	private DiscordRpc() {
	}

	public static DiscordRpc get() {
		return INSTANCE;
	}

	/** Запускает фоновый поток один раз; без client_id ничего не делает. */
	public synchronized void start() {
		if (worker != null && worker.isAlive()) {
			return;
		}
		if (clientId().isEmpty() || !isWindows()) {
			return;
		}
		worker = new Thread(this::loop, "discbox-discord");
		worker.setDaemon(true);
		worker.start();
	}

	private void loop() {
		while (true) {
			try {
				if (pipe == null) {
					if (!connect(clientId())) {
						Thread.sleep(RETRY_MS);
						continue;
					}
				}
				String current = presence();
				if (!current.equals(sent)) {
					send(OP_SET_ACTIVITY, current);
					sent = current;
				}
				Thread.sleep(UPDATE_MS);
			} catch (InterruptedException interrupted) {
				Thread.currentThread().interrupt();
				return;
			} catch (IOException | RuntimeException error) {
				// Discord закрылся или перезапустился — переподключимся позже
				close();
				sent = "";
				try {
					Thread.sleep(RETRY_MS);
				} catch (InterruptedException interrupted) {
					Thread.currentThread().interrupt();
					return;
				}
			}
		}
	}

	/** Подключение к первому свободному сокету Discord; false — Discord не запущен. */
	private boolean connect(String clientId) {
		for (int index = 0; index < 10; index++) {
			RandomAccessFile file = null;
			try {
				file = new RandomAccessFile("\\\\?\\pipe\\discord-ipc-" + index, "rw");
				pipe = file;
				JsonObject handshake = new JsonObject();
				handshake.addProperty("v", 1);
				handshake.addProperty("client_id", clientId);
				send(OP_HANDSHAKE, handshake.toString());
				sent = "";
				LOGGER.info("discbox: карточка Discord подключена (сокет {})", index);
				return true;
			} catch (IOException | RuntimeException error) {
				// этот сокет занят или Discord не запущен — пробуем следующий
				pipe = null;
				closeQuietly(file);
			}
		}
		LOGGER.debug("discbox: Discord не запущен — карточка появится, когда он откроется");
		return false;
	}

	/** Что показать в профиле Discord прямо сейчас, в виде готового JSON. */
	private String presence() {
		PlayerController player = PlayerController.get();
		MusicTrack track = player.current();
		JsonObject activity = new JsonObject();
		if (track == null) {
			activity.addProperty("details", "Ничего не играет");
			activity.addProperty("state", "Discbox");
		} else {
			activity.addProperty("details", cut(track.displayLine()));
			boolean playing = player.state() == PlayerController.State.PLAYING;
			activity.addProperty("state", playing ? "Играет" : "На паузе");
			double duration = player.durationSeconds();
			double position = player.positionSeconds();
			if (duration > 0 && position >= 0) {
				// полоска времени в Discord считается по меткам, а не по нашим секундам
				long now = System.currentTimeMillis();
				JsonObject timestamps = new JsonObject();
				timestamps.addProperty("start", now - Math.round(position * 1000));
				timestamps.addProperty("end", now + Math.round(Math.max(0, duration - position) * 1000));
				activity.add("timestamps", timestamps);
			}
		}
		JsonObject args = new JsonObject();
		args.addProperty("pid", ProcessHandle.current().pid());
		args.add("activity", activity);
		JsonObject payload = new JsonObject();
		payload.addProperty("cmd", "SET_ACTIVITY");
		payload.add("args", args);
		return payload.toString();
	}

	/** Кадр Discord IPC: op и длина — little-endian, дальше UTF-8 JSON. */
	private void send(int op, String json) throws IOException {
		byte[] body = json.getBytes(StandardCharsets.UTF_8);
		ByteBuffer frame = ByteBuffer.allocate(8 + body.length).order(ByteOrder.LITTLE_ENDIAN);
		frame.putInt(op);
		frame.putInt(body.length);
		frame.put(body);
		RandomAccessFile file = pipe;
		if (file == null) {
			throw new IOException("сокет Discord закрыт");
		}
		file.write(frame.array());
	}

	private void close() {
		closeQuietly(pipe);
		pipe = null;
	}

	private static void closeQuietly(RandomAccessFile file) {
		if (file == null) {
			return;
		}
		try {
			file.close();
		} catch (IOException ignored) {
			// сокет уже закрыт — нам всё равно
		}
	}

	/** client_id приложения Discord из конфига; пусто — карточка выключена. */
	private static String clientId() {
		DiscboxConfig config = DiscboxConfig.get();
		if (!config.discordRichPresence) {
			return "";
		}
		String id = config.discordClientId;
		return id == null ? "" : id.trim();
	}

	/** Named pipes есть только в Windows: на других ОС карточку не поднять. */
	private static boolean isWindows() {
		return System.getProperty("os.name", "").toLowerCase().contains("win");
	}

	private static String cut(String value) {
		if (value == null) {
			return "";
		}
		return value.length() <= MAX_TEXT ? value : value.substring(0, MAX_TEXT - 1) + "…";
	}
}
