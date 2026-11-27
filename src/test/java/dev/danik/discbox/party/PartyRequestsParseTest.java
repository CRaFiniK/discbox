package dev.danik.discbox.party;

import dev.danik.discbox.provider.MusicTrack;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Разбор ответа релея на /request: заявки идут в порядке прихода, а чужой или
 * битый JSON не должен ронять мод и не должен давать пустых строк в списке.
 */
class PartyRequestsParseTest {
	@Test
	void parsesRequestsInOrder() {
		String json = """
				{"requests":[
					{"id":2,"name":"Иван","track":{"providerId":"vk","id":"-1_2","albumId":"","title":"Первый","artists":"Гость","durationMs":120000,"artworkUrl":""}},
					{"id":5,"name":"Мария","track":{"providerId":"yandex","id":"42","title":"Второй","artists":"Хост","durationMs":90000}}
				]}""";
		List<Party.Request> requests = PartyRequests.parse(json);

		assertEquals(2, requests.size());
		assertEquals(2, requests.get(0).id());
		assertEquals("Иван", requests.get(0).name());
		MusicTrack first = requests.get(0).track();
		assertEquals("vk", first.providerId());
		assertEquals("-1_2", first.id());
		assertEquals("Первый", first.title());
		assertEquals("", first.albumId());
		assertEquals(120000L, first.durationMs());
		assertEquals("Мария", requests.get(1).name());
		assertEquals(90000L, requests.get(1).track().durationMs());
	}

	@Test
	void skipsBrokenEntries() {
		String json = "{\"requests\":[null,{},{\"id\":1},{\"id\":2,\"name\":\"Пусто\",\"track\":{\"title\":\"без id\"}}]}";
		assertTrue(PartyRequests.parse(json).isEmpty());
	}

	@Test
	void toleratesForeignBodies() {
		assertTrue(PartyRequests.parse("не json").isEmpty());
		assertTrue(PartyRequests.parse("{\"ok\":true}").isEmpty());
	}
}
