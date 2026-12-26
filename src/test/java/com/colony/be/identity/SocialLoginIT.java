package com.colony.be.identity;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.cookie;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.redirectedUrl;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.colony.be.account.AccountService;
import jakarta.servlet.http.Cookie;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpSession;
import org.springframework.security.oauth2.client.endpoint.OAuth2AccessTokenResponseClient;
import org.springframework.security.oauth2.client.endpoint.OAuth2AuthorizationCodeGrantRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserRequest;
import org.springframework.security.oauth2.client.userinfo.OAuth2UserService;
import org.springframework.security.oauth2.core.OAuth2AccessToken;
import org.springframework.security.oauth2.core.endpoint.OAuth2AccessTokenResponse;
import org.springframework.security.oauth2.core.user.DefaultOAuth2User;
import org.springframework.security.oauth2.core.user.OAuth2User;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.web.util.UriComponentsBuilder;

/** The real oauth2Login filters (state, callback, handlers); only the calls to GitHub itself are mocked. */
@SpringBootTest
@AutoConfigureMockMvc
class SocialLoginIT {

	static final String FE = "http://localhost:4200";

	@Autowired
	MockMvc mvc;
	@Autowired
	AccountService accounts;
	@MockitoBean
	OAuth2AccessTokenResponseClient<OAuth2AuthorizationCodeGrantRequest> tokenClient;
	@MockitoBean
	OAuth2UserService<OAuth2UserRequest, OAuth2User> userService;

	record Started(MockHttpSession session, String state, String location) {
	}

	Started start(String provider, String continueTo) throws Exception {
		var b = get("/oauth2/authorization/" + provider);
		if (continueTo != null) {
			b.queryParam("continue", continueTo);
		}
		return start(b);
	}

	/** Link mode, as the signed-in user with this access cookie. */
	Started startLink(String provider, Cookie access) throws Exception {
		return start(get("/oauth2/authorization/" + provider).queryParam("link", "1").cookie(access));
	}

	Started start(org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder b) throws Exception {
		var res = mvc.perform(b).andExpect(status().is3xxRedirection()).andReturn();
		var location = res.getResponse().getRedirectedUrl();
		var state = UriComponentsBuilder.fromUriString(location).build().getQueryParams().getFirst("state");
		return new Started((MockHttpSession) res.getRequest().getSession(false), URLDecoder.decode(state, StandardCharsets.UTF_8), location);
	}

	ResultActions callback(Started s, Map<String, Object> githubUser) throws Exception {
		when(tokenClient.getTokenResponse(any())).thenReturn(
				OAuth2AccessTokenResponse.withToken("gh-token").tokenType(OAuth2AccessToken.TokenType.BEARER).build());
		when(userService.loadUser(any())).thenReturn(new DefaultOAuth2User(List.of(), githubUser, "id"));
		return mvc.perform(get("/login/oauth2/code/github").queryParam("code", "c").queryParam("state", s.state()).session(s.session()));
	}

	static Map<String, Object> githubUser(long id, String verifiedEmail) {
		var a = new HashMap<String, Object>(Map.of("id", id, "login", "octo" + id, "avatar_url", "https://avatars.example/" + id));
		if (verifiedEmail != null) {
			a.put(SocialLogin.GITHUB_VERIFIED_EMAIL, verifiedEmail);
		}
		return a;
	}

	static long newId() {
		return ThreadLocalRandom.current().nextLong(1, Long.MAX_VALUE);
	}

	static String email() {
		return UUID.randomUUID() + "@example.com";
	}

	ResultActions me(ResultActions signedIn) throws Exception {
		return mvc.perform(get("/api/auth/me").cookie(new Cookie("access_token", AuthIT.value(signedIn, "access_token"))));
	}

	@Test
	void googleAsksOnlyForOpenidProfileAndEmail() throws Exception {
		var s = start("google", null);
		assertThat(s.location()).startsWith("https://accounts.google.com/");
		var q = UriComponentsBuilder.fromUriString(s.location()).build().getQueryParams();
		assertThat(URLDecoder.decode(q.getFirst("scope"), StandardCharsets.UTF_8)).isEqualTo("openid profile email");
		assertThat(q.getFirst("redirect_uri")).isEqualTo("http://localhost/login/oauth2/code/google");
		assertThat(q.getFirst("code_challenge_method")).isEqualTo("S256");
	}

	@Test
	void githubStartsWithItsScopes() throws Exception {
		var s = start("github", null);
		assertThat(s.location()).startsWith("https://github.com/login/oauth/authorize");
		assertThat(URLDecoder.decode(UriComponentsBuilder.fromUriString(s.location()).build().getQueryParams().getFirst("scope"),
				StandardCharsets.UTF_8)).isEqualTo("read:user user:email");
	}

	@Test
	void firstSignInCreatesVerifiedAccountSetsCookiesAndRedirectsToColonyFe() throws Exception {
		var email = email();
		var id = newId();
		var s = start("github", null);
		var res = callback(s, githubUser(id, email)).andExpect(status().is3xxRedirection()).andExpect(redirectedUrl(FE + "/dashboard"));
		AuthIT.expectSessionCookies(res);
		res.andExpect(cookie().maxAge("refresh_token", 30 * 24 * 3600));
		assertThat(s.session().isInvalid()).isTrue();
		me(res).andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.name").value("octo" + id))
				.andExpect(jsonPath("$.emailVerified").value(true))
				.andExpect(jsonPath("$.avatarUrl").value("https://avatars.example/" + id));
	}

	@Test
	void returningSignInReusesTheLinkedAccount() throws Exception {
		var id = newId();
		var email = email();
		var first = me(callback(start("github", null), githubUser(id, email))).andReturn().getResponse().getContentAsString();
		// the GitHub email changed since: the link, not the email, finds the account
		var again = callback(start("github", null), githubUser(id, email())).andExpect(redirectedUrl(FE + "/dashboard"));
		me(again).andExpect(jsonPath("$.id").value(com.jayway.jsonpath.JsonPath.<String>read(first, "$.id")))
				.andExpect(jsonPath("$.email").value(email));
	}

	@Test
	void verifiedEmailLinksExistingUnverifiedAccountAndSignsOutItsPasswordSessions() throws Exception {
		var email = email();
		mvc.perform(AuthIT.csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, AuthIT.PASSWORD))).andExpect(status().isCreated());
		var passwordLogin = mvc.perform(AuthIT.csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, AuthIT.PASSWORD))).andExpect(status().isOk());
		var existingId = accounts.findByEmail(email).orElseThrow().id().toString();

		var social = callback(start("github", null), githubUser(newId(), email)).andExpect(redirectedUrl(FE + "/dashboard"));
		me(social).andExpect(jsonPath("$.id").value(existingId)).andExpect(jsonPath("$.emailVerified").value(true));

		// the unverified signup's password and sessions are gone
		mvc.perform(AuthIT.csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, AuthIT.PASSWORD))).andExpect(status().isUnauthorized());
		mvc.perform(AuthIT.csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", AuthIT.value(passwordLogin, "refresh_token"))))
				.andExpect(status().isUnauthorized());
		// the new social session works
		mvc.perform(AuthIT.csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", AuthIT.value(social, "refresh_token"))))
				.andExpect(status().isNoContent());
	}

	@Test
	void noVerifiedEmailIsAClearErrorAndCreatesNothing() throws Exception {
		var s = start("github", null);
		callback(s, githubUser(newId(), null))
				.andExpect(redirectedUrl(FE + "/login?error=email_unverified"))
				.andExpect(cookie().doesNotExist("access_token"));
		assertThat(s.session().isInvalid()).isTrue();
	}

	@Test
	void cancelAtTheProviderGoesBackToLoginWithAccessDenied() throws Exception {
		var s = start("github", null);
		mvc.perform(get("/login/oauth2/code/github").queryParam("error", "access_denied").queryParam("state", s.state()).session(s.session()))
				.andExpect(redirectedUrl(FE + "/login?error=access_denied"))
				.andExpect(cookie().doesNotExist("access_token"));
	}

	@Test
	void unknownStateIsRejected() throws Exception {
		var s = start("github", null);
		mvc.perform(get("/login/oauth2/code/github").queryParam("code", "c").queryParam("state", "forged").session(s.session()))
				.andExpect(redirectedUrl(FE + "/login?error=oauth_failed"))
				.andExpect(cookie().doesNotExist("access_token"));
		// and without the session that started it
		mvc.perform(get("/login/oauth2/code/github").queryParam("code", "c").queryParam("state", s.state()))
				.andExpect(redirectedUrl(FE + "/login?error=oauth_failed"));
	}

	@Test
	void allowedContinueIsFollowedAfterSignInAndKeptOnFailure() throws Exception {
		var authorize = "http://localhost:8080/oauth2/authorize?client_id=cache&response_type=code";
		callback(start("github", authorize), githubUser(newId(), email())).andExpect(redirectedUrl(authorize));
		var s = start("github", FE + "/dashboard");
		mvc.perform(get("/login/oauth2/code/github").queryParam("error", "access_denied").queryParam("state", s.state()).session(s.session()))
				.andExpect(redirectedUrl(FE + "/login?error=access_denied&continue=http%3A%2F%2Flocalhost%3A4200%2Fdashboard"));
	}

	@Test
	void otherContinueTargetsAreIgnored() throws Exception {
		callback(start("github", "https://evil.example/"), githubUser(newId(), email())).andExpect(redirectedUrl(FE + "/dashboard"));
	}

	// --- link while signed in

	static final String SECURITY = FE + "/dashboard/security";

	/** A password user's access cookie. */
	Cookie passwordUser(String email) throws Exception {
		mvc.perform(AuthIT.csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, AuthIT.PASSWORD))).andExpect(status().isCreated());
		var login = mvc.perform(AuthIT.csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"email\":\"%s\",\"password\":\"%s\"}".formatted(email, AuthIT.PASSWORD))).andExpect(status().isOk());
		return new Cookie("access_token", AuthIT.value(login, "access_token"));
	}

	@Test
	void linkAttachesProviderWithAnyEmailAndKeepsTheSession() throws Exception {
		var email = email();
		var access = passwordUser(email);
		var id = newId();
		var s = startLink("github", access);
		assertThat(s.location()).startsWith("https://github.com/login/oauth/authorize");
		callback(s, githubUser(id, email()))
				.andExpect(redirectedUrl(SECURITY + "?linked=github"))
				.andExpect(cookie().doesNotExist("access_token"))
				.andExpect(cookie().doesNotExist("refresh_token"));
		assertThat(s.session().isInvalid()).isTrue();
		mvc.perform(get("/api/auth/me").cookie(access)).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
		mvc.perform(get("/api/account/identities").cookie(access))
				.andExpect(jsonPath("$[0].provider").value("github"))
				.andExpect(jsonPath("$[0].username").value("octo" + id));
		// and a later GitHub sign-in finds this account
		me(callback(start("github", null), githubUser(id, null))).andExpect(jsonPath("$.email").value(email));
	}

	static String prompt(Started s) {
		var p = UriComponentsBuilder.fromUriString(s.location()).build().getQueryParams().getFirst("prompt");
		return p == null ? null : URLDecoder.decode(p, StandardCharsets.UTF_8);
	}

	@Test
	void signInAndLinkAlwaysShowTheAccountChooser() throws Exception {
		var access = passwordUser(email());
		assertThat(prompt(startLink("google", access))).isEqualTo("select_account consent");
		assertThat(prompt(startLink("github", access))).isEqualTo("select_account");
		assertThat(prompt(start("google", null))).isEqualTo("select_account");
		assertThat(prompt(start("github", null))).isEqualTo("select_account");
	}

	@Test
	void linkWithoutAValidSessionIsRefusedBeforeTheProvider() throws Exception {
		mvc.perform(get("/oauth2/authorization/github").queryParam("link", "1"))
				.andExpect(redirectedUrl(SECURITY + "?link_error=not_signed_in"));
		mvc.perform(get("/oauth2/authorization/github").queryParam("link", "1").cookie(new Cookie("access_token", "garbage")))
				.andExpect(redirectedUrl(SECURITY + "?link_error=not_signed_in"))
				.andExpect(cookie().doesNotExist("access_token"));
	}

	@Test
	void linkRefusesAnIdentityOfAnotherUser() throws Exception {
		var id = newId();
		var other = email();
		callback(start("github", null), githubUser(id, other)).andExpect(redirectedUrl(FE + "/dashboard"));
		var access = passwordUser(email());
		callback(startLink("github", access), githubUser(id, other))
				.andExpect(redirectedUrl(SECURITY + "?link_error=identity_in_use"))
				.andExpect(cookie().doesNotExist("access_token"));
		mvc.perform(get("/api/account/identities").cookie(access)).andExpect(jsonPath("$.length()").value(0));
		me(callback(start("github", null), githubUser(id, null))).andExpect(jsonPath("$.email").value(other));
	}

	@Test
	void linkRefusesASecondAccountOfTheSameProvider() throws Exception {
		var access = passwordUser(email());
		callback(startLink("github", access), githubUser(newId(), null)).andExpect(redirectedUrl(SECURITY + "?linked=github"));
		callback(startLink("github", access), githubUser(newId(), null))
				.andExpect(redirectedUrl(SECURITY + "?link_error=already_linked"))
				.andExpect(cookie().doesNotExist("access_token"));
		mvc.perform(get("/api/account/identities").cookie(access)).andExpect(jsonPath("$.length()").value(1));
	}

	@Test
	void cancelWhileLinkingGoesBackToSecurity() throws Exception {
		var s = startLink("github", passwordUser(email()));
		mvc.perform(get("/login/oauth2/code/github").queryParam("error", "access_denied").queryParam("state", s.state()).session(s.session()))
				.andExpect(redirectedUrl(SECURITY + "?link_error=access_denied"))
				.andExpect(cookie().doesNotExist("access_token"));
		mvc.perform(get("/login/oauth2/code/github").queryParam("code", "c").queryParam("state", "forged")
				.session(startLink("github", passwordUser(email())).session()))
				.andExpect(redirectedUrl(SECURITY + "?link_error=oauth_failed"));
	}
}
