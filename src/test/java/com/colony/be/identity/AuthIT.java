package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class AuthIT {

	static final String PASSWORD = "Passw0rd!";

	@Autowired
	MockMvc mvc;

	static MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder b) {
		return b.cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t");
	}

	String signup() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, PASSWORD))).andExpect(status().isCreated());
		return email;
	}

	ResultActions login(String email, String password, boolean keep) throws Exception {
		return mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s","keepLoggedIn":%s}
				""".formatted(email, password, keep)));
	}

	ResultActions refresh(String refreshToken) throws Exception {
		return mvc.perform(csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", refreshToken)));
	}

	static String value(ResultActions r, String name) {
		return r.andReturn().getResponse().getCookie(name).getValue();
	}

	static void expectSessionCookies(ResultActions r) throws Exception {
		r.andExpect(cookie().httpOnly("access_token", true))
				.andExpect(cookie().secure("access_token", true))
				.andExpect(cookie().sameSite("access_token", "Lax"))
				.andExpect(cookie().path("access_token", "/"))
				.andExpect(cookie().maxAge("access_token", 15 * 60))
				.andExpect(cookie().httpOnly("refresh_token", true))
				.andExpect(cookie().secure("refresh_token", true))
				.andExpect(cookie().sameSite("refresh_token", "Lax"))
				.andExpect(cookie().path("refresh_token", "/api/auth"));
	}

	static void expectClearedCookies(ResultActions r) throws Exception {
		r.andExpect(cookie().maxAge("access_token", 0)).andExpect(cookie().maxAge("refresh_token", 0));
	}

	@Test
	void loginSetsCookiesAndAccessCookieUnlocksMe() throws Exception {
		var email = signup();
		var res = login(email.toUpperCase(), PASSWORD, false).andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.accessToken").doesNotExist())
				.andExpect(cookie().maxAge("refresh_token", -1)); // session cookie without keepLoggedIn
		expectSessionCookies(res);

		mvc.perform(get("/api/auth/me").cookie(new Cookie("access_token", value(res, "access_token"))))
				.andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
	}

	/** A logged-in request must leave the XSRF-TOKEN cookie alone, or the browser's next POST is a 403. */
	@Test
	void loggedInRequestKeepsCsrfCookie() throws Exception {
		var access = value(login(signup(), PASSWORD, false).andExpect(status().isOk()), "access_token");
		mvc.perform(csrf(get("/api/auth/me")).cookie(new Cookie("access_token", access)))
				.andExpect(status().isOk())
				.andExpect(cookie().doesNotExist("XSRF-TOKEN"));
	}

	@Test
	void keepLoggedInGivesThirtyDayRefreshCookie() throws Exception {
		login(signup(), PASSWORD, true).andExpect(status().isOk())
				.andExpect(cookie().maxAge("refresh_token", 30 * 24 * 60 * 60));
	}

	@Test
	void wrongPasswordAndUnknownEmailGiveSameGeneric401() throws Exception {
		var email = signup();
		login(email, "Wr0ng-pass!", false).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.error").value("invalid_credentials"))
				.andExpect(cookie().doesNotExist("access_token"));
		login(UUID.randomUUID() + "@example.com", PASSWORD, false).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.error").value("invalid_credentials"));
	}

	@Test
	void failedLoginsAreRateLimited() throws Exception {
		var email = signup();
		for (int i = 0; i < 5; i++) {
			login(email, "Wr0ng-pass!", false).andExpect(status().isUnauthorized());
		}
		// blocked even with the right password until the window passes
		login(email, PASSWORD, false).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.error").value("too_many_attempts"));
	}

	@Test
	void missingFieldsAreBadRequest() throws Exception {
		mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"\"}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("validation_failed"))
				.andExpect(jsonPath("$.fields.email").exists())
				.andExpect(jsonPath("$.fields.password").exists());
	}

	@Test
	void keepLoggedInIsOptionalAndMalformedJsonKeepsErrorShape() throws Exception {
		var email = signup();
		mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, PASSWORD)))
				.andExpect(status().isOk()).andExpect(cookie().maxAge("refresh_token", -1));
		mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("{not json"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
	}

	@Test
	void loginWithoutCsrfIsForbidden() throws Exception {
		mvc.perform(post("/api/auth/login").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.error").value("forbidden"));
	}

	@Test
	void forgedAccessCookieIsUnauthorized() throws Exception {
		mvc.perform(get("/api/auth/me").cookie(new Cookie("access_token", "not-a-jwt")))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
	}

	@Test
	void refreshRotatesAndReuseRevokesFamily() throws Exception {
		var first = value(login(signup(), PASSWORD, true), "refresh_token");

		var rotated = refresh(first).andExpect(status().isNoContent());
		expectSessionCookies(rotated);
		var second = value(rotated, "refresh_token");
		assertNotEquals(first, second);

		// replaying the old token is theft: 401, cookies cleared, and the newer token dies too
		expectClearedCookies(refresh(first).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized")));
		refresh(second).andExpect(status().isUnauthorized());
	}

	@Test
	void refreshWithoutOrWithUnknownCookieIsUnauthorized() throws Exception {
		expectClearedCookies(mvc.perform(csrf(post("/api/auth/refresh"))).andExpect(status().isUnauthorized()));
		refresh("unknown").andExpect(status().isUnauthorized());
	}

	@Test
	void refreshWithoutCsrfIsForbidden() throws Exception {
		mvc.perform(post("/api/auth/refresh").cookie(new Cookie("refresh_token", "x"))).andExpect(status().isForbidden());
	}

	@Test
	void logoutRevokesRefreshTokenAndClearsCookies() throws Exception {
		var token = value(login(signup(), PASSWORD, false), "refresh_token");
		expectClearedCookies(mvc.perform(csrf(post("/api/auth/logout")).cookie(new Cookie("refresh_token", token)))
				.andExpect(status().isNoContent()));
		refresh(token).andExpect(status().isUnauthorized());
		// logging out again without a cookie is harmless
		mvc.perform(csrf(post("/api/auth/logout"))).andExpect(status().isNoContent());
	}

	@Test
	void logoutWithoutCsrfIsForbidden() throws Exception {
		mvc.perform(post("/api/auth/logout")).andExpect(status().isForbidden());
	}
}
