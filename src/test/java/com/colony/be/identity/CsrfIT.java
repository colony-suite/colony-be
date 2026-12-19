package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.test.context.SpringBootTest;

/**
 * Over real HTTP, unlike MockMvc: a rejected request is forwarded to /error by the servlet container,
 * which once turned every CSRF 403 into a misleading 401.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
class CsrfIT {

	@Value("${local.server.port}")
	int port;

	HttpResponse<String> send(HttpRequest.Builder b) throws Exception {
		return HttpClient.newHttpClient().send(b.build(), HttpResponse.BodyHandlers.ofString());
	}

	@Test
	void postWithoutCsrfIsJson403NotMasked401() throws Exception {
		var res = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/signup"))
				.header("Content-Type", "application/json")
				.POST(HttpRequest.BodyPublishers.ofString("{}")));
		assertEquals(403, res.statusCode());
		assertEquals("{\"error\":\"forbidden\"}", res.body());
	}

	@Test
	void protectedEndpointWithoutLoginIsStill401() throws Exception {
		var res = send(HttpRequest.newBuilder(URI.create("http://localhost:" + port + "/api/auth/me")).GET());
		assertEquals(401, res.statusCode());
		assertEquals("{\"error\":\"unauthorized\"}", res.body());
	}
}
