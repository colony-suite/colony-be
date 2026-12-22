package com.colony.be.account;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.colony.be.account.internal.LinkedIdentity;
import com.colony.be.account.internal.LinkedIdentityRepository;
import com.colony.be.account.internal.User;
import com.colony.be.account.internal.UserRepository;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;

class AccountServiceTest {

	UserRepository users = mock(UserRepository.class);
	LinkedIdentityRepository identities = mock(LinkedIdentityRepository.class);
	BCryptPasswordEncoder encoder = new BCryptPasswordEncoder();
	ApplicationEventPublisher events = mock(ApplicationEventPublisher.class);
	AccountService service = new AccountService(users, identities, encoder, events);
	UUID id = UUID.randomUUID();

	User stored(String passwordHash) {
		var user = new User("Ada", "ada@example.com", passwordHash);
		org.springframework.test.util.ReflectionTestUtils.setField(user, "id", id);
		when(users.findById(id)).thenReturn(Optional.of(user));
		return user;
	}
	SignupRequest request = new SignupRequest("Ada", "  Ada@Example.COM ", "Passw0rd!", true);

	@Test
	void storesBcryptHashAndNormalizedEmail() {
		when(users.saveAndFlush(any(User.class))).thenAnswer(i -> i.getArgument(0));
		var saved = service.signup(request);
		assertEquals("ada@example.com", saved.email());
		var captor = org.mockito.ArgumentCaptor.forClass(User.class);
		org.mockito.Mockito.verify(users).saveAndFlush(captor.capture());
		assertNotEquals("Passw0rd!", captor.getValue().getPasswordHash());
		assertTrue(encoder.matches("Passw0rd!", captor.getValue().getPasswordHash()));
	}

	@Test
	void duplicateEmailIsReported() {
		when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));
		assertThrows(AccountService.DuplicateEmailException.class, () -> service.signup(request));
	}

	@Test
	void authenticateMatchesNormalizedEmailAndPassword() {
		var user = new User("Ada", "ada@example.com", encoder.encode("Passw0rd!"));
		when(users.findByEmail("ada@example.com")).thenReturn(java.util.Optional.of(user));
		assertEquals("ada@example.com", service.authenticate(" ADA@example.com", "Passw0rd!").orElseThrow().email());
		assertTrue(service.authenticate("ada@example.com", "wrong").isEmpty());
	}

	@Test
	void authenticateRejectsUnknownEmailSocialOnlyUserAndOverlongPassword() {
		when(users.findByEmail(any())).thenReturn(java.util.Optional.empty());
		assertTrue(service.authenticate("nobody@example.com", "Passw0rd!").isEmpty());

		when(users.findByEmail("social@example.com")).thenReturn(java.util.Optional.of(new User("S", "social@example.com", null)));
		assertTrue(service.authenticate("social@example.com", "Passw0rd!").isEmpty());

		assertTrue(service.authenticate("ada@example.com", "é".repeat(40)).isEmpty()); // 80 bytes: BCrypt would throw
	}

	@Test
	void updateProfileChangesOnlyGivenFieldsAndEmptyAvatarClears() {
		var user = stored(null);
		var r = service.updateProfile(id, new UpdateProfileRequest(null, "https://example.com/a.png"));
		assertEquals("Ada", r.name());
		assertEquals("https://example.com/a.png", r.avatarUrl());

		r = service.updateProfile(id, new UpdateProfileRequest("  Grace ", null));
		assertEquals("Grace", r.name());
		assertEquals("https://example.com/a.png", user.getAvatarUrl());

		assertEquals(null, service.updateProfile(id, new UpdateProfileRequest(null, "")).avatarUrl());
	}

	@Test
	void changePasswordNeedsTheCurrentOne() {
		var user = stored(encoder.encode("Passw0rd!"));
		service.changePassword(id, "Passw0rd!", "N3w-passw0rd");
		assertTrue(encoder.matches("N3w-passw0rd", user.getPasswordHash()));

		assertThrows(AccountService.InvalidPasswordException.class, () -> service.changePassword(id, "Passw0rd!", "Other-1pass"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.changePassword(id, "é".repeat(40), "Other-1pass"));
		assertTrue(encoder.matches("N3w-passw0rd", user.getPasswordHash()));
	}

	@Test
	void socialOnlyUserCantChangePasswordOrDeleteWithOne() {
		stored(null);
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.changePassword(id, "Passw0rd!", "N3w-passw0rd"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, "Passw0rd!"));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).delete(any());
	}

	@Test
	void deleteChecksPasswordThenRemovesUserAndPublishesEvent() {
		var user = stored(encoder.encode("Passw0rd!"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, "wrong"));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).delete(any());
		org.mockito.Mockito.verifyNoInteractions(events);

		service.delete(id, "Passw0rd!");
		org.mockito.Mockito.verify(users).delete(user);
		var event = org.mockito.ArgumentCaptor.forClass(AccountDeleted.class);
		org.mockito.Mockito.verify(events).publishEvent(event.capture());
		assertEquals(id, event.getValue().userId());
	}

	@Test
	void unknownUserIsNotFound() {
		when(users.findById(id)).thenReturn(Optional.empty());
		assertThrows(java.util.NoSuchElementException.class, () -> service.get(id));
	}

	@Test
	void findByEmailNormalizesAndIsEmptyWhenUnknown() {
		var user = stored(null);
		when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
		assertEquals(id, service.findByEmail(" ADA@Example.com ").orElseThrow().id());
		assertTrue(service.findByEmail("nobody@example.com").isEmpty());
	}

	@Test
	void resetPasswordStoresNewHashWithoutOldPassword() {
		var user = stored(null); // a Google/GitHub-only user gets a first password
		service.resetPassword(id, "N3wPassw0rd!");
		assertTrue(encoder.matches("N3wPassw0rd!", user.getPasswordHash()));
	}

	// --- Google/GitHub sign-in

	@Test
	void knownIdentitySignsInItsUserWithoutChanges() {
		var user = stored(encoder.encode("Passw0rd!"));
		when(identities.findByProviderAndProviderUserId("github", "42")).thenReturn(Optional.of(new LinkedIdentity(id, "github", "42")));
		var r = service.signInWithProvider("github", "42", null, "Other", null);
		assertEquals(id, r.user().id());
		assertEquals(false, r.revokeSessions());
		assertTrue(user.getPasswordHash() != null);
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void newIdentityWithoutVerifiedEmailIsRefused() {
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		assertThrows(AccountService.NoVerifiedEmailException.class, () -> service.signInWithProvider("github", "42", null, "Ada", null));
		assertThrows(AccountService.NoVerifiedEmailException.class, () -> service.signInWithProvider("github", "42", " ", "Ada", null));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void newIdentityCreatesVerifiedPasswordlessAccountAndLinksIt() {
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail("ada@example.com")).thenReturn(Optional.empty());
		when(users.save(any(User.class))).thenAnswer(i -> {
			User u = i.getArgument(0);
			org.springframework.test.util.ReflectionTestUtils.setField(u, "id", id);
			return u;
		});
		var r = service.signInWithProvider("google", "sub-1", "Ada@Example.com", " Ada L ", "https://img/a.png");
		assertEquals("ada@example.com", r.user().email());
		assertEquals("Ada L", r.user().name());
		assertEquals("https://img/a.png", r.user().avatarUrl());
		assertTrue(r.user().emailVerified());
		assertEquals(false, r.revokeSessions());
		var created = org.mockito.ArgumentCaptor.forClass(User.class);
		org.mockito.Mockito.verify(users).save(created.capture());
		assertEquals(null, created.getValue().getPasswordHash());
		var link = org.mockito.ArgumentCaptor.forClass(LinkedIdentity.class);
		org.mockito.Mockito.verify(identities).save(link.capture());
		assertEquals(id, link.getValue().getUserId());
		assertEquals("google", link.getValue().getProvider());
		assertEquals("sub-1", link.getValue().getProviderUserId());
	}

	@Test
	void missingNameFallsBackToEmailAndLongValuesAreCut() {
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail(any())).thenReturn(Optional.empty());
		when(users.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
		assertEquals("ada", service.signInWithProvider("github", "1", "ada@example.com", null, null).user().name());
		var r = service.signInWithProvider("github", "2", "ada@example.com", "x".repeat(150), "https://" + "a".repeat(2050));
		assertEquals(100, r.user().name().length());
		assertEquals(null, r.user().avatarUrl());
	}

	@Test
	void verifiedExistingAccountIsLinkedAndKeepsItsPassword() {
		var user = stored(encoder.encode("Passw0rd!"));
		user.verifyEmail();
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
		var r = service.signInWithProvider("google", "sub-1", "ada@example.com", "Someone", "https://img/x.png");
		assertEquals(id, r.user().id());
		assertEquals("Ada", r.user().name()); // the profile is left alone
		assertEquals(false, r.revokeSessions());
		assertTrue(encoder.matches("Passw0rd!", user.getPasswordHash()));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).save(any());
		org.mockito.Mockito.verify(identities).save(any(LinkedIdentity.class));
	}

	@Test
	void unverifiedExistingAccountLosesPasswordAndSessionsOnLinking() {
		var user = stored(encoder.encode("Passw0rd!"));
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
		var r = service.signInWithProvider("github", "42", "ada@example.com", "Ada", null);
		assertEquals(id, r.user().id());
		assertTrue(r.revokeSessions());
		assertTrue(r.user().emailVerified());
		assertEquals(null, user.getPasswordHash());
	}
}
