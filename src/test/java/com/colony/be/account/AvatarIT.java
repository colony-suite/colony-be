package com.colony.be.account;

import static com.colony.be.account.AccountIT.csrf;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.startsWith;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.patch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.jayway.jsonpath.JsonPath;
import jakarta.servlet.http.Cookie;
import java.net.URI;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.HttpMethod;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockMultipartHttpServletRequestBuilder;

@SpringBootTest
@AutoConfigureMockMvc
class AvatarIT {

	static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 1, 2, 3};
	static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, (byte) 0xE0, 4, 5};

	@Autowired
	MockMvc mvc;

	Cookie access;

	@BeforeEach
	void signedIn() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"Passw0rd!","acceptedTerms":true}
				""".formatted(email))).andExpect(status().isCreated());
		var res = mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"Passw0rd!"}
				""".formatted(email))).andExpect(status().isOk()).andReturn().getResponse();
		access = new Cookie("access_token", res.getCookie("access_token").getValue());
	}

	static MockMultipartHttpServletRequestBuilder putAvatar() {
		return (MockMultipartHttpServletRequestBuilder) multipart(HttpMethod.PUT, "/api/account/avatar")
				.cookie(new Cookie("XSRF-TOKEN", "t")).header("X-XSRF-TOKEN", "t");
	}

	ResultActions upload(byte[] data) throws Exception {
		// the declared type is a lie on purpose: the server goes by the bytes
		var file = new MockMultipartFile("file", "photo", "image/gif", data);
		return mvc.perform(putAvatar().file(file).cookie(access));
	}

	static String path(ResultActions r) throws Exception {
		var url = URI.create(JsonPath.read(r.andReturn().getResponse().getContentAsString(), "$.avatarUrl"));
		return url.getRawPath() + "?" + url.getRawQuery();
	}

	@Test
	void uploadThenServePublicly() throws Exception {
		var first = upload(PNG).andExpect(status().isOk())
				.andExpect(jsonPath("$.avatarUrl", startsWith("http://localhost:8080/api/account/avatar/")));
		mvc.perform(get(path(first))).andExpect(status().isOk())
				.andExpect(content().contentType("image/png"))
				.andExpect(content().bytes(PNG))
				.andExpect(header().string("Cache-Control", containsString("max-age=31536000")))
				.andExpect(header().string("X-Content-Type-Options", "nosniff"));

		Thread.sleep(2); // the version is the upload time in milliseconds
		var second = upload(JPEG).andExpect(status().isOk());
		var url = path(second);
		mvc.perform(get(url)).andExpect(status().isOk()).andExpect(content().contentType("image/jpeg")).andExpect(content().bytes(JPEG));
		assertNotEquals(path(first), url);
	}

	@Test
	void deleteRemovesPhotoAndUrl() throws Exception {
		var url = path(upload(PNG).andExpect(status().isOk()));
		mvc.perform(csrf(delete("/api/account/avatar")).cookie(access)).andExpect(status().isNoContent());
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(jsonPath("$.avatarUrl").isEmpty());
		mvc.perform(get(url)).andExpect(status().isNotFound()).andExpect(jsonPath("$.error").value("not_found"));
		// nothing uploaded: still fine
		mvc.perform(csrf(delete("/api/account/avatar")).cookie(access)).andExpect(status().isNoContent());
	}

	@Test
	void patchingAnEmptyAvatarUrlDeletesTheUploadedPhoto() throws Exception {
		var url = path(upload(PNG).andExpect(status().isOk()));
		mvc.perform(csrf(patch("/api/account/me")).cookie(access).contentType(MediaType.APPLICATION_JSON).content("{\"avatarUrl\":\"\"}"))
				.andExpect(status().isOk()).andExpect(jsonPath("$.avatarUrl").isEmpty());
		mvc.perform(get(url)).andExpect(status().isNotFound());
	}

	@Test
	void uploadRejectsBadFiles() throws Exception {
		upload("<svg xmlns=\"http://www.w3.org/2000/svg\"/>".getBytes()).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("unsupported_image_type"));
		var big = new byte[AccountConstants.AVATAR_MAX_BYTES + 1];
		System.arraycopy(PNG, 0, big, 0, PNG.length);
		upload(big).andExpect(status().isContentTooLarge()).andExpect(jsonPath("$.error").value("payload_too_large"));
		mvc.perform(putAvatar().cookie(access))
				.andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value("malformed_request"));
		mvc.perform(get("/api/account/me").cookie(access)).andExpect(jsonPath("$.avatarUrl").isEmpty());
	}

	@Test
	void uploadAndDeleteNeedLoginAndCsrf() throws Exception {
		var file = new MockMultipartFile("file", "photo", "image/png", PNG);
		mvc.perform(putAvatar().file(file))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value("unauthorized"));
		mvc.perform(multipart(HttpMethod.PUT, "/api/account/avatar").file(file).cookie(access))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
		mvc.perform(csrf(delete("/api/account/avatar"))).andExpect(status().isUnauthorized());
		mvc.perform(delete("/api/account/avatar").cookie(access)).andExpect(status().isForbidden());
	}

	@Test
	void unknownOrMalformedUserIdIsAJsonError() throws Exception {
		mvc.perform(get("/api/account/avatar/" + UUID.randomUUID())).andExpect(status().isNotFound())
				.andExpect(jsonPath("$.error").value("not_found"));
		mvc.perform(get("/api/account/avatar/not-a-uuid")).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("malformed_request"));
	}
}
