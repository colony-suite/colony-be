package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.colony.be.account.AccountService;
import com.colony.be.account.UserResponse;
import com.colony.be.identity.internal.PasswordResetToken;
import com.colony.be.identity.internal.PasswordResetTokenRepository;
import com.colony.be.shared.mail.MailService;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class PasswordResetServiceTest {

	PasswordResetTokenRepository resets = mock(PasswordResetTokenRepository.class);
	AccountService accounts = mock(AccountService.class);
	TokenService tokens = mock(TokenService.class);
	MailService mail = mock(MailService.class);
	AuthProperties props = new AuthProperties(null, Duration.ofMinutes(15), Duration.ofDays(1), Duration.ofDays(30), true, 5,
			Duration.ofMinutes(15), Duration.ofMinutes(30), "http://fe/reset-password", "http://fe",
			Duration.ofHours(24), Duration.ofMinutes(10), "http://fe/confirm-email");
	PasswordResetService service = new PasswordResetService(resets, accounts, tokens, mail, props);

	UUID userId = UUID.randomUUID();
	UserResponse user = new UserResponse(userId, "Ada", "ada@example.com", false, null, Instant.now(), true);

	PasswordResetToken stored(String raw, Instant expiresAt, Instant usedAt) {
		var t = new PasswordResetToken(userId, TokenService.hash(raw), expiresAt);
		ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(t, "usedAt", usedAt);
		when(resets.findByTokenHash(TokenService.hash(raw))).thenReturn(Optional.of(t));
		when(resets.markUsed(t.getId())).thenReturn(1);
		return t;
	}

	@Test
	void unknownEmailSavesAndSendsNothing() {
		when(accounts.findByEmail("nobody@example.com")).thenReturn(Optional.empty());
		service.request("nobody@example.com");
		verifyNoInteractions(resets, mail);
	}

	@Test
	void knownEmailReplacesOldTokensAndMailsLinkWithRawToken() {
		when(accounts.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
		service.request("ada@example.com");

		verify(resets).invalidateUnused(userId);
		var saved = ArgumentCaptor.forClass(PasswordResetToken.class);
		verify(resets).save(saved.capture());
		var body = ArgumentCaptor.forClass(String.class);
		verify(mail).send(eq("ada@example.com"), eq(PasswordResetService.RESET_SUBJECT), body.capture());

		var raw = body.getValue().replaceAll("(?s).*\\?token=(\\S+).*", "$1");
		assertTrue(body.getValue().contains("http://fe/reset-password?token=" + raw));
		assertEquals(TokenService.hash(raw), saved.getValue().getTokenHash());
		assertFalse(saved.getValue().getTokenHash().contains(raw)); // only the hash is stored
		var ttl = Duration.between(Instant.now(), saved.getValue().getExpiresAt());
		assertTrue(ttl.compareTo(Duration.ofMinutes(29)) > 0 && ttl.compareTo(Duration.ofMinutes(30)) <= 0);
	}

	@Test
	void validTokenSetsPasswordRevokesEverySessionAndMails() {
		stored("raw", Instant.now().plusSeconds(60), null);
		when(accounts.get(userId)).thenReturn(user);
		service.reset("raw", "N3wPassw0rd!");
		verify(accounts).resetPassword(userId, "N3wPassw0rd!");
		verify(tokens).revokeOtherSessions(userId, null);
		verify(mail).send(eq("ada@example.com"), eq(PasswordResetService.CHANGED_SUBJECT), anyString());
	}

	@Test
	void unknownTokenIsRejected() {
		when(resets.findByTokenHash(any())).thenReturn(Optional.empty());
		assertRejected("nope");
	}

	@Test
	void expiredTokenIsRejected() {
		stored("raw", Instant.now().minusSeconds(1), null);
		assertRejected("raw");
	}

	@Test
	void usedTokenIsRejected() {
		stored("raw", Instant.now().plusSeconds(60), Instant.now());
		assertRejected("raw");
	}

	@Test
	void tokenConsumedByAConcurrentResetIsRejected() {
		var t = stored("raw", Instant.now().plusSeconds(60), null);
		when(resets.markUsed(t.getId())).thenReturn(0);
		assertRejected("raw");
	}

	void assertRejected(String raw) {
		assertThrows(PasswordResetService.InvalidResetTokenException.class, () -> service.reset(raw, "N3wPassw0rd!"));
		verify(accounts, never()).resetPassword(any(), any());
		verify(tokens, never()).revokeOtherSessions(any(), any());
		verifyNoInteractions(mail);
	}
}
