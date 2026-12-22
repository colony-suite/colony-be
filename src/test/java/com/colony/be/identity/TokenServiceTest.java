package com.colony.be.identity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import com.colony.be.identity.internal.RefreshToken;
import com.colony.be.identity.internal.RefreshTokenRepository;
import java.time.Duration;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

class TokenServiceTest {

	RefreshTokenRepository repo = mock(RefreshTokenRepository.class);
	UUID userId = UUID.randomUUID();
	UUID family = UUID.randomUUID();

	static AuthProperties props(String secret, Duration accessTtl) {
		return new AuthProperties(secret, accessTtl, Duration.ofDays(1), Duration.ofDays(30), true, 5, Duration.ofMinutes(15));
	}

	TokenService service = new TokenService(repo, props(null, Duration.ofMinutes(15)));

	RefreshToken stored(String raw, Instant expiresAt) {
		var t = new RefreshToken(userId, TokenService.hash(raw), family, expiresAt, true);
		when(repo.findByTokenHash(TokenService.hash(raw))).thenReturn(Optional.of(t));
		return t;
	}

	@Test
	void accessTokenRoundTripsAndRejectsTamperingAndForeignKeys() {
		var token = service.accessToken(userId);
		assertEquals(Optional.of(userId), service.verifyAccessToken(token).map(TokenService.AccessToken::userId));
		assertTrue(service.verifyAccessToken(token).orElseThrow().issuedAt() != null);
		assertTrue(service.verifyAccessToken(token.substring(0, token.length() - 2) + "xx").isEmpty());
		assertTrue(service.verifyAccessToken("garbage").isEmpty());
		// signed by another key
		assertTrue(new TokenService(repo, props(null, Duration.ofMinutes(15))).verifyAccessToken(token).isEmpty());
		// a configured secret works the same way
		var configured = new TokenService(repo, props("x".repeat(32), Duration.ofMinutes(15)));
		assertEquals(Optional.of(userId), configured.verifyAccessToken(configured.accessToken(userId)).map(TokenService.AccessToken::userId));
	}

	@Test
	void shortSecretFailsFast() {
		assertThrows(IllegalStateException.class, () -> new TokenService(repo, props("too-short", Duration.ofMinutes(15))));
	}

	@Test
	void refreshTokenIsStoredOnlyAsHashWithKeepLoggedInLifetime() {
		var raw = service.issueRefreshToken(userId, true);
		var saved = ArgumentCaptor.forClass(RefreshToken.class);
		verify(repo).save(saved.capture());
		assertNotEquals(raw, saved.getValue().getTokenHash());
		assertEquals(TokenService.hash(raw), saved.getValue().getTokenHash());
		assertTrue(saved.getValue().getExpiresAt().isAfter(Instant.now().plus(Duration.ofDays(29))));
	}

	@Test
	void rotateIssuesSuccessorInSameFamily() {
		stored("old", Instant.now().plusSeconds(60));
		when(repo.markUsed(any())).thenReturn(1);
		var rotated = service.rotate("old").orElseThrow();
		assertEquals(userId, rotated.userId());
		assertNotEquals("old", rotated.refreshToken());
		var saved = ArgumentCaptor.forClass(RefreshToken.class);
		verify(repo).save(saved.capture());
		assertEquals(family, saved.getValue().getFamilyId());
		verify(repo, never()).revokeFamily(any());
	}

	@Test
	void reusedTokenRevokesWholeFamily() {
		stored("old", Instant.now().plusSeconds(60));
		when(repo.markUsed(any())).thenReturn(0);
		assertTrue(service.rotate("old").isEmpty());
		verify(repo).revokeFamily(family);
		verify(repo, never()).save(any());
	}

	@Test
	void revokedTokenRevokesFamilyAgain() {
		var t = stored("old", Instant.now().plusSeconds(60));
		org.springframework.test.util.ReflectionTestUtils.setField(t, "revoked", true);
		assertTrue(service.rotate("old").isEmpty());
		verify(repo).revokeFamily(family);
		verify(repo, never()).markUsed(any());
	}

	@Test
	void expiredOrUnknownTokenIsRejected() {
		stored("old", Instant.now().minusSeconds(1));
		when(repo.markUsed(any())).thenReturn(1);
		assertTrue(service.rotate("old").isEmpty());
		assertTrue(service.rotate("unknown").isEmpty());
		verify(repo, never()).save(any());
	}

	@Test
	void revokeKillsFamily() {
		stored("old", Instant.now().plusSeconds(60));
		service.revoke("old");
		service.revoke("unknown");
		verify(repo).revokeFamily(family);
	}
}
