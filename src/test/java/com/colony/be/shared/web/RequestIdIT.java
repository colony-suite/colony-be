package com.colony.be.shared.web;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.core.task.AsyncTaskExecutor;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class RequestIdIT {

	@Autowired
	MockMvc mvc;

	@Autowired
	AsyncTaskExecutor applicationTaskExecutor; // runs @Async and @ApplicationModuleListener

	@Test
	void generatesIdWhenMissing() throws Exception {
		String id = mvc.perform(get("/actuator/health"))
				.andExpect(status().isOk())
				.andReturn().getResponse().getHeader("X-Request-Id");
		UUID.fromString(id);
	}

	@Test
	void echoesValidId() throws Exception {
		String id = "it-" + UUID.randomUUID();
		mvc.perform(get("/actuator/health").header("X-Request-Id", id))
				.andExpect(status().isOk())
				.andExpect(header().string("X-Request-Id", id));
	}

	@Test
	void replacesInvalidId() throws Exception {
		String bad = "x".repeat(65);
		String id = mvc.perform(get("/actuator/health").header("X-Request-Id", bad))
				.andExpect(status().isOk())
				.andReturn().getResponse().getHeader("X-Request-Id");
		assertNotEquals(bad, id);
		UUID.fromString(id);
	}

	@Test
	void unauthorizedResponseStillCarriesId() throws Exception {
		mvc.perform(get("/api/account/me").header("X-Request-Id", "unauth-1"))
				.andExpect(status().isUnauthorized())
				.andExpect(header().string("X-Request-Id", "unauth-1"));
	}

	@Test
	void asyncListenersKeepTheRequestId() throws Exception {
		MDC.put("requestId", "async-1");
		try {
			var seen = applicationTaskExecutor.submit(() -> MDC.get("requestId"));
			assertEquals("async-1", seen.get());
		} finally {
			MDC.clear();
		}
	}
}
