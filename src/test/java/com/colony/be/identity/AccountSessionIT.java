package com.colony.be.identity;

import static com.colony.be.identity.AuthIT.PASSWORD;
import static com.colony.be.identity.AuthIT.csrf;
import static com.colony.be.identity.AuthIT.expectClearedCookies;
import static com.colony.be.identity.AuthIT.value;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.colony.be.account.AccountService;
import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpHeaders;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class AccountSessionIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	AccountService accounts;

	/** One login: its access and refresh cookie values. */
	record Session(Cookie access, String refresh) {
	}

	String signup() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, PASSWORD))).andExpect(status().isCreated());
		return email;
	}

	ResultActions login(String email, String password, String userAgent) throws Exception {
		return mvc.perform(csrf(post("/api/auth/login")).header(HttpHeaders.USER_AGENT, userAgent)
				.contentType(MediaType.APPLICATION_JSON).content("""
						{"email":"%s","password":"%s"}
						""".formatted(email, password)));
	}

	Session session(String email, String userAgent) throws Exception {
		var res = login(email, PASSWORD, userAgent).andExpect(status().isOk());
		return new Session(new Cookie("access_token", value(res, "access_token")), value(res, "refresh_token"));
	}

	ResultActions refresh(String refreshToken) throws Exception {
		return mvc.perform(csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", refreshToken)));
	}

	ResultActions sessions(Session s) throws Exception {
		return mvc.perform(get("/api/account/sessions").cookie(s.access()));
	}

	MockHttpServletRequestBuilder json(MockHttpServletRequestBuilder b, String body) {
		return csrf(b).contentType(MediaType.APPLICATION_JSON).content(body);
	}

	String idOf(Session viewer, boolean current) throws Exception {
		var body = sessions(viewer).andReturn().getResponse().getContentAsString();
		List<String> ids = JsonPath.read(body, "$[?(@.current == %s)].id".formatted(current));
		return ids.getFirst();
	}

	@Test
	void listsActiveSessionsWithCurrentFlag() throws Exception {
		var email = signup();
		var laptop = session(email, "Laptop");
		var phone = session(email, "Phone");
		sessions(phone).andExpect(status().isOk())
				.andExpect(jsonPath("$", hasSize(2)))
				.andExpect(jsonPath("$[?(@.current == true)]", hasSize(1)))
				.andExpect(jsonPath("$[?(@.current == true)].userAgent").value("Phone"))
				.andExpect(jsonPath("$[?(@.current == false)].userAgent").value("Laptop"))
				.andExpect(jsonPath("$[0].createdAt").exists())
				.andExpect(jsonPath("$[0].lastUsedAt").exists());

		// a refresh keeps the session (same id, still current) instead of adding one
		var before = idOf(laptop, true);
		var rotated = refresh(laptop.refresh()).andExpect(status().isNoContent());
		var laptop2 = new Session(new Cookie("access_token", value(rotated, "access_token")), value(rotated, "refresh_token"));
		sessions(laptop2).andExpect(jsonPath("$", hasSize(2)));
		org.junit.jupiter.api.Assertions.assertEquals(before, idOf(laptop2, true));

		mvc.perform(get("/api/account/sessions")).andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
	}

	@Test
	void revokesOneOwnSessionOnly() throws Exception {
		var email = signup();
		var laptop = session(email, "Laptop");
		var phone = session(email, "Phone");
		var stranger = session(signup(), "Stranger");
		var laptopId = idOf(phone, false);

		// someone else's session and an unknown id look the same
		mvc.perform(csrf(delete("/api/account/sessions/" + laptopId)).cookie(stranger.access()))
				.andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("not_found"));
		mvc.perform(csrf(delete("/api/account/sessions/" + UUID.randomUUID())).cookie(phone.access())).andExpect(status().isNotFound());
		mvc.perform(delete("/api/account/sessions/" + laptopId).cookie(phone.access()))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
		mvc.perform(csrf(delete("/api/account/sessions/" + laptopId))).andExpect(status().isUnauthorized());
		refresh(stranger.refresh()).andExpect(status().isNoContent());

		mvc.perform(csrf(delete("/api/account/sessions/" + laptopId)).cookie(phone.access())).andExpect(status().isNoContent());
		refresh(laptop.refresh()).andExpect(status().isUnauthorized());
		sessions(phone).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].current").value(true));
		// already revoked
		mvc.perform(csrf(delete("/api/account/sessions/" + laptopId)).cookie(phone.access())).andExpect(status().isNotFound());
	}

	@Test
	void revokeOthersLeavesOnlyTheCurrentSession() throws Exception {
		var email = signup();
		var a = session(email, "A");
		var b = session(email, "B");
		var c = session(email, "C");
		mvc.perform(post("/api/account/sessions/revoke-others").cookie(c.access())).andExpect(status().isForbidden());
		mvc.perform(csrf(post("/api/account/sessions/revoke-others"))).andExpect(status().isUnauthorized());

		mvc.perform(csrf(post("/api/account/sessions/revoke-others")).cookie(c.access())).andExpect(status().isNoContent());
		sessions(c).andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].userAgent").value("C"));
		refresh(a.refresh()).andExpect(status().isUnauthorized());
		refresh(b.refresh()).andExpect(status().isUnauthorized());
		refresh(c.refresh()).andExpect(status().isNoContent());
	}

	@Test
	void passwordChangeKeepsOnlyCurrentSession() throws Exception {
		var email = signup();
		var other = session(email, "Other");
		var me = session(email, "Me");
		mvc.perform(json(post("/api/account/password"), """
				{"currentPassword":"%s","newPassword":"N3w-passw0rd"}""".formatted(PASSWORD)).cookie(me.access()))
				.andExpect(status().isNoContent());

		refresh(other.refresh()).andExpect(status().isUnauthorized());
		refresh(me.refresh()).andExpect(status().isNoContent());
		login(email, PASSWORD, "x").andExpect(status().isUnauthorized());
		login(email, "N3w-passw0rd", "x").andExpect(status().isOk());
	}

	@Test
	void passwordChangeErrors() throws Exception {
		var email = signup();
		var me = session(email, "Me");
		mvc.perform(json(post("/api/account/password"), """
				{"currentPassword":"Wr0ng-pass!","newPassword":"N3w-passw0rd"}""").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));
		mvc.perform(json(post("/api/account/password"), """
				{"currentPassword":"%s","newPassword":"weak"}""".formatted(PASSWORD)).cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("validation_failed"))
				.andExpect(jsonPath("$.fields.newPassword").exists());
		mvc.perform(json(post("/api/account/password"), "{\"newPassword\":\"N3w-passw0rd\"}").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));
		mvc.perform(json(post("/api/account/password"), "{}").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.newPassword").exists());
		mvc.perform(json(post("/api/account/password"), "{}")).andExpect(status().isUnauthorized());
		mvc.perform(post("/api/account/password").cookie(me.access()).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden());
		// nothing changed
		login(email, PASSWORD, "x").andExpect(status().isOk());
	}

	@Test
	void exportIsAJsonDownload() throws Exception {
		var email = signup();
		var me = session(email, "Me");
		mvc.perform(get("/api/account/export").cookie(me.access())).andExpect(status().isOk())
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("attachment")))
				.andExpect(header().string(HttpHeaders.CONTENT_DISPOSITION, containsString("colony-account.json")))
				.andExpect(header().string(HttpHeaders.CONTENT_TYPE, containsString("application/json")))
				.andExpect(jsonPath("$.exportedAt").exists())
				.andExpect(jsonPath("$.user.email").value(email))
				.andExpect(jsonPath("$.user.passwordHash").doesNotExist())
				.andExpect(jsonPath("$.sessions[0].userAgent").value("Me"));
		mvc.perform(get("/api/account/export")).andExpect(status().isUnauthorized());
	}

	@Test
	void deleteRemovesUserAndSessionsAndClearsCookies() throws Exception {
		var email = signup();
		var other = session(email, "Other");
		var me = session(email, "Me");
		var res = mvc.perform(json(delete("/api/account"), "{\"password\":\"%s\"}".formatted(PASSWORD)).cookie(me.access()))
				.andExpect(status().isNoContent());
		expectClearedCookies(res);

		login(email, PASSWORD, "x").andExpect(status().isUnauthorized());
		refresh(me.refresh()).andExpect(status().isUnauthorized());
		refresh(other.refresh()).andExpect(status().isUnauthorized());
		// the access cookie outlives the user until it expires, but finds nothing
		mvc.perform(get("/api/account/me").cookie(me.access())).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("not_found"));
	}

	@Test
	void deleteErrors() throws Exception {
		var email = signup();
		var me = session(email, "Me");
		mvc.perform(json(delete("/api/account"), "{\"password\":\"Wr0ng-pass!\"}").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));
		mvc.perform(json(delete("/api/account"), "{\"email\":\"%s\"}".formatted(email)).cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));
		mvc.perform(json(delete("/api/account"), "{not json").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
		mvc.perform(json(delete("/api/account"), "{\"password\":\"x\"}")).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/account").cookie(me.access()).contentType(MediaType.APPLICATION_JSON).content("{\"password\":\"x\"}"))
				.andExpect(status().isForbidden());
		login(email, PASSWORD, "x").andExpect(status().isOk());
	}

	/** A signed-in session whose account then lost its password by GitHub linking (the signup email was unverified). */
	Session passwordless(String email) throws Exception {
		var me = session(email, "Me");
		accounts.signInWithProvider("github", UUID.randomUUID().toString(), email, "octo", "Ada", null);
		mvc.perform(get("/api/account/me").cookie(me.access())).andExpect(jsonPath("$.hasPassword").value(false));
		return me;
	}

	@Test
	void passwordlessUserSetsAFirstPasswordWithoutTheCurrentOne() throws Exception {
		var email = signup();
		var other = session(email, "Other");
		var me = passwordless(email);
		mvc.perform(json(post("/api/account/password"), "{\"newPassword\":\"N3w-passw0rd\"}").cookie(me.access()))
				.andExpect(status().isNoContent());

		mvc.perform(get("/api/account/me").cookie(me.access())).andExpect(jsonPath("$.hasPassword").value(true));
		refresh(other.refresh()).andExpect(status().isUnauthorized());
		login(email, "N3w-passw0rd", "x").andExpect(status().isOk());
	}

	@Test
	void passwordlessUserDeletesByConfirmingTheirEmail() throws Exception {
		var email = signup();
		var me = passwordless(email);
		mvc.perform(json(delete("/api/account"), "{\"email\":\"other@example.com\"}").cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));
		mvc.perform(json(delete("/api/account"), "{\"password\":\"%s\"}".formatted(PASSWORD)).cookie(me.access()))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("invalid_password"));

		var res = mvc.perform(json(delete("/api/account"), "{\"email\":\"%s\"}".formatted(email.toUpperCase())).cookie(me.access()))
				.andExpect(status().isNoContent());
		expectClearedCookies(res);
		mvc.perform(get("/api/account/me").cookie(me.access())).andExpect(status().isNotFound());
	}
}
