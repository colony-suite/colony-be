package com.colony.be.identity;

import static com.colony.be.identity.AuthIT.PASSWORD;
import static com.colony.be.identity.AuthIT.csrf;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mail.SimpleMailMessage;
import org.springframework.mail.javamail.JavaMailSender;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

@SpringBootTest
@AutoConfigureMockMvc
class PasswordResetIT {

	static final String NEW_PASSWORD = "N3wPassw0rd!";

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	JavaMailSender mailSender; // captures mail instead of sending it to Mailpit

	String signup() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, PASSWORD))).andExpect(status().isCreated());
		return email;
	}

	/** A fresh client IP each time, so the per-IP limit doesn't carry over between tests (MockMvc is always 127.0.0.1). */
	ResultActions forgot(String email) throws Exception {
		return forgot(email, "10.0." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(256));
	}

	ResultActions forgot(String email, String ip) throws Exception {
		return mvc.perform(csrf(post("/api/auth/forgot-password")).with(r -> {
			r.setRemoteAddr(ip);
			return r;
		}).contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"%s\"}".formatted(email)));
	}

	ResultActions reset(String token, String password) throws Exception {
		return mvc.perform(csrf(post("/api/auth/reset-password")).contentType(MediaType.APPLICATION_JSON).content("""
				{"token":"%s","newPassword":"%s"}
				""".formatted(token, password)));
	}

	ResultActions login(String email, String password) throws Exception {
		return mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s"}
				""".formatted(email, password)));
	}

	/** Mail goes out on a virtual thread, so wait for it; filtered by recipient because tests share the mock. */
	List<SimpleMailMessage> mailTo(String email, int atLeast) throws InterruptedException {
		for (int i = 0; i < 50; i++) {
			var sent = Mockito.mockingDetails(mailSender).getInvocations().stream()
					.filter(inv -> inv.getMethod().getName().equals("send"))
					.map(inv -> inv.getArgument(0))
					.filter(SimpleMailMessage.class::isInstance).map(SimpleMailMessage.class::cast)
					.filter(m -> m.getTo() != null && List.of(m.getTo()).contains(email))
					.toList();
			if (sent.size() >= atLeast) {
				return sent;
			}
			Thread.sleep(100);
		}
		return List.of();
	}

	String tokenFromMail(String email, int nth) throws InterruptedException {
		var sent = mailTo(email, nth);
		assertTrue(sent.size() >= nth, "reset mail not sent");
		var m = sent.get(nth - 1);
		assertEquals("noreply@colony.com", m.getFrom());
		assertEquals(PasswordResetService.RESET_SUBJECT, m.getSubject());
		assertTrue(m.getText().contains("http://localhost:4200/reset-password?token="));
		return m.getText().replaceAll("(?s).*\\?token=(\\S+).*", "$1");
	}

	@Test
	void resetSetsNewPasswordRevokesSessionsAndTokenWorksOnce() throws Exception {
		var email = signup();
		var refresh = login(email, PASSWORD).andExpect(status().isOk()).andReturn().getResponse().getCookie("refresh_token").getValue();

		forgot(email.toUpperCase()).andExpect(status().isAccepted()).andExpect(content().string(""));
		var token = tokenFromMail(email, 1);

		reset(token, NEW_PASSWORD).andExpect(status().isNoContent());
		login(email, PASSWORD).andExpect(status().isUnauthorized());
		login(email, NEW_PASSWORD).andExpect(status().isOk());
		mvc.perform(csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", refresh)))
				.andExpect(status().isUnauthorized()); // the session from before the reset is gone
		reset(token, "An0therPass!").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_RESET_TOKEN));

		var changed = mailTo(email, 2);
		assertEquals(PasswordResetService.CHANGED_SUBJECT, changed.get(changed.size() - 1).getSubject());
	}

	@Test
	void unknownEmailGetsSameAnswerAndNoMail() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		forgot(email).andExpect(status().isAccepted()).andExpect(content().string(""));
		Thread.sleep(500);
		assertTrue(mailTo(email, 1).isEmpty());
	}

	@Test
	void newRequestReplacesOlderToken() throws Exception {
		var email = signup();
		forgot(email).andExpect(status().isAccepted());
		var first = tokenFromMail(email, 1);
		forgot(email).andExpect(status().isAccepted());
		var second = tokenFromMail(email, 2);

		reset(first, NEW_PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_RESET_TOKEN));
		reset(second, NEW_PASSWORD).andExpect(status().isNoContent());
	}

	@Test
	void expiredTokenIsRejected() throws Exception {
		var email = signup();
		forgot(email).andExpect(status().isAccepted());
		var token = tokenFromMail(email, 1);
		jdbc.update("UPDATE password_reset_tokens SET expires_at = now() - interval '1 minute' WHERE token_hash = ?",
				TokenService.hash(token));

		reset(token, NEW_PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_RESET_TOKEN));
		login(email, PASSWORD).andExpect(status().isOk());
	}

	@Test
	void unknownTokenIsRejected() throws Exception {
		reset("not-a-token", NEW_PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_RESET_TOKEN));
	}

	@Test
	void invalidInputGivesPerFieldErrors() throws Exception {
		forgot("not-an-email").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("validation_failed"))
				.andExpect(jsonPath("$.fields.email").exists());
		reset("", "password").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("validation_failed"))
				.andExpect(jsonPath("$.fields.token").exists())
				.andExpect(jsonPath("$.fields.newPassword").exists());
	}

	@Test
	void missingCsrfIsForbidden() throws Exception {
		mvc.perform(post("/api/auth/forgot-password").contentType(MediaType.APPLICATION_JSON).content("{\"email\":\"a@example.com\"}"))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
		mvc.perform(post("/api/auth/reset-password").contentType(MediaType.APPLICATION_JSON)
						.content("{\"token\":\"t\",\"newPassword\":\"%s\"}".formatted(NEW_PASSWORD)))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value("forbidden"));
	}

	@Test
	void tooManyRequestsPerEmailOrIpAreLimited() throws Exception {
		var email = UUID.randomUUID() + "@example.com";
		for (int i = 0; i < 5; i++) {
			forgot(email).andExpect(status().isAccepted()); // a new IP each time: only the email limit applies
		}
		forgot(email).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_TOO_MANY_ATTEMPTS));

		var ip = "10.1." + ThreadLocalRandom.current().nextInt(256) + "." + ThreadLocalRandom.current().nextInt(256);
		for (int i = 0; i < 5; i++) {
			forgot(UUID.randomUUID() + "@example.com", ip).andExpect(status().isAccepted());
		}
		forgot(UUID.randomUUID() + "@example.com", ip).andExpect(status().isTooManyRequests());
	}
}
