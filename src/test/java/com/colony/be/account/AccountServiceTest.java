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
import java.util.List;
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
	com.colony.be.account.internal.AvatarRepository avatars = mock(com.colony.be.account.internal.AvatarRepository.class);
	AccountService service = new AccountService(users, identities, encoder, events, avatars, "https://colony.test");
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
	void socialOnlyUserSetsAFirstPasswordWithoutACurrentOne() {
		var user = stored(null);
		assertEquals(false, service.get(id).hasPassword());
		service.changePassword(id, null, "N3w-passw0rd");
		assertTrue(encoder.matches("N3w-passw0rd", user.getPasswordHash()));
		assertEquals(true, service.get(id).hasPassword());
	}

	@Test
	void userWithPasswordMustGiveTheCurrentOne() {
		stored(encoder.encode("Passw0rd!"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.changePassword(id, null, "N3w-passw0rd"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, null, "ada@example.com"));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).delete(any());
	}

	@Test
	void socialOnlyUserDeletesByConfirmingTheirEmail() {
		var user = stored(null);
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, "Passw0rd!", null));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, null, "other@example.com"));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).delete(any());
		service.delete(id, null, " ADA@example.com ");
		org.mockito.Mockito.verify(users).delete(user);
	}

	@Test
	void deleteChecksPasswordThenRemovesUserAndPublishesEvent() {
		var user = stored(encoder.encode("Passw0rd!"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.delete(id, "wrong", null));
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).delete(any());
		org.mockito.Mockito.verifyNoInteractions(events);

		service.delete(id, "Passw0rd!", null);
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
	void knownIdentitySignsInItsUserAndRefreshesOnlyTheIdentityDetails() {
		var user = stored(encoder.encode("Passw0rd!"));
		var identity = new LinkedIdentity(id, "github", "42", "old@example.com", "octo");
		when(identities.findByProviderAndProviderUserId("github", "42")).thenReturn(Optional.of(identity));
		var r = service.signInWithProvider("github", "42", null, "octocat", "Other", null);
		assertEquals("old@example.com", identity.getEmail()); // null keeps it
		assertEquals("octocat", identity.getUsername());
		assertEquals("Ada", r.user().name());
		assertEquals(id, r.user().id());
		assertEquals(false, r.revokeSessions());
		assertTrue(user.getPasswordHash() != null);
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void newIdentityWithoutVerifiedEmailIsRefused() {
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		assertThrows(AccountService.NoVerifiedEmailException.class, () -> service.signInWithProvider("github", "42", null, null, "Ada", null));
		assertThrows(AccountService.NoVerifiedEmailException.class, () -> service.signInWithProvider("github", "42", " ", null, "Ada", null));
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
		var r = service.signInWithProvider("google", "sub-1", "Ada@Example.com", null, " Ada L ", "https://img/a.png");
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
		assertEquals("Ada@Example.com", link.getValue().getEmail());
		assertTrue(link.getValue().getLinkedAt() != null);
	}

	@Test
	void missingNameFallsBackToEmailAndLongValuesAreCut() {
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail(any())).thenReturn(Optional.empty());
		when(users.save(any(User.class))).thenAnswer(i -> i.getArgument(0));
		assertEquals("ada", service.signInWithProvider("github", "1", "ada@example.com", null, null, null).user().name());
		var r = service.signInWithProvider("github", "2", "ada@example.com", null, "x".repeat(150), "https://" + "a".repeat(2050));
		assertEquals(100, r.user().name().length());
		assertEquals(null, r.user().avatarUrl());
	}

	@Test
	void verifiedExistingAccountIsLinkedAndKeepsItsPassword() {
		var user = stored(encoder.encode("Passw0rd!"));
		user.verifyEmail();
		when(identities.findByProviderAndProviderUserId(any(), any())).thenReturn(Optional.empty());
		when(users.findByEmail("ada@example.com")).thenReturn(Optional.of(user));
		var r = service.signInWithProvider("google", "sub-1", "ada@example.com", null, "Someone", "https://img/x.png");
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
		var r = service.signInWithProvider("github", "42", "ada@example.com", null, "Ada", null);
		assertEquals(id, r.user().id());
		assertTrue(r.revokeSessions());
		assertTrue(r.user().emailVerified());
		assertEquals(null, user.getPasswordHash());
	}

	// --- link while signed in

	@Test
	void linkAttachesIdentityWhateverItsEmailAndLeavesUserAlone() {
		when(users.existsById(id)).thenReturn(true);
		when(identities.findByProviderAndProviderUserId("github", "42")).thenReturn(Optional.empty());
		service.linkProvider(id, "github", "42", "other@example.com", "octo");
		service.linkProvider(id, "google", "sub-1", null, null);
		var link = org.mockito.ArgumentCaptor.forClass(LinkedIdentity.class);
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.times(2)).save(link.capture());
		assertEquals(id, link.getAllValues().get(0).getUserId());
		assertEquals("42", link.getAllValues().get(0).getProviderUserId());
		assertEquals("other@example.com", link.getAllValues().get(0).getEmail());
		assertEquals("octo", link.getAllValues().get(0).getUsername());
		assertEquals(null, link.getAllValues().get(1).getEmail());
		org.mockito.Mockito.verify(users, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void linkRefusesIdentityOfAnotherUser() {
		when(users.existsById(id)).thenReturn(true);
		when(identities.findByProviderAndProviderUserId("github", "42"))
				.thenReturn(Optional.of(new LinkedIdentity(UUID.randomUUID(), "github", "42", null, null)));
		assertThrows(AccountService.IdentityInUseException.class, () -> service.linkProvider(id, "github", "42", null, null));
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void linkRefusesSecondIdentityOfAProvider() {
		when(users.existsById(id)).thenReturn(true);
		when(identities.findByProviderAndProviderUserId("github", "42"))
				.thenReturn(Optional.of(new LinkedIdentity(id, "github", "42", null, null)));
		assertThrows(AccountService.ProviderAlreadyLinkedException.class, () -> service.linkProvider(id, "github", "42", null, null));
		when(identities.findByProviderAndProviderUserId("github", "43")).thenReturn(Optional.empty());
		when(identities.existsByUserIdAndProvider(id, "github")).thenReturn(true);
		assertThrows(AccountService.ProviderAlreadyLinkedException.class, () -> service.linkProvider(id, "github", "43", null, null));
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void linkForUnknownUserIsNotFound() {
		assertThrows(java.util.NoSuchElementException.class, () -> service.linkProvider(id, "github", "42", null, null));
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).save(any());
	}

	// --- linked accounts

	@Test
	void identitiesAreListedWithTheirDetails() {
		when(identities.findByUserIdOrderByLinkedAt(id)).thenReturn(List.of(new LinkedIdentity(id, "github", "42", "a@x.com", "octo")));
		var list = service.identities(id);
		assertEquals(1, list.size());
		assertEquals("github", list.get(0).provider());
		assertEquals("a@x.com", list.get(0).email());
		assertEquals("octo", list.get(0).username());
		assertTrue(list.get(0).linkedAt() != null);
	}

	@Test
	void unlinkDeletesWhenAnotherWayToSignInIsLeft() {
		stored(null);
		when(identities.existsByUserIdAndProvider(id, "github")).thenReturn(true);
		when(identities.existsByUserIdAndProviderNot(id, "github")).thenReturn(true);
		service.unlink(id, "github");
		org.mockito.Mockito.verify(identities).deleteByUserIdAndProvider(id, "github");
	}

	@Test
	void userWithPasswordCanUnlinkTheirOnlyProvider() {
		stored(encoder.encode("Passw0rd!"));
		when(identities.existsByUserIdAndProvider(id, "google")).thenReturn(true);
		service.unlink(id, "google");
		org.mockito.Mockito.verify(identities).deleteByUserIdAndProvider(id, "google");
	}

	@Test
	void unlinkingTheLastWayToSignInIsRefused() {
		stored(null);
		when(identities.existsByUserIdAndProvider(id, "github")).thenReturn(true);
		assertThrows(AccountService.LastSignInMethodException.class, () -> service.unlink(id, "github"));
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).deleteByUserIdAndProvider(any(), any());
	}

	@Test
	void unlinkingAProviderThatIsNotLinkedIsNotFound() {
		stored(null);
		assertThrows(java.util.NoSuchElementException.class, () -> service.unlink(id, "gitlab"));
		org.mockito.Mockito.verify(identities, org.mockito.Mockito.never()).deleteByUserIdAndProvider(any(), any());
	}

	static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n', 0, 0};

	@Test
	void imageTypeComesFromTheBytes() {
		assertEquals("image/jpeg", AccountService.imageType(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF, 0}));
		assertEquals("image/png", AccountService.imageType(PNG));
		assertEquals("image/webp", AccountService.imageType("RIFF\0\0\0\0WEBPVP8 ".getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)));
		for (var bad : List.of("GIF89a", "<svg xmlns=\"http://www.w3.org/2000/svg\"/>", "RIFF\0\0\0\0WAVE", "", "\u00ff\u00d8")) {
			assertThrows(AccountService.UnsupportedImageException.class,
					() -> AccountService.imageType(bad.getBytes(java.nio.charset.StandardCharsets.ISO_8859_1)), bad);
		}
	}

	@Test
	void uploadStoresThePhotoAndPointsAvatarUrlAtIt() {
		var user = stored(null);
		when(avatars.save(any())).thenAnswer(i -> i.getArgument(0));
		var res = service.uploadAvatar(id, PNG);
		assertTrue(res.avatarUrl().startsWith("https://colony.test/api/account/avatar/" + id + "?v="), res.avatarUrl());
		assertEquals(res.avatarUrl(), user.getAvatarUrl());
		var captor = org.mockito.ArgumentCaptor.forClass(com.colony.be.account.internal.Avatar.class);
		org.mockito.Mockito.verify(avatars).save(captor.capture());
		assertEquals("image/png", captor.getValue().getContentType());
		assertEquals(id, captor.getValue().getUserId());
	}

	@Test
	void uploadRejectsTooLargeAndNonImages() {
		stored(null);
		assertThrows(AccountService.AvatarTooLargeException.class,
				() -> service.uploadAvatar(id, new byte[AccountConstants.AVATAR_MAX_BYTES + 1]));
		assertThrows(AccountService.UnsupportedImageException.class, () -> service.uploadAvatar(id, "hello".getBytes()));
		org.mockito.Mockito.verify(avatars, org.mockito.Mockito.never()).save(any());
	}

	@Test
	void deleteAvatarRemovesThePhotoAndClearsTheUrl() {
		var user = stored(null);
		user.updateProfile("Ada", "https://example.com/a.png");
		service.deleteAvatar(id);
		org.mockito.Mockito.verify(avatars).deleteById(id);
		assertEquals(null, user.getAvatarUrl());
	}

	@Test
	void patchingAnotherAvatarUrlDeletesTheUploadedPhotoButTheSameOneKeepsIt() {
		var user = stored(null);
		user.updateProfile("Ada", "https://colony.test/api/account/avatar/" + id + "?v=1");
		service.updateProfile(id, new UpdateProfileRequest(null, user.getAvatarUrl()));
		service.updateProfile(id, new UpdateProfileRequest("Grace", null));
		org.mockito.Mockito.verify(avatars, org.mockito.Mockito.never()).deleteById(any());
		service.updateProfile(id, new UpdateProfileRequest(null, ""));
		org.mockito.Mockito.verify(avatars).deleteById(id);
	}

	@Test
	void changeEmailNormalizesAndMarksVerified() {
		var user = stored(null);
		service.changeEmail(id, " New@Example.COM ");
		assertEquals("new@example.com", user.getEmail());
		assertTrue(user.isEmailVerified());
	}

	@Test
	void changeEmailToTakenAddressIsReported() {
		stored(null);
		when(users.saveAndFlush(any(User.class))).thenThrow(new DataIntegrityViolationException("dup"));
		assertThrows(AccountService.DuplicateEmailException.class, () -> service.changeEmail(id, "taken@example.com"));
	}

	@Test
	void checkPasswordRejectsWrongPasswordAndPasswordlessUser() {
		stored(encoder.encode("Passw0rd!"));
		service.checkPassword(id, "Passw0rd!");
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.checkPassword(id, "wrong"));
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.checkPassword(id, null));

		stored(null);
		assertThrows(AccountService.InvalidPasswordException.class, () -> service.checkPassword(id, "Passw0rd!"));
	}
}
