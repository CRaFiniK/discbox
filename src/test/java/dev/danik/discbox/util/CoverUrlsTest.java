package dev.danik.discbox.util;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;

class CoverUrlsTest {
	@Test
	void replacesPlaceholder() {
		assertEquals("https://avatars.yandex.net/get-music-content/1/hash/200x200",
				CoverUrls.withSize("https://avatars.yandex.net/get-music-content/1/hash/%%", "200x200"));
	}

	@Test
	void replacesExistingSize() {
		assertEquals("https://avatars.yandex.net/get-music-content/1/hash/50x50",
				CoverUrls.withSize("https://avatars.yandex.net/get-music-content/1/hash/400x400", "50x50"));
	}

	@Test
	void replacesOrig() {
		assertEquals("https://avatars.yandex.net/get-music-content/1/hash/50x50",
				CoverUrls.withSize("https://avatars.yandex.net/get-music-content/1/hash/orig", "50x50"));
	}

	@Test
	void appendsSizeWhenMissing() {
		assertEquals("https://example.com/cover/200x200", CoverUrls.withSize("https://example.com/cover", "200x200"));
	}

	@Test
	void keepsSingleSlashWhenAppending() {
		assertEquals("https://example.com/cover/200x200", CoverUrls.withSize("https://example.com/cover/", "200x200"));
	}

	@Test
	void handlesEmptyUrl() {
		assertEquals("", CoverUrls.withSize("", "200x200"));
		assertEquals("", CoverUrls.withSize(null, "200x200"));
	}
}
