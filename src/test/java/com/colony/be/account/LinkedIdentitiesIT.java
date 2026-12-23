package com.colony.be.account;

import static org.hamcrest.Matchers.hasSize;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class LinkedIdentitiesIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	AccountService accounts;

	String email;
	Cookie access;

	/**
	 * Signs up and logs in, then links GitHub with the same email: the signup email was never verified, so linking
	 * drops the password and leaves a GitHub-only account whose access cookie still works.
	 */
	@BeforeEach
	void githubOnlyUser() throws Exception {
		email = UUID.randomUUID() + "@example.com";
		mvc.perform(AccountIT.csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"Passw0rd!","acceptedTerms":true}
				""".formatted(email))).andExpect(status().isCreated());
		var res = mvc.perform(AccountIT.csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"Passw0rd!"}
				""".formatted(email))).andExpect(status().isOk()).andReturn().getResponse();
		access = new Cookie("access_token", res.getCookie("access_token").getValue());
		accounts.signInWithProvider("github", UUID.randomUUID().toString(), email, "octo", "Ada", null);
	}

	ResultActions list() throws Exception {
		return mvc.perform(get("/api/account/identities").cookie(access));
	}

	ResultActions unlink(String provider) throws Exception {
		return mvc.perform(AccountIT.csrf(delete("/api/account/identities/" + provider)).cookie(access));
	}

	@Test
	void listsLinkedAccounts() throws Exception {
		list().andExpect(status().isOk())
				.andExpect(jsonPath("$", hasSize(1)))
				.andExpect(jsonPath("$[0].provider").value("github"))
				.andExpect(jsonPath("$[0].email").value(email))
				.andExpect(jsonPath("$[0].username").value("octo"))
				.andExpect(jsonPath("$[0].linkedAt").exists())
				.andExpect(jsonPath("$[0].providerUserId").doesNotExist());
	}

	@Test
	void lastWayToSignInCantBeUnlinked() throws Exception {
		unlink("github").andExpect(status().isConflict()).andExpect(jsonPath("$.error").value("last_sign_in_method"));
		list().andExpect(jsonPath("$", hasSize(1)));
	}

	@Test
	void unlinksWhenAnotherProviderIsLeft() throws Exception {
		accounts.signInWithProvider("google", UUID.randomUUID().toString(), email, null, "Ada", null);
		unlink("github").andExpect(status().isNoContent());
		list().andExpect(jsonPath("$", hasSize(1))).andExpect(jsonPath("$[0].provider").value("google"));
		unlink("google").andExpect(status().isConflict());
	}

	@Test
	void unlinksTheOnlyProviderOnceAPasswordIsSet() throws Exception {
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(jsonPath("$.hasPassword").value(false));
		mvc.perform(AccountIT.csrf(post("/api/account/password")).cookie(access).contentType(MediaType.APPLICATION_JSON)
				.content("{\"newPassword\":\"N3w-passw0rd\"}")).andExpect(status().isNoContent());
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(jsonPath("$.hasPassword").value(true));
		unlink("github").andExpect(status().isNoContent());
		list().andExpect(jsonPath("$", hasSize(0)));
	}

	@Test
	void providerNotLinkedIsNotFound() throws Exception {
		unlink("google").andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("not_found"));
		unlink("gitlab").andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("not_found"));
	}

	@Test
	void needsSignInAndCsrf() throws Exception {
		mvc.perform(get("/api/account/identities")).andExpect(status().isUnauthorized());
		mvc.perform(AccountIT.csrf(delete("/api/account/identities/github"))).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/account/identities/github").cookie(access)).andExpect(status().isForbidden());
		list().andExpect(jsonPath("$", hasSize(1)));
	}
}
