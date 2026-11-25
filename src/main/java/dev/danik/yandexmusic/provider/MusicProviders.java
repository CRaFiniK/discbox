package dev.danik.yandexmusic.provider;

import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.Map;

/** Реестр доступных музыкальных сервисов. */
public final class MusicProviders {
	private static final Map<String, MusicProvider> REGISTRY = new LinkedHashMap<>();

	private MusicProviders() {
	}

	public static void register(MusicProvider provider) {
		REGISTRY.put(provider.id(), provider);
	}

	public static MusicProvider byId(String id) {
		return id == null ? null : REGISTRY.get(id);
	}

	public static Collection<MusicProvider> all() {
		return REGISTRY.values();
	}

	/** Первый зарегистрированный сервис (по умолчанию — Яндекс Музыка). */
	public static MusicProvider primary() {
		return REGISTRY.values().stream().findFirst().orElse(null);
	}
}
