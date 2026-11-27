package dev.danik.discbox.audio;

import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.FileTime;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;

/**
 * Дисковый кэш скачанных треков: повторное включение не требует сети, а
 * предзагрузка переживает перезапуск игры. Кэш ограничен по числу файлов и
 * объёму — самые старые удаляются.
 *
 * <p>Файлы лежат в {@code <game>/discbox-cache}, имя — «сервис-идентификатор».</p>
 */
public final class AudioCache {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final int MAX_FILES = 40;
	private static final long MAX_BYTES = 300L * 1024 * 1024;

	private static AudioCache instance;

	private final Path dir = FabricLoader.getInstance().getGameDir().resolve("discbox-cache");

	public static AudioCache get() {
		if (instance == null) {
			instance = new AudioCache();
		}
		return instance;
	}

	private AudioCache() {
	}

	/** Байты из кэша или {@code null}, если файла нет. */
	public byte[] get(String key) {
		Path file = file(key);
		if (!Files.isRegularFile(file)) {
			return null;
		}
		try {
			byte[] bytes = Files.readAllBytes(file);
			// трогаем файл, чтобы LRU-вытеснение не удалило только что сыгранное
			Files.setLastModifiedTime(file, FileTime.fromMillis(System.currentTimeMillis()));
			return bytes;
		} catch (IOException error) {
			LOGGER.warn("discbox: кэш не прочитался ({}): {}", file.getFileName(), error.toString());
			return null;
		}
	}

	/** Кладёт трек в кэш; ошибки записи не должны ломать воспроизведение. */
	public void put(String key, byte[] bytes) {
		if (bytes == null || bytes.length == 0) {
			return;
		}
		try {
			Files.createDirectories(dir);
			Path temp = Files.createTempFile(dir, "tmp-", ".part");
			Files.write(temp, bytes);
			Files.move(temp, file(key), StandardCopyOption.REPLACE_EXISTING);
			evict();
		} catch (IOException error) {
			LOGGER.warn("discbox: трек не сохранился в кэш: {}", error.toString());
		}
	}

	/** Сколько файлов сейчас в кэше. */
	public int count() {
		return listFiles().size();
	}

	/** Сколько байт занимает кэш. */
	public long bytes() {
		return listFiles().stream().mapToLong(AudioCache::size).sum();
	}

	/** Удаляет весь кэш: следующий запуск трека снова пойдёт в сеть. */
	public void clear() {
		for (Path file : listFiles()) {
			try {
				Files.deleteIfExists(file);
			} catch (IOException error) {
				LOGGER.debug("discbox: файл кэша не удалился: {}", error.toString());
			}
		}
	}

	/** Файлы кэша без недописанных «.part». */
	private List<Path> listFiles() {
		if (!Files.isDirectory(dir)) {
			return List.of();
		}
		try (Stream<Path> stream = Files.list(dir)) {
			return stream.filter(Files::isRegularFile)
					.filter(path -> !path.getFileName().toString().endsWith(".part"))
					.toList();
		} catch (IOException error) {
			LOGGER.warn("discbox: не удалось посмотреть кэш: {}", error.toString());
			return List.of();
		}
	}

	private Path file(String key) {
		return dir.resolve(key.replaceAll("[^a-zA-Z0-9._-]", "_") + ".mp3");
	}

	/** Удаляет самые старые файлы, пока кэш не влезет в лимиты. */
	private void evict() {
		List<Path> files;
		try (Stream<Path> stream = Files.list(dir)) {
			files = stream.filter(Files::isRegularFile)
					.filter(path -> !path.getFileName().toString().endsWith(".part"))
					.sorted(Comparator.comparingLong(AudioCache::lastModified))
					.toList();
		} catch (IOException error) {
			LOGGER.warn("discbox: не удалось посмотреть кэш: {}", error.toString());
			return;
		}

		long total = files.stream().mapToLong(AudioCache::size).sum();
		int count = files.size();
		for (Path file : files) {
			if (count <= MAX_FILES && total <= MAX_BYTES) {
				return;
			}
			long bytes = size(file);
			try {
				if (Files.deleteIfExists(file)) {
					count--;
					total -= bytes;
				}
			} catch (IOException error) {
				LOGGER.debug("discbox: старый файл кэша не удалился: {}", error.toString());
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

	private static long size(Path path) {
		try {
			return Files.size(path);
		} catch (IOException error) {
			return 0L;
		}
	}
}
