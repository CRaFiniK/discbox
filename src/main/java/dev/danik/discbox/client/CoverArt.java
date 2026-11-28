package dev.danik.discbox.client;

import com.mojang.blaze3d.platform.NativeImage;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.util.CoverUrls;
import dev.danik.discbox.util.Http;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.Comparator;
import java.util.Iterator;
import java.util.List;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;

/**
 * Обложки треков: скачиваем в фоне и регистрируем как текстуру интерфейса.
 * Пока картинки нет, интерфейс рисует заглушку.
 *
 * <p>Текстур два набора — крупные для HUD (38 px) и блока «сейчас играет»
 * (30 px) и мелкие для строк списка (11 px). У каждого свой LRU-кэш, поэтому
 * видеопамять не расходится: 12 крупных (~160 КБ) и 48 мелких (~10 КБ).</p>
 *
 * <p>Ссылка всегда запрашивается с размером: исходную полноразмерную картинку
 * не тянем даже для миниатюры. JPEG в 26.3 {@link NativeImage} не читает
 * («Bad PNG Signature»), поэтому такие байты перегоняем в PNG через ImageIO.</p>
 *
 * <p>Неудача запоминается с паузой перед повтором (20с, 40с, … до 5 минут).</p>
 */
final class CoverArt {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");

	private static final long RETRY_BASE_MS = 20_000L;
	private static final long RETRY_MAX_MS = 300_000L;

	private static final String USER_AGENT =
			"Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) "
					+ "Chrome/124.0 Safari/537.36";

	/** Клиент у мода общий: свои пулы соединений держать незачем. */
	private static final HttpClient HTTP = Http.client();

	/** Обложки лежат на диске: без сети и после перезапуска они уже есть. */
	private static final Path CACHE_DIR = FabricLoader.getInstance().getGameDir().resolve("discbox-covers");
	/** Больше двухсот картинок не держим: старые удаляются по времени. */
	private static final int MAX_CACHED_COVERS = 200;

	/** Набор текстур одного размера: запрашиваемые размеры, кэш и его лимит. */
	private record Bucket(String[] sizes, Map<String, Identifier> cache, int max) {
	}

	/**
	 * url -> текстура, в порядке давности использования (для вытеснения).
	 * Крупные: 38 px в HUD при максимальном GUI scale 4 — это 152 пикселя,
	 * поэтому 200x200 хватает с запасом (было 400x400, то есть вчетверо больше
	 * пикселей и памяти). Запасной размер — 400x400.
	 */
	private static final Bucket FULL = new Bucket(new String[]{"200x200", "400x400"},
			new LinkedHashMap<>(16, 0.75f, true), 12);
	private static final Bucket THUMBS = new Bucket(new String[]{"50x50", "100x100"},
			new LinkedHashMap<>(16, 0.75f, true), 48);

	private static final Object LOCK = new Object();
	private static final Set<String> PENDING = ConcurrentHashMap.newKeySet();
	/** "размер|url" -> когда и сколько раз уже падало. */
	private static final Map<String, Attempt> FAILED = new ConcurrentHashMap<>();

	private record Attempt(int failures, long nextTryAt) {
	}

	private CoverArt() {
	}

	/** Крупная обложка (HUD, «сейчас играет») или {@code null}, пока её грузят. */
	static Identifier cover(MusicTrack track) {
		return request(track, FULL);
	}

	/** Мелкая обложка для строки списка. */
	static Identifier thumb(MusicTrack track) {
		return request(track, THUMBS);
	}

	private static Identifier request(MusicTrack track, Bucket bucket) {
		if (track == null || track.artworkUrl().isBlank()) {
			return null;
		}
		String url = track.artworkUrl();
		synchronized (LOCK) {
			Identifier ready = bucket.cache().get(url);
			if (ready != null) {
				return ready;
			}
		}

		String key = bucket.sizes()[0] + '|' + url;
		Attempt failed = FAILED.get(key);
		if (failed != null) {
			if (System.currentTimeMillis() < failed.nextTryAt()) {
				return null;
			}
			FAILED.remove(key); // пауза вышла — пробуем ещё раз
		}
		if (PENDING.add(key)) {
			download(url, bucket, key);
		}
		return null;
	}

	private static void download(String url, Bucket bucket, String key) {
		Thread thread = new Thread(() -> {
			NativeImage image = null;
			try {
				// локальные обложки (file:) лежат на диске уже в одном размере
				boolean local = fileUrl(url);
				String[] sizes = local ? new String[]{""} : bucket.sizes();
				for (String size : sizes) {
					byte[] bytes = local ? readFile(url) : readCache(url, size);
					if (bytes == null && !local) {
						bytes = fetch(CoverUrls.withSize(url, size));
						if (bytes != null) {
							writeCache(url, size, bytes);
						}
					}
					if (bytes == null) {
						continue;
					}
					try {
						image = decode(bytes);
						break;
					} catch (Exception error) {
						LOGGER.warn("discbox: обложка {} не декодировалась в размере {}: {}",
								url, size, error.toString());
					}
				}
				if (image == null) {
					throw new IllegalStateException("не удалось прочитать ни один размер");
				}
				NativeImage ready = image;
				image = null;
				Minecraft.getInstance().execute(() -> register(url, bucket, key, ready));
			} catch (Exception error) {
				if (image != null) {
					image.close();
				}
				PENDING.remove(key);
				LOGGER.warn("discbox: обложка не загрузилась ({}): {} — повтор через {} с",
						url, error.toString(), recordFailure(key) / 1000);
			}
		}, "discbox-cover");
		thread.setDaemon(true);
		thread.start();
	}

	/** Имя файла кэша: размер входит в ключ, у миниатюры своя картинка. */
	private static Path cacheFile(String url, String size) {
		return CACHE_DIR.resolve(Integer.toHexString((size + '|' + url).hashCode()) + ".img");
	}

	/** Байты из дискового кэша или {@code null}; давность обновляем для вытеснения. */
	private static byte[] readCache(String url, String size) {
		Path file = cacheFile(url, size);
		if (!Files.isRegularFile(file)) {
			return null;
		}
		try {
			byte[] bytes = Files.readAllBytes(file);
			Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
			return bytes;
		} catch (IOException error) {
			return null;
		}
	}

	/** Кладёт картинку в кэш; ошибки записи не должны мешать показу обложки. */
	private static void writeCache(String url, String size, byte[] bytes) {
		try {
			Files.createDirectories(CACHE_DIR);
			Path temp = Files.createTempFile(CACHE_DIR, "tmp-", ".part");
			Files.write(temp, bytes);
			Files.move(temp, cacheFile(url, size), StandardCopyOption.REPLACE_EXISTING);
			evictCovers();
		} catch (IOException error) {
			LOGGER.debug("discbox: обложка не сохранилась в кэш: {}", error.toString());
		}
	}

	/** Удаляет самые давние обложки, если файлов стало больше лимита. */
	private static void evictCovers() {
		List<Path> files;
		try (Stream<Path> stream = Files.list(CACHE_DIR)) {
			files = stream.filter(Files::isRegularFile)
					.sorted(Comparator.comparingLong(CoverArt::lastModified))
					.toList();
		} catch (IOException error) {
			return;
		}
		for (int index = 0; index <= files.size() - MAX_CACHED_COVERS; index++) {
			try {
				Files.deleteIfExists(files.get(index));
			} catch (IOException error) {
				LOGGER.debug("discbox: старая обложка не удалилась: {}", error.toString());
			}
		}
	}

	private static long lastModified(Path path) {
		try {
			return Files.getLastModifiedTime(path).toMillis();
		} catch (IOException error) {
			return 0L;
		}
	}

	/** Обложка из тега локального файла: {@code file:} — читаем с диска, а не по сети. */
	private static boolean fileUrl(String url) {
		return url.startsWith("file:");
	}

	private static byte[] readFile(String url) {
		try {
			return Files.readAllBytes(Path.of(URI.create(url)));
		} catch (Exception error) {
			LOGGER.debug("discbox: локальная обложка не прочиталась: {}", error.toString());
			return null;
		}
	}

	private static byte[] fetch(String url) {
		try {
			HttpRequest request = HttpRequest.newBuilder(URI.create(url))
					.header("User-Agent", USER_AGENT)
					// важно: никакого webp/avif — Minecraft читает только PNG/JPEG
					.header("Accept", "image/jpeg,image/png;q=0.9,*/*;q=0.1")
					.header("Accept-Language", "ru,en;q=0.8")
					.header("Referer", "https://music.yandex.ru/")
					.timeout(Duration.ofSeconds(20))
					.GET()
					.build();
			HttpResponse<byte[]> response = HTTP.send(request, HttpResponse.BodyHandlers.ofByteArray());
			if (response.statusCode() / 100 != 2) {
				LOGGER.debug("discbox: обложка ответила HTTP {}", response.statusCode());
				return null;
			}
			return response.body();
		} catch (Exception error) {
			LOGGER.debug("discbox: запрос обложки не удался: {}", error.toString());
			return null;
		}
	}

	/** PNG читаем напрямую, остальное (JPEG сервиса) переводим в PNG через ImageIO. */
	private static NativeImage decode(byte[] bytes) throws IOException {
		try {
			return NativeImage.read(bytes);
		} catch (IOException notPng) {
			BufferedImage source = ImageIO.read(new ByteArrayInputStream(bytes));
			if (source == null) {
				throw new IOException("не картинка (ожидались PNG/JPEG)");
			}
			ByteArrayOutputStream png = new ByteArrayOutputStream();
			ImageIO.write(source, "png", png);
			return NativeImage.read(png.toByteArray());
		}
	}

	/** Запоминает неудачу и возвращает паузу до повтора: 20с, 40с, … не больше 5 минут. */
	private static long recordFailure(String key) {
		Attempt previous = FAILED.get(key);
		int failures = previous == null ? 1 : previous.failures() + 1;
		long delay = Math.min(RETRY_MAX_MS, RETRY_BASE_MS << Math.min(failures - 1, 4));
		FAILED.put(key, new Attempt(failures, System.currentTimeMillis() + delay));
		return delay;
	}

	private static void register(String url, Bucket bucket, String key, NativeImage image) {
		try {
			// хеш включает размер: у крупной и мелкой обложки разные текстуры
			Identifier id = Identifier.fromNamespaceAndPath(DiscboxClient.MOD_ID,
					"cover/" + Integer.toHexString(key.hashCode()));
			Minecraft.getInstance().getTextureManager().register(id,
					new DynamicTexture(() -> "discbox cover", image));
			synchronized (LOCK) {
				bucket.cache().put(url, id);
				evict(bucket);
			}
			FAILED.remove(key);
			LOGGER.info("discbox: обложка загружена {}x{} ({})", image.getWidth(), image.getHeight(), id);
		} catch (Exception error) {
			image.close();
			LOGGER.warn("discbox: текстура обложки не зарегистрировалась: {} — повтор через {} с",
					error.toString(), recordFailure(key) / 1000);
		} finally {
			PENDING.remove(key);
		}
	}

	/** Освобождает самые давние текстуры набора, пока кэш не влезет в лимит. */
	private static void evict(Bucket bucket) {
		Iterator<Map.Entry<String, Identifier>> eldest = bucket.cache().entrySet().iterator();
		while (bucket.cache().size() > bucket.max() && eldest.hasNext()) {
			Minecraft.getInstance().getTextureManager().release(eldest.next().getValue());
			eldest.remove();
		}
	}
}
