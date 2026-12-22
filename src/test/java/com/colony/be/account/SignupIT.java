package com.colony.be.account;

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

@SpringBootTest
@AutoConfigureMockMvc
class SignupIT {

	@Autowired
	MockMvc mvc;

	ResultActions signup(String email, String password, boolean terms) throws Exception {
		return mvc.perform(post("/api/auth/signup").cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"name":"Ada","email":"%s","password":"%s","acceptedTerms":%s}
						""".formatted(email, password, terms)));
	}

	@Test
	void signupThenDuplicate() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		signup(email, "Passw0rd!", true).andExpect(status().isCreated())
				.andExpect(jsonPath("$.email").value(email))
				.andExpect(jsonPath("$.password").doesNotExist())
				.andExpect(jsonPath("$.passwordHash").doesNotExist());
		signup(email.toUpperCase(), "Passw0rd!", true).andExpect(status().isConflict())
				.andExpect(jsonPath("$.error").value("email_taken"));
	}

	@Test
	void weakPasswordAndTermsGivePerFieldErrors() throws Exception {
		signup("x@example.com", "password", false).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.password").exists())
				.andExpect(jsonPath("$.fields.acceptedTerms").exists());
	}

	@Test
	void missingPasswordIsBadRequest() throws Exception {
		mvc.perform(post("/api/auth/signup").cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t")
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"name\":\"Ada\",\"email\":\"a@example.com\",\"acceptedTerms\":true}"))
				.andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.fields.password").exists());
	}

	@Test
	void signupWithoutCsrfIsForbidden() throws Exception {
		mvc.perform(post("/api/auth/signup").contentType(MediaType.APPLICATION_JSON).content("{}"))
				.andExpect(status().isForbidden())
				.andExpect(jsonPath("$.error").value("forbidden"));
	}

	@Test
	void meIsUnauthorizedAndSetsCsrfCookie() throws Exception {
		mvc.perform(get("/api/auth/me")).andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.error").value("unauthorized"))
				.andExpect(cookie().exists("XSRF-TOKEN"));
	}
}
