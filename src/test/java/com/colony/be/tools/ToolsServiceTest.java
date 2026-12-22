package com.colony.be.tools;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.colony.be.identity.ToolSignedIn;
import com.colony.be.tools.internal.ToolSignIn;
import com.colony.be.tools.internal.ToolSignInRepository;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class ToolsServiceTest {

	final ToolSignInRepository repo = mock(ToolSignInRepository.class);
	final Tool cache = new Tool("cache", "Cache", "Planner", "https://cache.example", "available");
	final ToolsService service = new ToolsService(new ToolsProperties(List.of(cache)), repo);
	final UUID userId = UUID.randomUUID();

	static ToolSignIn signIn(String toolId, Instant first, Instant last) {
		var s = mock(ToolSignIn.class);
		when(s.getToolId()).thenReturn(toolId);
		when(s.getFirstSignedInAt()).thenReturn(first);
		when(s.getLastSignedInAt()).thenReturn(last);
		return s;
	}

	@Test
	void catalogueComesFromConfig() {
		assertEquals(List.of(cache), service.catalogue());
		assertEquals(List.of(), new ToolsService(new ToolsProperties(null), repo).catalogue());
	}

	@Test
	void signedInJoinsCatalogueAndKeepsToolsThatLeftIt() {
		var first = Instant.parse("2026-12-01T00:00:00Z");
		var last = Instant.parse("2026-12-20T00:00:00Z");
		var rows = List.of(signIn("cache", first, last), signIn("gone", first, first));
		when(repo.findByUserIdOrderByLastSignedInAtDesc(userId)).thenReturn(rows);

		var result = service.signedIn(userId);

		assertEquals(new ToolSignInResponse("cache", "Cache", "https://cache.example", first, last), result.get(0));
		assertEquals("gone", result.get(1).id());
		assertNull(result.get(1).name());
		assertNull(result.get(1).url());
	}

	@Test
	void signInEventIsRecorded() {
		var at = Instant.now();
		service.on(new ToolSignedIn(userId, "cache", at));
		verify(repo).record(userId, "cache", at);
	}
}
