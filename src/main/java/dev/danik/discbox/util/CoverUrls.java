package dev.danik.discbox.util;

/** Ссылки на обложки: сервис отдаёт шаблон, в него подставляем нужный размер. */
public final class CoverUrls {
	private CoverUrls() {
	}

	/**
	 * Ссылка ровно на нужный размер. У avatars размер — последний сегмент:
	 * {@code .../hash/%%} или {@code .../hash/400x400}. Поэтому «%%» заменяем,
	 * готовый размер (в том числе {@code orig}) подменяем, а если размера нет —
	 * дописываем его. Полноразмерную картинку не запрашиваем никогда.
	 */
	public static String withSize(String url, String size) {
		if (url == null || url.isBlank()) {
			return "";
		}
		if (url.contains("%%")) {
			return url.replace("%%", size);
		}
		if (url.matches(".*/(\\d+x\\d+|orig)$")) {
			return url.replaceFirst("/(\\d+x\\d+|orig)$", "/" + size);
		}
		return (url.endsWith("/") ? url : url + "/") + size;
	}
}
