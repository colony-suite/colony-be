package com.colony.be.account;

import com.colony.be.account.internal.Avatar;
import com.colony.be.account.internal.AvatarRepository;
import com.colony.be.account.internal.LinkedIdentity;
import com.colony.be.account.internal.LinkedIdentityRepository;
import com.colony.be.account.internal.User;
import com.colony.be.account.internal.UserRepository;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.NoSuchElementException;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.ApplicationEventPublisher;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Slf4j
@Service
public class AccountService {

	/** BCrypt only reads 72 bytes and Spring rejects longer input, so longer passwords can never match. */
	private static final int BCRYPT_MAX_BYTES = 72;

	private static final int NAME_MAX = 100;
	private static final int AVATAR_URL_MAX = 2048;

	private final UserRepository users;
	private final LinkedIdentityRepository identities;
	private final PasswordEncoder encoder;
	private final ApplicationEventPublisher events;
	private final AvatarRepository avatars;
	/** Where {@code GET /api/account/avatar/{id}} is reachable from browsers and tools. */
	private final String publicUrl;
	/** Checked when the email is unknown so both failure paths cost one BCrypt round (no timing oracle). */
	private final String dummyHash;

	AccountService(UserRepository users, LinkedIdentityRepository identities, PasswordEncoder encoder, ApplicationEventPublisher events,
			AvatarRepository avatars, @Value("${colony.public-url}") String publicUrl) {
		this.users = users;
		this.identities = identities;
		this.encoder = encoder;
		this.events = events;
		this.avatars = avatars;
		this.publicUrl = publicUrl;
		this.dummyHash = encoder.encode(UUID.randomUUID().toString());
	}

	public static String normalize(String email) {
		return email.trim().toLowerCase(Locale.ROOT);
	}

	UserResponse signup(SignupRequest r) {
		var user = new User(r.name().trim(), normalize(r.email()), encoder.encode(r.password()));
		try {
			var saved = UserResponse.of(users.saveAndFlush(user));
			log.info("User {} signed up", saved.id());
			return saved;
		} catch (DataIntegrityViolationException e) {
			// the unique constraint on email is the source of truth, so there is no check-then-insert race
			log.info("Signup refused: email taken");
			throw new DuplicateEmailException();
		}
	}

	/** The user if email and password match; empty for any bad credential, without saying which part was wrong. */
	public Optional<UserResponse> authenticate(String email, String password) {
		if (password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES) {
			log.info("Authentication failed: password too long");
			return Optional.empty();
		}
		var user = users.findByEmail(normalize(email)).filter(u -> u.getPasswordHash() != null);
		if (user.isEmpty()) {
			encoder.matches(password, dummyHash);
			log.info("Authentication failed: unknown email or no password set");
			return Optional.empty();
		}
		var matched = user.filter(u -> encoder.matches(password, u.getPasswordHash())).map(UserResponse::of);
		if (matched.isEmpty()) {
			log.info("Authentication failed for user {}: wrong password", user.get().getId());
		} else {
			log.debug("User {} authenticated", user.get().getId());
		}
		return matched;
	}

	/**
	 * Google/GitHub sign-in. A known identity signs in its user. Otherwise the provider's verified email links to the
	 * account with that email, or creates one from the provider's name, email and avatar. An account whose email was
	 * never verified loses its password on linking, so whoever signed up with someone else's email can't keep access;
	 * {@link ProviderSignIn#revokeSessions()} tells the caller to sign it out everywhere too.
	 *
	 * @param verifiedEmail the email only if the provider verified it, else null
	 * @throws NoVerifiedEmailException for a new identity without a verified email
	 */
	// ponytail: two first sign-ins racing for one identity hit the unique constraint and the loser gets an error; retry if seen
	@Transactional
	public ProviderSignIn signInWithProvider(String provider, String providerUserId, String verifiedEmail, String username,
			String name, String avatarUrl) {
		var linked = identities.findByProviderAndProviderUserId(provider, providerUserId);
		if (linked.isPresent()) {
			linked.get().updateDetails(verifiedEmail, username);
			log.info("User {} signed in with {}", linked.get().getUserId(), provider);
			return new ProviderSignIn(UserResponse.of(users.findById(linked.get().getUserId()).orElseThrow()), false);
		}
		if (verifiedEmail == null || verifiedEmail.isBlank()) {
			log.info("{} sign-in refused: no verified email for a new identity", provider);
			throw new NoVerifiedEmailException();
		}
		var email = normalize(verifiedEmail);
		var existing = users.findByEmail(email);
		var revoke = existing.isPresent() && !existing.get().isEmailVerified();
		var user = existing.orElseGet(() -> {
			var created = new User(displayName(name, email), email, null);
			if (avatarUrl != null && avatarUrl.length() <= AVATAR_URL_MAX) {
				created.updateProfile(created.getName(), avatarUrl);
			}
			return users.save(created);
		});
		if (revoke) {
			user.changePassword(null);
		}
		user.verifyEmail();
		identities.save(new LinkedIdentity(user.getId(), provider, providerUserId, verifiedEmail, username));
		log.info("{} linked to {} user {} on sign-in{}", provider, existing.isPresent() ? "existing" : "new", user.getId(),
				revoke ? ": unverified account taken over, password cleared" : "");
		return new ProviderSignIn(UserResponse.of(user), revoke);
	}

	private static String displayName(String name, String email) {
		var n = name == null || name.isBlank() ? email.substring(0, email.indexOf('@')) : name.trim();
		return n.length() > NAME_MAX ? n.substring(0, NAME_MAX) : n;
	}

	/** @param revokeSessions the account was taken over from an unverified signup: sign out all its sessions */
	public record ProviderSignIn(UserResponse user, boolean revokeSessions) {
	}

	/** The provider gave no verified email for an identity Colony doesn't know yet. */
	public static class NoVerifiedEmailException extends RuntimeException {
	}

	/**
	 * Links a Google/GitHub identity to a signed-in user, whatever its email. The user itself is not touched.
	 *
	 * @throws NoSuchElementException no such user (deleted while its access token was still valid)
	 * @throws IdentityInUseException the identity belongs to another user
	 * @throws ProviderAlreadyLinkedException the user already has an identity of that provider (this one or another)
	 */
	// ponytail: (user_id, provider) is checked here, not by a constraint; two concurrent links could both land. Add a unique index if seen
	@Transactional
	public void linkProvider(UUID userId, String provider, String providerUserId, String email, String username) {
		if (!users.existsById(userId)) {
			log.info("Link {} refused: user {} not found", provider, userId);
			throw new NoSuchElementException();
		}
		var linked = identities.findByProviderAndProviderUserId(provider, providerUserId);
		if (linked.isPresent()) {
			log.info("Link {} refused for user {}: identity already linked to {}", provider, userId,
					linked.get().getUserId().equals(userId) ? "this user" : "another user");
			throw linked.get().getUserId().equals(userId) ? new ProviderAlreadyLinkedException() : new IdentityInUseException();
		}
		if (identities.existsByUserIdAndProvider(userId, provider)) {
			log.info("Link {} refused for user {}: provider already linked", provider, userId);
			throw new ProviderAlreadyLinkedException();
		}
		identities.save(new LinkedIdentity(userId, provider, providerUserId, email, username));
		log.info("User {} linked {}", userId, provider);
	}

	/** The provider identity is already linked to another Colony user. */
	public static class IdentityInUseException extends RuntimeException {
	}

	/** The user already has an identity of that provider linked. */
	public static class ProviderAlreadyLinkedException extends RuntimeException {
	}

	/** The user by id; throws {@link NoSuchElementException} if there is none (e.g. deleted, access token not yet expired). */
	public UserResponse get(UUID id) {
		log.debug("Loading user {}", id);
		return users.findById(id).map(UserResponse::of).orElseThrow();
	}

	@Transactional
	UserResponse updateProfile(UUID id, UpdateProfileRequest r) {
		var user = users.findById(id).orElseThrow();
		var name = r.name() == null ? user.getName() : r.name().trim();
		var avatar = r.avatarUrl() == null ? user.getAvatarUrl() : r.avatarUrl().isEmpty() ? null : r.avatarUrl();
		if (!Objects.equals(avatar, user.getAvatarUrl())) {
			avatars.deleteById(id); // replaced or removed: the uploaded photo, if any, goes too
		}
		user.updateProfile(name, avatar);
		log.info("User {} updated profile", id);
		return UserResponse.of(user);
	}

	/**
	 * Stores the photo, replacing any earlier one, and points {@code avatarUrl} at it. The type comes from the bytes,
	 * never the client's Content-Type.
	 *
	 * @throws AvatarTooLargeException over {@link AccountConstants#AVATAR_MAX_BYTES}
	 * @throws UnsupportedImageException not JPEG, PNG or WebP
	 */
	@Transactional
	UserResponse uploadAvatar(UUID id, byte[] data) {
		if (data.length > AccountConstants.AVATAR_MAX_BYTES) {
			log.info("Avatar upload refused for user {}: {} bytes is too large", id, data.length);
			throw new AvatarTooLargeException();
		}
		String type;
		try {
			type = imageType(data);
		} catch (UnsupportedImageException e) {
			log.info("Avatar upload refused for user {}: unsupported image type", id);
			throw e;
		}
		var user = users.findById(id).orElseThrow();
		var avatar = avatars.save(new Avatar(id, type, data));
		user.updateProfile(user.getName(), publicUrl + "/api/account/avatar/" + id + "?v=" + avatar.getUpdatedAt().toEpochMilli());
		log.info("User {} uploaded avatar ({}, {} bytes)", id, type, data.length);
		return UserResponse.of(user);
	}

	/** The uploaded photo; throws {@link NoSuchElementException} if there is none. */
	Avatar avatar(UUID id) {
		log.debug("Loading avatar of user {}", id);
		return avatars.findById(id).orElseThrow();
	}

	/** Deletes the uploaded photo and clears {@code avatarUrl}, whatever it pointed at. */
	@Transactional
	void deleteAvatar(UUID id) {
		var user = users.findById(id).orElseThrow();
		avatars.deleteById(id);
		user.updateProfile(user.getName(), null);
		log.info("User {} deleted avatar", id);
	}

	private static final byte[] JPEG = {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF};
	private static final byte[] PNG = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
	private static final byte[] RIFF = {'R', 'I', 'F', 'F'};
	private static final byte[] WEBP = {'W', 'E', 'B', 'P'};

	static String imageType(byte[] d) {
		if (startsWith(d, 0, JPEG)) {
			return "image/jpeg";
		}
		if (startsWith(d, 0, PNG)) {
			return "image/png";
		}
		if (startsWith(d, 0, RIFF) && startsWith(d, 8, WEBP)) {
			return "image/webp";
		}
		throw new UnsupportedImageException();
	}

	private static boolean startsWith(byte[] d, int at, byte[] magic) {
		return d.length >= at + magic.length && Arrays.equals(d, at, at + magic.length, magic, 0, magic.length);
	}

	static class AvatarTooLargeException extends RuntimeException {
	}

	static class UnsupportedImageException extends RuntimeException {
	}

	/** The user with this email (any case), or empty. */
	public Optional<UserResponse> findByEmail(String email) {
		log.debug("Looking up user by email"); // never the address itself
		return users.findByEmail(normalize(email)).map(UserResponse::of);
	}

	/**
	 * Stores a new password without checking the old one: for a verified reset ({@code identity}), which also revokes
	 * the sessions. Also gives a Google/GitHub-only user a first password.
	 */
	@Transactional
	public void resetPassword(UUID id, String newPassword) {
		users.findById(id).orElseThrow().changePassword(encoder.encode(newPassword));
		log.info("User {} password reset", id);
	}

	/**
	 * Checks the current password, then stores the new one; a Google/GitHub-only user sets a first one without it.
	 * Revoking other sessions is the caller's job ({@code identity}).
	 */
	@Transactional
	public void changePassword(UUID id, String currentPassword, String newPassword) {
		var user = users.findById(id).orElseThrow();
		if (user.getPasswordHash() != null) {
			checkPassword(user, currentPassword);
		}
		user.changePassword(encoder.encode(newPassword));
		log.info("User {} changed password", id);
	}

	/**
	 * Deletes the user after checking the password, or for a Google/GitHub-only user the account email typed as
	 * confirmation. Tokens, linked identities and tool sign-ins go with it (ON DELETE CASCADE).
	 */
	@Transactional
	public void delete(UUID id, String password, String email) {
		var user = users.findById(id).orElseThrow();
		if (user.getPasswordHash() != null) {
			checkPassword(user, password);
		} else if (email == null || !normalize(email).equals(user.getEmail())) {
			log.info("Delete refused for user {}: confirmation email does not match", id);
			throw new InvalidPasswordException();
		}
		users.delete(user);
		events.publishEvent(new AccountDeleted(id, Instant.now()));
		log.info("User {} deleted their account", id);
	}

	/**
	 * Sets a new email, already verified, for a confirmed change ({@code identity} checked the token).
	 *
	 * @throws DuplicateEmailException another account has it
	 */
	@Transactional
	public void changeEmail(UUID id, String newEmail) {
		var user = users.findById(id).orElseThrow();
		user.changeEmail(normalize(newEmail));
		try {
			users.saveAndFlush(user);
			log.info("User {} email changed", id);
		} catch (DataIntegrityViolationException e) {
			log.info("Email change refused for user {}: address taken", id);
			throw new DuplicateEmailException(); // the unique constraint decides, as in signup
		}
	}

	/** @throws InvalidPasswordException the password is wrong, or the user has none */
	public void checkPassword(UUID id, String password) {
		var user = users.findById(id).orElseThrow();
		if (user.getPasswordHash() == null) {
			log.info("Password check failed for user {}: no password set", id);
			throw new InvalidPasswordException();
		}
		checkPassword(user, password);
	}

	private void checkPassword(User user, String password) {
		if (password == null || password.getBytes(StandardCharsets.UTF_8).length > BCRYPT_MAX_BYTES
				|| !encoder.matches(password, user.getPasswordHash())) {
			log.info("Password check failed for user {}", user.getId());
			throw new InvalidPasswordException();
		}
	}

	/** The user's linked Google/GitHub accounts, oldest first. */
	public List<IdentityResponse> identities(UUID userId) {
		log.debug("Listing linked identities of user {}", userId);
		return identities.findByUserIdOrderByLinkedAt(userId).stream().map(IdentityResponse::of).toList();
	}

	/**
	 * Unlinks the provider, unless it is the user's last way to sign in (no password, no other provider).
	 *
	 * @throws NoSuchElementException nothing linked for that provider (or it is unknown)
	 * @throws LastSignInMethodException it is the last way to sign in
	 */
	// ponytail: two concurrent unlinks of a passwordless user's two providers can both pass the check; forgot password
	// recovers the account. Lock the user row (PESSIMISTIC_WRITE) if that is ever seen
	@Transactional
	public void unlink(UUID userId, String provider) {
		if (!identities.existsByUserIdAndProvider(userId, provider)) {
			log.info("Unlink {} refused for user {}: not linked", provider, userId);
			throw new NoSuchElementException();
		}
		var user = users.findById(userId).orElseThrow();
		if (user.getPasswordHash() == null && !identities.existsByUserIdAndProviderNot(userId, provider)) {
			log.info("Unlink {} refused for user {}: last sign-in method", provider, userId);
			throw new LastSignInMethodException();
		}
		identities.deleteByUserIdAndProvider(userId, provider);
		log.info("User {} unlinked {}", userId, provider);
	}

	/** Unlinking would leave the account with no way to sign in. */
	static class LastSignInMethodException extends RuntimeException {
	}

	public static class DuplicateEmailException extends RuntimeException {
	}

	/** The given current password is wrong. */
	public static class InvalidPasswordException extends RuntimeException {
	}
}
