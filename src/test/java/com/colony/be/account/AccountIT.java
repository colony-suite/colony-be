package com.colony.be.account;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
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
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class AccountIT {

	@Autowired
	MockMvc mvc;

	String email;
	Cookie access;

	static MockHttpServletRequestBuilder csrf(MockHttpServletRequestBuilder b) {
		return b.cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t");
	}

	@BeforeEach
	void signedIn() throws Exception {
		email = UUID.randomUUID() + "@example.com";
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"Passw0rd!","acceptedTerms":true}
				""".formatted(email))).andExpect(status().isCreated());
		var res = mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"Passw0rd!"}
				""".formatted(email))).andExpect(status().isOk()).andReturn().getResponse();
		access = new Cookie("access_token", res.getCookie("access_token").getValue());
	}

	ResultActions update(String json) throws Exception {
		return mvc.perform(csrf(patch("/api/account/me")).cookie(access).contentType(MediaType.APPLICATION_JSON).content(json));
	}

	@Test
	void meIsServedAtBothPaths() throws Exception {
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.avatarUrl").isEmpty())
				.andExpect(jsonPath("$.passwordHash").doesNotExist());
		mvc.perform(get("/api/auth/me").cookie(access)).andExpect(status().isOk()).andExpect(jsonPath("$.email").value(email));
	}

	@Test
	void patchUpdatesNameAndAvatarAndKeepsOmittedFields() throws Exception {
		update("{\"name\":\" Grace \",\"avatarUrl\":\"https://example.com/a.png\"}").andExpect(status().isOk())
				.andExpect(jsonPath("$.name").value("Grace"))
				.andExpect(jsonPath("$.avatarUrl").value("https://example.com/a.png"))
				.andExpect(jsonPath("$.email").value(email));
		update("{\"name\":\"Hopper\"}").andExpect(status().isOk()).andExpect(jsonPath("$.avatarUrl").value("https://example.com/a.png"));
		update("{\"avatarUrl\":\"\"}").andExpect(status().isOk()).andExpect(jsonPath("$.avatarUrl").isEmpty());
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(jsonPath("$.name").value("Hopper"));
	}

	@Test
	void patchRejectsInvalidInput() throws Exception {
		update("{\"name\":\"  \",\"avatarUrl\":\"http://example.com/a.png\"}").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("validation_failed"))
				.andExpect(jsonPath("$.fields.name").exists())
				.andExpect(jsonPath("$.fields.avatarUrl").exists());
		update("{\"name\":\"%s\"}".formatted("x".repeat(101))).andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.name").exists());
		update("{\"avatarUrl\":\"https://example.com/%s\"}".formatted("x".repeat(2048))).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.avatarUrl").exists());
		update("{not json").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
	}

	@Test
	void patchNeedsLoginAndCsrf() throws Exception {
		mvc.perform(csrf(patch("/api/account/me")).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
		mvc.perform(patch("/api/account/me").cookie(access).contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
		mvc.perform(get("/api/account/me")).andExpect(status().isUnauthorized());
	}
}
