package com.colony.be.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.security.test.web.servlet.request.SecurityMockMvcRequestPostProcessors.httpBasic;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import com.nimbusds.jose.jwk.JWKSet;
import jakarta.servlet.http.Cookie;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.Base64;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.web.util.UriComponentsBuilder;

/** A tool (the Cache client) going through the full code + PKCE flow against the real chain and database. */
@SpringBootTest
@AutoConfigureMockMvc
class OidcFlowIT {

	static final String CLIENT = "cache";
	static final String SECRET = "test-secret";
	static final String REDIRECT = "http://localhost:8081/callback";
	static final String POST_LOGOUT = "http://localhost:8081/";
	static final String ISSUER = "http://localhost:8080";

	@DynamicPropertySource
	static void clientSecret(DynamicPropertyRegistry r) {
		r.add("spring.security.oauth2.authorizationserver.client.cache.registration.client-secret",
				() -> new BCryptPasswordEncoder().encode(SECRET));
	}

	@Autowired
	MockMvc mvc;

	record Session(String email, String accessCookie) {
	}

	Session login() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		mvc.perform(AuthIT.csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, AuthIT.PASSWORD))).andExpect(status().isCreated());
		var res = mvc.perform(AuthIT.csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s"}
				""".formatted(email, AuthIT.PASSWORD))).andExpect(status().isOk()).andReturn();
		return new Session(email, res.getResponse().getCookie("access_token").getValue());
	}

	static String challenge(String verifier) throws Exception {
		var hash = MessageDigest.getInstance("SHA-256").digest(verifier.getBytes(StandardCharsets.US_ASCII));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(hash);
	}

	static MockHttpServletRequestBuilder authorize(String scope, String challenge) {
		var b = get("/oauth2/authorize").queryParam("response_type", "code").queryParam("client_id", CLIENT)
				.queryParam("redirect_uri", REDIRECT).queryParam("scope", scope).queryParam("state", "st").queryParam("nonce", "n")
				.accept(MediaType.TEXT_HTML);
		return challenge == null ? b : b.queryParam("code_challenge", challenge).queryParam("code_challenge_method", "S256");
	}

	static String param(String location, String name) {
		return UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst(name);
	}

	/** Authorize + token exchange; returns the token response JSON. */
	String codeFlow(Session s) throws Exception {
		var verifier = UUID.randomUUID() + "-" + UUID.randomUUID();
		var location = mvc.perform(authorize("openid profile email", challenge(verifier)).cookie(new Cookie("access_token", s.accessCookie())))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		assertThat(location).startsWith(REDIRECT).contains("code=");
		assertThat(param(location, "state")).isEqualTo("st");
		return mvc.perform(post("/oauth2/token").with(httpBasic(CLIENT, SECRET))
						.param("grant_type", "authorization_code").param("code", URLDecoder.decode(param(location, "code"), StandardCharsets.UTF_8))
						.param("redirect_uri", REDIRECT).param("code_verifier", verifier))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
	}

	@Test
	void fullCodePkceFlowGivesIdTokenVerifiableWithJwks() throws Exception {
		var s = login();
		var tokens = codeFlow(s);
		String idToken = JsonPath.read(tokens, "$.id_token");
		String accessToken = JsonPath.read(tokens, "$.access_token");
		assertThat((String) JsonPath.read(tokens, "$.refresh_token")).isNotBlank();

		var jwks = JWKSet.parse(mvc.perform(get("/oauth2/jwks")).andExpect(status().isOk()).andReturn().getResponse().getContentAsString());
		var key = jwks.getKeys().getFirst().toRSAKey();
		assertThat(key.getAlgorithm()).isNull(); // RS256 is the decoder default; the key itself is plain RSA
		var id = NimbusJwtDecoder.withPublicKey(key.toRSAPublicKey()).build().decode(idToken);
		assertThat(id.getHeaders()).containsEntry("alg", "RS256").containsEntry("kid", key.getKeyID());
		assertThat(id.getIssuer().toString()).isEqualTo(ISSUER);
		assertThat(id.getAudience()).containsExactly(CLIENT);
		assertThat(id.getClaimAsString("nonce")).isEqualTo("n");
		assertThat(id.getClaimAsString("name")).isEqualTo("Ada");
		assertThat(id.getClaimAsString("email")).isEqualTo(s.email());
		assertThat(id.getClaimAsBoolean("email_verified")).isFalse();
		var userId = id.getSubject();
		UUID.fromString(userId);

		mvc.perform(get("/userinfo").header(HttpHeaders.AUTHORIZATION, "Bearer " + accessToken))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.sub").value(userId))
				.andExpect(jsonPath("$.name").value("Ada"))
				.andExpect(jsonPath("$.email").value(s.email()))
				.andExpect(jsonPath("$.email_verified").value(false));

		// the sign-in is recorded for the dashboard
		mvc.perform(get("/api/account/tools").cookie(new Cookie("access_token", s.accessCookie())))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value(CLIENT))
				.andExpect(jsonPath("$[0].name").value("Cache"))
				.andExpect(jsonPath("$[0].firstSignedInAt").isNotEmpty())
				.andExpect(jsonPath("$[0].lastSignedInAt").isNotEmpty());
	}

	@Test
	void signedOutAuthorizeRedirectsToColonyLoginWithContinue() throws Exception {
		var location = mvc.perform(authorize("openid", challenge("v".repeat(43))))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		assertThat(location).startsWith("http://localhost:5173/login?continue=");
		var back = URLDecoder.decode(param(location, "continue"), StandardCharsets.UTF_8);
		assertThat(back).startsWith("http://localhost/oauth2/authorize?").contains("client_id=cache", "code_challenge=");
	}

	@Test
	void profileScopeOnlyLeavesEmailOut() throws Exception {
		var s = login();
		var verifier = UUID.randomUUID() + "-" + UUID.randomUUID();
		var location = mvc.perform(authorize("openid profile", challenge(verifier)).cookie(new Cookie("access_token", s.accessCookie())))
				.andReturn().getResponse().getRedirectedUrl();
		var tokens = mvc.perform(post("/oauth2/token").with(httpBasic(CLIENT, SECRET)).param("grant_type", "authorization_code")
						.param("code", URLDecoder.decode(param(location, "code"), StandardCharsets.UTF_8)).param("redirect_uri", REDIRECT)
						.param("code_verifier", verifier))
				.andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
		var key = JWKSet.parse(mvc.perform(get("/oauth2/jwks")).andReturn().getResponse().getContentAsString()).getKeys().getFirst();
		var id = NimbusJwtDecoder.withPublicKey(key.toRSAKey().toRSAPublicKey()).build().decode(JsonPath.read(tokens, "$.id_token"));
		assertThat(id.getClaimAsString("name")).isEqualTo("Ada");
		assertThat(id.hasClaim("email")).isFalse();
		assertThat(id.hasClaim("email_verified")).isFalse();
	}

	@Test
	void authorizeWithoutPkceIsRejected() throws Exception {
		var location = mvc.perform(authorize("openid", null).cookie(new Cookie("access_token", login().accessCookie())))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		assertThat(location).startsWith(REDIRECT).contains("error=invalid_request").doesNotContain("code=");
	}

	@Test
	void implicitFlowIsRejected() throws Exception {
		var res = mvc.perform(get("/oauth2/authorize").queryParam("response_type", "token").queryParam("client_id", CLIENT)
				.queryParam("redirect_uri", REDIRECT).queryParam("scope", "openid").accept(MediaType.TEXT_HTML)
				.cookie(new Cookie("access_token", login().accessCookie()))).andReturn().getResponse();
		assertThat(res.getStatus()).isEqualTo(400);
		assertThat(res.getErrorMessage()).contains("unsupported_response_type");
		assertThat(res.getRedirectedUrl()).isNull(); // no token ever goes into a URL
	}

	@Test
	void unknownScopeIsRejected() throws Exception {
		var location = mvc.perform(authorize("openid admin", challenge("v".repeat(43))).cookie(new Cookie("access_token", login().accessCookie())))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		assertThat(location).startsWith(REDIRECT).contains("error=invalid_scope");
	}

	@Test
	void passwordAndClientCredentialsGrantsAreRejected() throws Exception {
		mvc.perform(post("/oauth2/token").with(httpBasic(CLIENT, SECRET)).param("grant_type", "password")
						.param("username", "a@example.com").param("password", "x"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unsupported_grant_type"));
		mvc.perform(post("/oauth2/token").with(httpBasic(CLIENT, SECRET)).param("grant_type", "client_credentials"))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("unauthorized_client"));
	}

	@Test
	void tokenEndpointNeedsClientAuth() throws Exception {
		mvc.perform(post("/oauth2/token").param("grant_type", "authorization_code").param("code", "x"))
				.andExpect(status().isUnauthorized());
		mvc.perform(post("/oauth2/token").with(httpBasic(CLIENT, "wrong")).param("grant_type", "authorization_code").param("code", "x"))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("invalid_client"));
	}

	@Test
	void discoveryDocumentIsServed() throws Exception {
		mvc.perform(get("/.well-known/openid-configuration"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.issuer").value(ISSUER))
				.andExpect(jsonPath("$.jwks_uri").value(ISSUER + "/oauth2/jwks"))
				.andExpect(jsonPath("$.authorization_endpoint").value(ISSUER + "/oauth2/authorize"))
				.andExpect(jsonPath("$.token_endpoint").value(ISSUER + "/oauth2/token"))
				.andExpect(jsonPath("$.userinfo_endpoint").value(ISSUER + "/userinfo"))
				.andExpect(jsonPath("$.end_session_endpoint").value(ISSUER + "/connect/logout"))
				.andExpect(jsonPath("$.response_types_supported").value(org.hamcrest.Matchers.contains("code")))
				.andExpect(jsonPath("$.code_challenge_methods_supported").value(org.hamcrest.Matchers.hasItem("S256")))
				.andExpect(jsonPath("$.id_token_signing_alg_values_supported").value(org.hamcrest.Matchers.contains("RS256")));
	}

	@Test
	void endSessionHandsOverToColonyLogout() throws Exception {
		var s = login();
		String idToken = JsonPath.read(codeFlow(s), "$.id_token");
		var location = mvc.perform(get("/connect/logout").queryParam("id_token_hint", idToken)
						.queryParam("post_logout_redirect_uri", POST_LOGOUT).queryParam("state", "bye")
						.cookie(new Cookie("access_token", s.accessCookie())))
				.andExpect(status().is3xxRedirection()).andReturn().getResponse().getRedirectedUrl();
		assertThat(location).startsWith("http://localhost:5173/logout?continue=");
		assertThat(URLDecoder.decode(param(location, "continue"), StandardCharsets.UTF_8)).isEqualTo(POST_LOGOUT + "?state=bye");
	}

	@Test
	void endSessionRejectsUnregisteredRedirect() throws Exception {
		var s = login();
		String idToken = JsonPath.read(codeFlow(s), "$.id_token");
		mvc.perform(get("/connect/logout").queryParam("id_token_hint", idToken).queryParam("post_logout_redirect_uri", "https://evil.example/")
						.cookie(new Cookie("access_token", s.accessCookie())))
				.andExpect(status().isBadRequest());
	}

	@Test
	void socialClientLoginPathIsStillPublic() throws Exception {
		// 404, not 401: the path skips auth; oauth2Login itself is wired up in #3 part 3
		mvc.perform(get("/oauth2/authorization/google")).andExpect(status().isNotFound());
	}

	@Test
	void tokenEndpointAllowsToolOriginsOnly() throws Exception {
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options("/oauth2/token")
						.header(HttpHeaders.ORIGIN, "http://localhost:8081").header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
				.andExpect(status().isOk())
				.andExpect(org.springframework.test.web.servlet.result.MockMvcResultMatchers.header()
						.string(HttpHeaders.ACCESS_CONTROL_ALLOW_ORIGIN, "http://localhost:8081"));
		mvc.perform(org.springframework.test.web.servlet.request.MockMvcRequestBuilders.options("/oauth2/token")
						.header(HttpHeaders.ORIGIN, "https://evil.example").header(HttpHeaders.ACCESS_CONTROL_REQUEST_METHOD, "POST"))
				.andExpect(status().isForbidden());
	}
}
