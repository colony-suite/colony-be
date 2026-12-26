package com.colony.be.identity;

import static com.colony.be.identity.AuthIT.PASSWORD;
import static com.colony.be.identity.AuthIT.csrf;
import static com.colony.be.identity.AuthIT.value;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.colony.be.account.AccountConstants;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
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
class EmailChangeIT {

	@Autowired
	MockMvc mvc;
	@Autowired
	JdbcTemplate jdbc;
	@MockitoBean
	JavaMailSender mailSender; // captures mail instead of sending it to Mailpit

	/** One login: its access cookie and refresh token. */
	record Session(Cookie access, String refresh) {
	}

	static String randomEmail() {
		return UUID.randomUUID() + "@example.com";
	}

	String signup() throws Exception {
		var email = randomEmail();
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Ada","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(email, PASSWORD))).andExpect(status().isCreated());
		return email;
	}

	ResultActions login(String email) throws Exception {
		return mvc.perform(csrf(post("/api/auth/login")).contentType(MediaType.APPLICATION_JSON).content("""
				{"email":"%s","password":"%s"}
				""".formatted(email, PASSWORD)));
	}

	Session session(String email) throws Exception {
		var res = login(email).andExpect(status().isOk());
		return new Session(new Cookie("access_token", value(res, "access_token")), value(res, "refresh_token"));
	}

	ResultActions change(Session s, String newEmail, String password) throws Exception {
		var pw = password == null ? "null" : "\"" + password + "\"";
		return mvc.perform(csrf(post("/api/account/email")).cookie(s.access()).contentType(MediaType.APPLICATION_JSON)
				.content("{\"newEmail\":\"%s\",\"password\":%s}".formatted(newEmail, pw)));
	}

	ResultActions confirm(String token, Cookie... access) throws Exception {
		var b = csrf(post("/api/account/email/confirm")).contentType(MediaType.APPLICATION_JSON)
				.content("{\"token\":\"%s\"}".formatted(token));
		return mvc.perform(access.length == 0 ? b : b.cookie(access));
	}

	ResultActions refresh(Session s) throws Exception {
		return mvc.perform(csrf(post("/api/auth/refresh")).cookie(new Cookie("refresh_token", s.refresh())));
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
		assertTrue(sent.size() >= nth, "confirmation mail not sent");
		var m = sent.get(nth - 1);
		assertEquals("noreply@colony.com", m.getFrom());
		assertEquals(EmailChangeService.CONFIRM_SUBJECT, m.getSubject());
		assertTrue(m.getText().contains("http://localhost:4200/confirm-email?token="));
		return m.getText().replaceAll("(?s).*\\?token=(\\S+).*", "$1");
	}

	@Test
	void confirmSwapsEmailKeepsThisSessionSignsOutOthersAndTellsOldAddress() throws Exception {
		var old = signup();
		var mine = session(old);
		var other = session(old);
		var fresh = randomEmail();

		change(mine, fresh.toUpperCase(), PASSWORD).andExpect(status().isAccepted()).andExpect(content().string(""));
		var token = tokenFromMail(fresh, 1);
		confirm(token, mine.access()).andExpect(status().isNoContent());

		login(old).andExpect(status().isUnauthorized());
		login(fresh).andExpect(status().isOk());
		mvc.perform(get("/api/account/me").cookie(mine.access())).andExpect(status().isOk())
				.andExpect(jsonPath("$.email").value(fresh)).andExpect(jsonPath("$.emailVerified").value(true));
		refresh(other).andExpect(status().isUnauthorized());
		refresh(mine).andExpect(status().isNoContent());

		var changed = mailTo(old, 1);
		assertEquals(EmailChangeService.CHANGED_SUBJECT, changed.getLast().getSubject());
		assertTrue(changed.getLast().getText().contains(fresh));

		confirm(token).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_TOKEN));
	}

	@Test
	void confirmSignedOutSignsOutEverySession() throws Exception {
		var s = session(signup());
		var fresh = randomEmail();
		change(s, fresh, PASSWORD).andExpect(status().isAccepted());
		confirm(tokenFromMail(fresh, 1)).andExpect(status().isNoContent());
		refresh(s).andExpect(status().isUnauthorized());
	}

	@Test
	void requestRejectsBadInput() throws Exception {
		var email = signup();
		var s = session(email);
		change(s, "not-an-email", PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value("validation_failed")).andExpect(jsonPath("$.fields.newEmail").exists());
		change(s, email.toUpperCase(), PASSWORD).andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_SAME_EMAIL));
		change(s, randomEmail(), "Wr0ng-pass!").andExpect(status().isBadRequest())
				.andExpect(jsonPath("$.error").value(AccountConstants.ERROR_INVALID_PASSWORD));
		change(s, signup(), PASSWORD).andExpect(status().isConflict())
				.andExpect(jsonPath("$.error").value(AccountConstants.ERROR_EMAIL_TAKEN));
	}

	@Test
	void requestNeedsSessionAndCsrf() throws Exception {
		var body = "{\"newEmail\":\"%s\",\"password\":\"%s\"}".formatted(randomEmail(), PASSWORD);
		mvc.perform(csrf(post("/api/account/email")).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isUnauthorized()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_UNAUTHORIZED));
		mvc.perform(post("/api/account/email").cookie(session(signup()).access()).contentType(MediaType.APPLICATION_JSON).content(body))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_FORBIDDEN));
	}

	@Test
	void confirmRejectsBadTokensAndMissingCsrf() throws Exception {
		confirm("").andExpect(status().isBadRequest()).andExpect(jsonPath("$.fields.token").exists());
		confirm("nope").andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_TOKEN));
		mvc.perform(post("/api/account/email/confirm").contentType(MediaType.APPLICATION_JSON).content("{\"token\":\"x\"}"))
				.andExpect(status().isForbidden()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_FORBIDDEN));
	}

	@Test
	void newRequestReplacesOlderTokenAndExpiredTokenFails() throws Exception {
		var s = session(signup());
		var first = randomEmail();
		var second = randomEmail();
		change(s, first, PASSWORD).andExpect(status().isAccepted());
		var firstToken = tokenFromMail(first, 1);
		change(s, second, PASSWORD).andExpect(status().isAccepted());
		var secondToken = tokenFromMail(second, 1);

		confirm(firstToken).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_TOKEN));
		jdbc.update("UPDATE email_change_tokens SET expires_at = now() - interval '1 minute' WHERE new_email = ?", second);
		confirm(secondToken).andExpect(status().isBadRequest()).andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_INVALID_TOKEN));
	}

	@Test
	void addressTakenBeforeConfirmIsConflictAndChangesNothing() throws Exception {
		var email = signup();
		var s = session(email);
		var fresh = randomEmail();
		change(s, fresh, PASSWORD).andExpect(status().isAccepted());
		var token = tokenFromMail(fresh, 1);
		mvc.perform(csrf(post("/api/auth/signup")).contentType(MediaType.APPLICATION_JSON).content("""
				{"name":"Bob","email":"%s","password":"%s","acceptedTerms":true}
				""".formatted(fresh, PASSWORD))).andExpect(status().isCreated());

		confirm(token).andExpect(status().isConflict()).andExpect(jsonPath("$.error").value(AccountConstants.ERROR_EMAIL_TAKEN));
		login(email).andExpect(status().isOk());
		refresh(s).andExpect(status().isNoContent()); // rolled back: no session was revoked
		assertEquals(1, jdbc.queryForObject("SELECT count(*) FROM email_change_tokens WHERE new_email = ? AND used_at IS NULL",
				Integer.class, fresh)); // the token is still unused
	}

	@Test
	void passwordlessUserNeedsARecentSignIn() throws Exception {
		var email = signup();
		var s = session(email);
		jdbc.update("UPDATE users SET password_hash = NULL WHERE email = ?", email);

		var fresh = randomEmail();
		change(s, fresh, null).andExpect(status().isAccepted());
		tokenFromMail(fresh, 1);

		jdbc.update("UPDATE refresh_tokens SET session_created_at = now() - interval '1 hour' "
				+ "WHERE user_id = (SELECT id FROM users WHERE email = ?)", email);
		change(s, randomEmail(), null).andExpect(status().isForbidden())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_REAUTH_REQUIRED));
	}

	@Test
	void tooManyRequestsAreLimited() throws Exception {
		var s = session(signup());
		for (int i = 0; i < 5; i++) {
			change(s, randomEmail(), PASSWORD).andExpect(status().isAccepted());
		}
		change(s, randomEmail(), PASSWORD).andExpect(status().isTooManyRequests())
				.andExpect(jsonPath("$.error").value(SecurityConstants.ERROR_TOO_MANY_ATTEMPTS));
	}
}
