package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.doThrow;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import com.colony.be.account.AccountService;
import com.colony.be.account.UserResponse;
import com.colony.be.identity.internal.EmailChangeToken;
import com.colony.be.identity.internal.EmailChangeTokenRepository;
import com.colony.be.shared.mail.MailService;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import org.springframework.test.util.ReflectionTestUtils;

class EmailChangeServiceTest {

	EmailChangeTokenRepository changes = mock(EmailChangeTokenRepository.class);
	AccountService accounts = mock(AccountService.class);
	TokenService tokens = mock(TokenService.class);
	MailService mail = mock(MailService.class);
	AuthProperties props = TokenServiceTest.props(null, Duration.ofMinutes(15));
	EmailChangeService service = new EmailChangeService(changes, accounts, tokens, mail, props);

	UUID userId = UUID.randomUUID();
	UUID sid = UUID.randomUUID();

	void user(boolean hasPassword) {
		when(accounts.get(userId)).thenReturn(new UserResponse(userId, "Ada", "ada@example.com", true, null, Instant.now(), hasPassword));
		when(accounts.findByEmail(any())).thenReturn(Optional.empty());
	}

	EmailChangeToken stored(String raw, Instant expiresAt, Instant usedAt) {
		var t = new EmailChangeToken(userId, "new@example.com", TokenService.hash(raw), expiresAt);
		ReflectionTestUtils.setField(t, "id", UUID.randomUUID());
		ReflectionTestUtils.setField(t, "usedAt", usedAt);
		when(changes.findByTokenHash(TokenService.hash(raw))).thenReturn(Optional.of(t));
		when(changes.markUsed(t.getId())).thenReturn(1);
		return t;
	}

	@Test
	void requestChecksPasswordReplacesOldLinksAndMailsNewAddress() {
		user(true);
		service.request(userId, sid, " New@Example.com ", "Passw0rd!");

		verify(accounts).checkPassword(userId, "Passw0rd!");
		verify(changes).invalidateUnused(userId);
		var saved = ArgumentCaptor.forClass(EmailChangeToken.class);
		verify(changes).save(saved.capture());
		var body = ArgumentCaptor.forClass(String.class);
		verify(mail).send(eq("new@example.com"), eq(EmailChangeService.CONFIRM_SUBJECT), body.capture());

		var raw = body.getValue().replaceAll("(?s).*\\?token=(\\S+).*", "$1");
		assertTrue(body.getValue().contains("http://fe/confirm-email?token=" + raw));
		assertEquals(TokenService.hash(raw), saved.getValue().getTokenHash());
		assertFalse(saved.getValue().getTokenHash().contains(raw));
		assertEquals("new@example.com", saved.getValue().getNewEmail());
		var ttl = Duration.between(Instant.now(), saved.getValue().getExpiresAt());
		assertTrue(ttl.compareTo(Duration.ofHours(23)) > 0 && ttl.compareTo(Duration.ofHours(24)) <= 0);
	}

	@Test
	void wrongPasswordSendsNothing() {
		user(true);
		doThrow(new AccountService.InvalidPasswordException()).when(accounts).checkPassword(userId, "bad");
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.request(userId, sid, "new@example.com", "bad"));
		assertNothingSent();
	}

	@Test
	void sameEmailInAnyCaseIsRejected() {
		user(true);
		assertThrows(EmailChangeService.SameEmailException.class, () -> service.request(userId, sid, "ADA@example.com", "Passw0rd!"));
		assertNothingSent();
	}

	@Test
	void takenEmailIsRejected() {
		user(true);
		when(accounts.findByEmail("new@example.com")).thenReturn(Optional.of(
				new UserResponse(UUID.randomUUID(), "Bob", "new@example.com", true, null, Instant.now(), true)));
		assertThrows(AccountService.DuplicateEmailException.class, () -> service.request(userId, sid, "new@example.com", "Passw0rd!"));
		assertNothingSent();
	}

	@Test
	void passwordlessUserWithRecentSignInNeedsNoPassword() {
		user(false);
		when(tokens.sessionCreatedAt(userId, sid)).thenReturn(Optional.of(Instant.now().minus(Duration.ofMinutes(5))));
		service.request(userId, sid, "new@example.com", null);
		verify(accounts, never()).checkPassword(any(), any());
		verify(mail).send(eq("new@example.com"), eq(EmailChangeService.CONFIRM_SUBJECT), anyString());
	}

	@Test
	void passwordlessUserWithOldSessionMustSignInAgain() {
		user(false);
		when(tokens.sessionCreatedAt(userId, sid)).thenReturn(Optional.of(Instant.now().minus(Duration.ofMinutes(11))));
		assertThrows(EmailChangeService.ReauthRequiredException.class, () -> service.request(userId, sid, "new@example.com", null));
		assertNothingSent();
	}

	@Test
	void passwordlessUserWithoutKnownSessionMustSignInAgain() {
		user(false);
		when(tokens.sessionCreatedAt(any(), any())).thenReturn(Optional.empty());
		assertThrows(EmailChangeService.ReauthRequiredException.class, () -> service.request(userId, sid, "new@example.com", null));
		assertThrows(EmailChangeService.ReauthRequiredException.class, () -> service.request(userId, null, "new@example.com", null));
		assertNothingSent();
	}

	@Test
	void confirmSwapsEmailKeepsOwnSessionAndMailsOldAddress() {
		stored("raw", Instant.now().plusSeconds(60), null);
		user(true);
		service.confirm("raw", userId, sid);
		verify(accounts).changeEmail(userId, "new@example.com");
		verify(tokens).revokeOtherSessions(userId, sid);
		var body = ArgumentCaptor.forClass(String.class);
		verify(mail).send(eq("ada@example.com"), eq(EmailChangeService.CHANGED_SUBJECT), body.capture());
		assertTrue(body.getValue().contains("new@example.com"));
	}

	@Test
	void confirmSignedOutOrAsSomeoneElseRevokesEverySession() {
		stored("a", Instant.now().plusSeconds(60), null);
		stored("b", Instant.now().plusSeconds(60), null);
		user(true);
		service.confirm("a", null, null);
		service.confirm("b", UUID.randomUUID(), sid);
		verify(tokens, org.mockito.Mockito.times(2)).revokeOtherSessions(userId, null);
	}

	@Test
	void confirmToTakenAddressFailsBeforeRevokingOrMailing() {
		stored("raw", Instant.now().plusSeconds(60), null);
		user(true);
		doThrow(new AccountService.DuplicateEmailException()).when(accounts).changeEmail(userId, "new@example.com");
		assertThrows(AccountService.DuplicateEmailException.class, () -> service.confirm("raw", userId, sid));
		verify(tokens, never()).revokeOtherSessions(any(), any());
		verifyNoInteractions(mail);
	}

	@Test
	void unknownTokenIsRejected() {
		when(changes.findByTokenHash(any())).thenReturn(Optional.empty());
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
	void tokenConsumedByAConcurrentConfirmIsRejected() {
		var t = stored("raw", Instant.now().plusSeconds(60), null);
		when(changes.markUsed(t.getId())).thenReturn(0);
		assertRejected("raw");
	}

	void assertRejected(String raw) {
		assertThrows(EmailChangeService.InvalidEmailTokenException.class, () -> service.confirm(raw, userId, sid));
		verify(accounts, never()).changeEmail(any(), any());
		verify(tokens, never()).revokeOtherSessions(any(), any());
		verifyNoInteractions(mail);
	}

	void assertNothingSent() {
		verify(changes, never()).save(any());
		verifyNoInteractions(mail);
	}
}
