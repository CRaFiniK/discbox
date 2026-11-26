package dev.danik.discbox.config;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.danik.discbox.provider.MusicTrack;
import net.fabricmc.loader.api.FabricLoader;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

/**
 * Избранное: лайкнутые треки лежат локально в {@code config/discbox-favorites.json},
 * поэтому список не зависит от того, что сервис успел отдать в этот раз.
 */
public final class Favorites {
	private static final Logger LOGGER = LoggerFactory.getLogger("discbox");
	private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
	private static final String FILE = "discbox-favorites.json";

	private static List<MusicTrack> tracks;

	private Favorites() {
	}

	public static synchronized List<MusicTrack> all() {
		ensureLoaded();
		return List.copyOf(tracks);
	}

	public static synchronized boolean contains(MusicTrack track) {
		if (track == null) {
			return false;
		}
		ensureLoaded();
		for (MusicTrack liked : tracks) {
			if (same(liked, track)) {
				return true;
			}
		}
		return false;
	}

	/** Ставит/снимает лайк. Возвращает {@code true}, если трек теперь в избранном. */
	public static synchronized boolean toggle(MusicTrack track) {
		if (track == null) {
			return false;
		}
		ensureLoaded();
		for (int i = 0; i < tracks.size(); i++) {
			if (same(tracks.get(i), track)) {
				tracks.remove(i);
				save();
				return false;
			}
		}
		tracks.add(0, track);
		save();
		return true;
	}

	private static boolean same(MusicTrack first, MusicTrack second) {
		return first != null && second != null
				&& first.providerId().equals(second.providerId())
				&& first.id().equals(second.id());
	}

	private static Path path() {
		return FabricLoader.getInstance().getConfigDir().resolve(FILE);
	}

	private static void ensureLoaded() {
		if (tracks != null) {
			return;
		}
		tracks = new ArrayList<>();
		Path file = path();
		if (!Files.exists(file)) {
			return;
		}
		try {
			MusicTrack[] parsed = GSON.fromJson(Files.readString(file, StandardCharsets.UTF_8), MusicTrack[].class);
			if (parsed == null) {
				return;
			}
			for (MusicTrack track : parsed) {
				if (track != null && track.id() != null && !track.id().isBlank()) {
					tracks.add(track);
				}
			}
		} catch (Exception error) {
			// повреждённый файл — начинаем с пустого избранного, но не молчим об этом
			LOGGER.warn("discbox: избранное не прочиталось: {}", error.toString());
		}
	}

	private static void save() {
		try {
			Path file = path();
			Files.createDirectories(file.getParent());
			Files.writeString(file, GSON.toJson(tracks), StandardCharsets.UTF_8);
		} catch (IOException error) {
			LOGGER.warn("discbox: избранное не сохранилось: {}", error.toString());
		}
	}
}
