package com.colony.be.shared.web;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.test.web.servlet.MockMvc;

@SpringBootTest
@AutoConfigureMockMvc
class SwaggerUiIT {

	@Autowired
	MockMvc mvc;

	@Test
	void indexPageCarriesColonyBranding() throws Exception {
		mvc.perform(get("/swagger-ui/index.html"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("<title>Colony Backend API</title>")))
				.andExpect(content().string(containsString("<style>")))
				.andExpect(content().string(not(containsString("COLONY_LOGO"))))
				.andExpect(content().string(not(containsString("favicon-32x32.png"))));
	}

	@Test
	void initializerStillGetsSpringdocConfig() throws Exception {
		mvc.perform(get("/swagger-ui/swagger-initializer.js"))
				.andExpect(status().isOk())
				.andExpect(content().string(containsString("\"displayRequestDuration\" : true")))
				.andExpect(content().string(containsString("X-XSRF-TOKEN")));
	}

	@Test
	void apiDocsHaveColonyInfo() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(status().isOk())
				.andExpect(jsonPath("$.info.title").value("Colony Backend"));
	}

	@Test
	void apiDocsListAccountEndpoints() throws Exception {
		mvc.perform(get("/v3/api-docs"))
				.andExpect(jsonPath("$.paths['/api/account/me'].get").exists())
				.andExpect(jsonPath("$.paths['/api/account/me'].patch").exists())
				.andExpect(jsonPath("$.paths['/api/account/password'].post").exists())
				.andExpect(jsonPath("$.paths['/api/account/sessions'].get").exists())
				.andExpect(jsonPath("$.paths['/api/account/sessions/{id}'].delete").exists())
				.andExpect(jsonPath("$.paths['/api/account/sessions/revoke-others'].post").exists())
				.andExpect(jsonPath("$.paths['/api/account/export'].get").exists())
				.andExpect(jsonPath("$.paths['/api/account'].delete").exists());
	}
}
