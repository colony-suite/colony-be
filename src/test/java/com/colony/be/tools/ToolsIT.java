package com.colony.be.tools;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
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

/** The recorded-sign-in path (after an OIDC flow) is covered in identity/OidcFlowIT. */
@SpringBootTest
@AutoConfigureMockMvc
class ToolsIT {

	@Autowired
	MockMvc mvc;

	@Test
	void catalogueIsPublic() throws Exception {
		mvc.perform(get("/api/tools"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$[0].id").value("cache"))
				.andExpect(jsonPath("$[0].name").value("Cache"))
				.andExpect(jsonPath("$[0].description").isNotEmpty())
				.andExpect(jsonPath("$[0].url").exists())
				.andExpect(jsonPath("$[0].status").value("coming_soon"))
				.andExpect(jsonPath("$[1].id").value("kit"));
	}

	@Test
	void accountToolsNeedLogin() throws Exception {
		mvc.perform(get("/api/account/tools"))
				.andExpect(status().isUnauthorized())
				.andExpect(jsonPath("$.error").value("unauthorized"));
		mvc.perform(get("/api/account/tools").cookie(new Cookie("access_token", "forged")))
				.andExpect(status().isUnauthorized());
	}

	@Test
	void newAccountHasNoToolSignIns() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		var csrf = new Cookie("XSRF-TOKEN", "t");
		mvc.perform(post("/api/auth/signup").cookie(csrf).header("X-XSRF-TOKEN", "t").contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"Passw0rd!","acceptedTerms":true}
				""".formatted(email))).andExpect(status().isCreated());
		var access = mvc.perform(post("/api/auth/login").cookie(csrf).header("X-XSRF-TOKEN", "t").contentType(MediaType.APPLICATION_JSON)
				.content("""
						{"email":"%s","password":"Passw0rd!"}
						""".formatted(email))).andReturn().getResponse().getCookie("access_token").getValue();
		mvc.perform(get("/api/account/tools").cookie(new Cookie("access_token", access)))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.length()").value(0));
	}
}
