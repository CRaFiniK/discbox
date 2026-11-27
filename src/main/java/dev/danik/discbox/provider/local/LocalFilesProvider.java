package dev.danik.discbox.provider.local;

import dev.danik.discbox.config.DiscboxConfig;
import dev.danik.discbox.config.Favorites;
import dev.danik.discbox.provider.MusicProvider;
import dev.danik.discbox.provider.MusicTrack;
import dev.danik.discbox.provider.Playlist;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.stream.Stream;

/**
 * Локальные файлы: MP3 из папки {@code <game>/music} (или любой указанной).
 *
 * <p>Папки внутри становятся «плейлистами» в библиотеке, поиск идёт по тегам и
 * имени файла, «волна» — перемешанная библиотека. Обложки берутся из ID3-тегов
 * и выгружаются в {@code <game>/discbox-covers}, поэтому их читает тот же
 * загрузчик обложек, что и для сетевых сервисов.</p>
 *
 * <p>Декодер мода — MP3 (JLayer), поэтому другие форматы (m4a, flac, ogg) в
 * список не попадают.</p>
 */
public final class LocalFilesProvider implements MusicProvider {
	public static final String ID = "local";
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final int PAGE = 40;
	private static final int WAVE_SIZE = 40;
	/** Глубина обхода папок: библиотека, разложенная по папкам, но не бесконечно. */
	private static final int MAX_DEPTH = 8;
	/** Префикс плейлиста из m3u-файла: по нему id отличается от папки. */
	private static final String M3U_PREFIX = "m3u:";

	private final ExecutorService io = Executors.newSingleThreadExecutor(task -> {
		Thread thread = new Thread(task, "discbox-local");
		thread.setDaemon(true);
		return thread;
	});
	private final Path defaultFolder = FabricLoader.getInstance().getGameDir().resolve("music");
	private final Path coversDir = FabricLoader.getInstance().getGameDir().resolve("discbox-covers");

	private volatile Path folder;
	private volatile List<Entry> library = List.of();
	/** Когда библиотека сканировалась: папка могла измениться с тех пор. */
	private volatile long scannedAt;

	private record Entry(Path file, MusicTrack track) {
	}

	public LocalFilesProvider() {
		folder = resolve(DiscboxConfig.get().tokens.get(ID));
		createFolder();
	}

	// ---------------------------------------------------------------- контракт

	@Override
	public String id() {
		return ID;
	}

	@Override
	public String displayName() {
		return "Локальные файлы";
	}

	// ---------------------------------------------------------------- подписи

	/** У папки нет рекомендаций: кнопка просто перемешивает файлы. */
	@Override
	public String waveKey() {
		return "discbox.button.local.wave";
	}

	@Override
	public String waveLoadingKey() {
		return "discbox.wave.local.loading";
	}

	@Override
	public String waveEmptyKey() {
		return "discbox.wave.local.empty";
	}

	@Override
	public String waveLoadedKey() {
		return "discbox.wave.local.loaded";
	}

	/** В библиотеке вместо плейлистов сервиса — папки с файлами. */
	@Override
	public String libraryKey() {
		return "discbox.button.local.library";
	}

	@Override
	public String likedKey() {
		return "discbox.library.local.liked";
	}

	@Override
	public String credentialKey() {
		return "discbox.button.local.credentials";
	}

	@Override
	public String credentialFieldKey() {
		return "discbox.field.local.folder";
	}

	@Override
	public String setupKey() {
		return "discbox.need.folder";
	}

	@Override
	public String emptyKey() {
		return "discbox.list.empty.local";
	}

	@Override
	public boolean isAuthorized() {
		return Files.isDirectory(folder);
	}

	@Override
	public String credential() {
		return folder.toString();
	}

	@Override
	public CompletableFuture<String> authorize(String credential) {
		Path target = resolve(credential);
		if (!Files.isDirectory(target)) {
			try {
				Files.createDirectories(target);
			} catch (IOException error) {
				return CompletableFuture.failedFuture(new IOException(
						"Не удалось открыть папку " + target + ": " + error.getMessage()));
			}
		}
		folder = target;
		library = List.of();
		scannedAt = 0;
		DiscboxConfig config = DiscboxConfig.get();
		config.tokens.put(ID, target.toString());
		config.provider = ID;
		config.save();
		return CompletableFuture.supplyAsync(() -> {
			scan(true);
			return target.toString();
		}, io);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query) {
		return search(query, 0);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> search(String query, int page) {
		String needle = query == null ? "" : query.trim().toLowerCase();
		return CompletableFuture.supplyAsync(() -> {
			ensureScanned();
			List<MusicTrack> matches = new ArrayList<>();
			for (Entry entry : library) {
				MusicTrack track = entry.track();
				if (needle.isEmpty()
						|| track.title().toLowerCase().contains(needle)
						|| track.artists().toLowerCase().contains(needle)) {
					matches.add(track);
				}
			}
			int from = Math.max(0, page) * PAGE;
			if (from >= matches.size()) {
				return List.<MusicTrack>of();
			}
			return List.copyOf(matches.subList(from, Math.min(matches.size(), from + PAGE)));
		}, io);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> personalWave() {
		return CompletableFuture.supplyAsync(() -> {
			ensureScanned();
			List<MusicTrack> copy = new ArrayList<>();
			for (Entry entry : library) {
				copy.add(entry.track());
			}
			Collections.shuffle(copy);
			return List.copyOf(copy.subList(0, Math.min(WAVE_SIZE, copy.size())));
		}, io);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> moreWave(List<MusicTrack> played) {
		return personalWave();
	}

	@Override
	public CompletableFuture<byte[]> loadAudio(MusicTrack track) {
		Path file = folder.resolve(track.id());
		return CompletableFuture.supplyAsync(() -> {
			try {
				return Files.readAllBytes(file);
			} catch (IOException error) {
				throw new CompletionException(new IOException("Файл не читается: " + file.getFileName()));
			}
		}, io);
	}

	@Override
	public boolean cacheAudio() {
		return false;
	}

	/** Папки библиотеки как плейлисты; корень показываем, только если в нём есть треки. */
	@Override
	public CompletableFuture<List<Playlist>> playlists() {
		return CompletableFuture.supplyAsync(() -> {
			ensureScanned();
			List<Playlist> list = new ArrayList<>(m3uPlaylists());
			// папки идут после плейлистов: у m3u порядок треков задан автором
			Map<String, Integer> counts = new LinkedHashMap<>();
			for (Entry entry : library) {
				counts.merge(entry.track().albumId(), 1, Integer::sum);
			}
			counts.forEach((album, count) -> list.add(new Playlist(album, albumName(album), count)));
			return List.copyOf(list);
		}, io);
	}

	@Override
	public CompletableFuture<List<MusicTrack>> playlistTracks(String playlistId) {
		return CompletableFuture.supplyAsync(() -> {
			ensureScanned();
			if (playlistId != null && playlistId.startsWith(M3U_PREFIX)) {
				return m3uTracks(playlistId.substring(M3U_PREFIX.length()));
			}
			List<MusicTrack> tracks = new ArrayList<>();
			for (Entry entry : library) {
				if (entry.track().albumId().equals(playlistId)) {
					tracks.add(entry.track());
				}
			}
			return List.copyOf(tracks);
		}, io);
	}

	/** «Мне нравится» у файлов — избранное мода: сервиса, где ставить лайк, нет. */
	@Override
	public CompletableFuture<List<MusicTrack>> likedTracks() {
		return CompletableFuture.completedFuture(Favorites.all());
	}

	// ---------------------------------------------------------------- папка и сканирование

	private Path resolve(String value) {
		if (value == null || value.isBlank()) {
			return defaultFolder;
		}
		try {
			return Path.of(value.trim()).toAbsolutePath().normalize();
		} catch (InvalidPathException error) {
			return defaultFolder;
		}
	}

	private void createFolder() {
		try {
			Files.createDirectories(folder);
		} catch (IOException error) {
			LOGGER.warn("discbox: папка музыки недоступна ({}): {}", folder, error.toString());
		}
	}

	/** Сканирует библиотеку, если её ещё не читали или папку изменили. */
	private void ensureScanned() {
		if (scannedAt > 0 && !changedSinceScan()) {
			return;
		}
		scan(false);
	}

	private boolean changedSinceScan() {
		try {
			return Files.getLastModifiedTime(folder).toMillis() > scannedAt;
		} catch (IOException error) {
			return true;
		}
	}

	private synchronized void scan(boolean force) {
		if (!force && scannedAt > 0 && !changedSinceScan()) {
			return;
		}
		Path root = folder;
		List<Entry> found = new ArrayList<>();
		if (Files.isDirectory(root)) {
			try (Stream<Path> walk = Files.walk(root, MAX_DEPTH)) {
				walk.filter(Files::isRegularFile)
						.filter(path -> path.getFileName().toString().toLowerCase().endsWith(".mp3"))
						.sorted()
						.forEach(path -> {
							MusicTrack track = track(root, path);
							if (track != null) {
								found.add(new Entry(path, track));
							}
						});
			} catch (Exception error) {
				LOGGER.warn("discbox: папка музыки не прочиталась ({}): {}", root, error.toString());
			}
		}
		found.sort(Comparator.comparing(entry -> entry.track().displayLine(), String.CASE_INSENSITIVE_ORDER));
		library = List.copyOf(found);
		scannedAt = System.currentTimeMillis();
		LOGGER.info("discbox: локальная библиотека — {} MP3 в {}", library.size(), root);
	}

	private MusicTrack track(Path root, Path file) {
		String relative;
		try {
			relative = root.relativize(file).toString().replace('\\', '/');
		} catch (IllegalArgumentException error) {
			return null;
		}
		if (relative.isEmpty()) {
			return null;
		}

		LocalTags.Tags tags;
		try {
			tags = LocalTags.read(file);
		} catch (IOException error) {
			tags = new LocalTags.Tags("", "", 0, null);
		}

		String title = tags.title();
		if (title.isBlank()) {
			String name = file.getFileName().toString();
			int dot = name.lastIndexOf('.');
			title = dot > 0 ? name.substring(0, dot) : name;
		}
		String album = relative.contains("/") ? relative.substring(0, relative.lastIndexOf('/')) : ".";
		String artwork = tags.cover() == null ? "" : saveCover(relative, tags.cover());
		return new MusicTrack(ID, relative, album, title, tags.artist(), tags.durationMs(), artwork);
	}

	/** Обложка из тега: кладём файлом, дальше её грузит общий загрузчик обложек. */
	private String saveCover(String relative, byte[] image) {
		boolean png = image.length > 8 && (image[0] & 0xFF) == 0x89 && image[1] == 'P' && image[2] == 'N';
		Path target = coversDir.resolve(Integer.toHexString(relative.hashCode()) + "." + (png ? "png" : "jpg"));
		try {
			if (!Files.exists(target)) {
				Files.createDirectories(coversDir);
				Files.write(target, image);
			}
			return target.toUri().toString();
		} catch (IOException error) {
			LOGGER.debug("discbox: обложка локального файла не сохранилась: {}", error.toString());
			return "";
		}
	}

	/** m3u-файлы папки как плейлисты: путь хранится в id с префиксом. */
	private List<Playlist> m3uPlaylists() {
		Path root = folder;
		if (!Files.isDirectory(root)) {
			return List.of();
		}
		List<Playlist> list = new ArrayList<>();
		try (Stream<Path> walk = Files.walk(root, MAX_DEPTH)) {
			walk.filter(Files::isRegularFile)
					.filter(LocalFilesProvider::isPlaylist)
					.sorted()
					.forEach(path -> list.add(new Playlist(M3U_PREFIX + relative(root, path),
							stripExtension(path.getFileName().toString()), m3uEntries(root, path).size())));
		} catch (Exception error) {
			LOGGER.warn("discbox: m3u-плейлисты не прочитались ({}): {}", root, error.toString());
		}
		return list;
	}

	/** Треки из m3u по относительному пути файла плейлиста. */
	private List<MusicTrack> m3uTracks(String relative) {
		Path root = folder;
		Path file = root.resolve(relative).normalize();
		if (!Files.isRegularFile(file)) {
			return List.of();
		}
		List<MusicTrack> tracks = new ArrayList<>();
		for (Path wanted : m3uEntries(root, file)) {
			for (Entry entry : library) {
				if (entry.file().equals(wanted)) {
					tracks.add(entry.track());
					break;
				}
			}
		}
		return List.copyOf(tracks);
	}

	/**
	 * Строки m3u: пути относительны папки плейлиста, абсолютные тоже понимаются.
	 * Комментарии (#EXTINF и прочее) и пустые строки пропускаются, несуществующие
	 * файлы — тоже: плейлист мог переехать вместе с частью музыки.
	 */
	private static List<Path> m3uEntries(Path root, Path file) {
		List<Path> found = new ArrayList<>();
		Path base = file.getParent() == null ? root : file.getParent();
		List<String> lines;
		try {
			lines = Files.readAllLines(file, StandardCharsets.UTF_8);
		} catch (IOException error) {
			LOGGER.warn("discbox: плейлист не прочитался ({}): {}", file.getFileName(), error.toString());
			return found;
		}
		for (String raw : lines) {
			String line = raw.trim();
			if (line.isEmpty() || line.startsWith("#")) {
				continue;
			}
			try {
				Path path = Path.of(line);
				if (!path.isAbsolute()) {
					path = base.resolve(path);
				}
				Path absolute = path.toAbsolutePath().normalize();
				if (Files.isRegularFile(absolute)) {
					found.add(absolute);
				}
			} catch (InvalidPathException ignored) {
				// битая строка плейлиста — пропускаем
			}
		}
		return found;
	}

	private static boolean isPlaylist(Path path) {
		String name = path.getFileName().toString().toLowerCase();
		return name.endsWith(".m3u") || name.endsWith(".m3u8");
	}

	private static String stripExtension(String name) {
		int dot = name.lastIndexOf('.');
		return dot > 0 ? name.substring(0, dot) : name;
	}

	private static String relative(Path root, Path file) {
		return root.relativize(file).toString().replace('\\', '/');
	}

	/** Название «плейлиста»: путь папки внутри библиотеки. */
	private String albumName(String album) {
		if (".".equals(album)) {
			Path name = folder.getFileName();
			return name == null ? folder.toString() : name.toString();
		}
		int slash = album.lastIndexOf('/');
		return slash < 0 ? album : album.substring(slash + 1);
	}
}
