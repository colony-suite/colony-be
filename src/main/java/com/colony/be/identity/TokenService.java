package com.colony.be.identity;

import com.colony.be.identity.internal.RefreshToken;
import com.colony.be.identity.internal.RefreshTokenRepository;
import com.nimbusds.jose.jwk.source.ImmutableSecret;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.SecureRandom;
import java.time.Instant;
import java.util.Base64;
import java.util.HexFormat;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import javax.crypto.spec.SecretKeySpec;
import lombok.extern.slf4j.Slf4j;
import org.springframework.security.oauth2.jose.jws.MacAlgorithm;
import org.springframework.security.oauth2.jwt.JwsHeader;
import org.springframework.security.oauth2.jwt.JwtClaimsSet;
import org.springframework.security.oauth2.jwt.JwtDecoder;
import org.springframework.security.oauth2.jwt.JwtEncoder;
import org.springframework.security.oauth2.jwt.JwtEncoderParameters;
import org.springframework.security.oauth2.jwt.JwtException;
import org.springframework.security.oauth2.jwt.NimbusJwtDecoder;
import org.springframework.security.oauth2.jwt.NimbusJwtEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/** Short-lived HS256 access JWTs and single-use, rotating refresh tokens. */
@Slf4j
@Service
class TokenService {

	private static final int MIN_SECRET_BYTES = 32;

	private static final SecureRandom RANDOM = new SecureRandom();
	private final RefreshTokenRepository tokens;
	private final AuthProperties props;
	private final JwtEncoder encoder;
	private final JwtDecoder decoder;

	TokenService(RefreshTokenRepository tokens, AuthProperties props) {
		this.tokens = tokens;
		this.props = props;
		var key = new SecretKeySpec(secret(props.jwtSecret()), "HmacSHA256");
		this.encoder = new NimbusJwtEncoder(new ImmutableSecret<>(key));
		this.decoder = NimbusJwtDecoder.withSecretKey(key).macAlgorithm(MacAlgorithm.HS256).build();
	}

	static final String SESSION_CLAIM = "sid";

	record Issued(String refreshToken, UUID familyId) {
	}

	record Rotated(UUID userId, String refreshToken, UUID familyId, boolean keepLoggedIn) {
	}

	/** {@code sid} is the refresh token family, so requests know which session they belong to. */
	String accessToken(UUID userId, UUID familyId) {
		log.debug("Issuing access token for user {} in session {}", userId, familyId);
		var now = Instant.now();
		var claims = JwtClaimsSet.builder().subject(userId.toString()).claim(SESSION_CLAIM, familyId.toString())
				.issuedAt(now).expiresAt(now.plus(props.accessTtl())).build();
		return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
	}

	/** {@code sessionId} is null for tokens issued before the {@code sid} claim existed. */
	record AccessToken(UUID userId, UUID sessionId, Instant issuedAt) {
	}

	/** The user id, session and issue time of a valid, unexpired access token signed by us. */
	Optional<AccessToken> verifyAccessToken(String token) {
		try {
			var jwt = decoder.decode(token);
			var sid = jwt.getClaimAsString(SESSION_CLAIM);
			return Optional.of(new AccessToken(UUID.fromString(jwt.getSubject()), sid == null ? null : UUID.fromString(sid), jwt.getIssuedAt()));
		} catch (JwtException | IllegalArgumentException | NullPointerException e) {
			log.debug("Access token rejected: {}", e.getClass().getSimpleName()); // never the token itself
			return Optional.empty();
		}
	}

	/** Starts a new token family (one per login) and returns the raw token for the cookie. */
	@Transactional
	Issued issueRefreshToken(UUID userId, boolean keepLoggedIn, String userAgent) {
		var family = UUID.randomUUID();
		log.info("Session {} started for user {} (keep logged in: {})", family, userId, keepLoggedIn);
		return new Issued(save(userId, family, keepLoggedIn, userAgent, null), family);
	}

	/**
	 * Consumes a refresh token and returns its successor in the same family. A token that was already used or
	 * revoked means someone else holds a copy, so the whole family is revoked and the caller must log in again.
	 */
	@Transactional
	Optional<Rotated> rotate(String raw) {
		var token = tokens.findByTokenHash(hash(raw)).orElse(null);
		if (token == null) {
			log.info("Refresh refused: unknown token");
			return Optional.empty();
		}
		if (token.isRevoked() || tokens.markUsed(token.getId()) == 0) {
			log.warn("Refresh token reuse in session {} of user {}: session revoked", token.getFamilyId(), token.getUserId());
			tokens.revokeFamily(token.getFamilyId());
			return Optional.empty();
		}
		if (token.getExpiresAt().isBefore(Instant.now())) {
			log.info("Refresh refused: session {} expired", token.getFamilyId());
			return Optional.empty();
		}
		log.debug("Session {} of user {} refreshed", token.getFamilyId(), token.getUserId());
		var next = save(token.getUserId(), token.getFamilyId(), token.isKeepLoggedIn(), token.getUserAgent(), token.getSessionCreatedAt());
		return Optional.of(new Rotated(token.getUserId(), next, token.getFamilyId(), token.isKeepLoggedIn()));
	}

	/** Logout: revokes the token's whole family. Unknown tokens are ignored. */
	@Transactional
	void revoke(String raw) {
		tokens.findByTokenHash(hash(raw)).ifPresentOrElse(t -> {
			log.info("Session {} of user {} logged out", t.getFamilyId(), t.getUserId());
			tokens.revokeFamily(t.getFamilyId());
		}, () -> log.debug("Logout with an unknown refresh token: ignored"));
	}

	/** The user's signed-in sessions, newest activity first. {@code current} may be null. */
	@Transactional(readOnly = true)
	List<SessionResponse> sessions(UUID userId, UUID current) {
		log.debug("Listing sessions of user {}", userId);
		return tokens.findByUserIdAndUsedFalseAndRevokedFalseAndExpiresAtAfterOrderByCreatedAtDesc(userId, Instant.now()).stream()
				.map(t -> new SessionResponse(t.getFamilyId(), t.getUserAgent(), t.getSessionCreatedAt(), t.getCreatedAt(),
						t.getFamilyId().equals(current)))
				.toList();
	}

	/** False if the session isn't the user's or doesn't exist. */
	@Transactional
	boolean revokeSession(UUID userId, UUID familyId) {
		var revoked = tokens.revokeFamily(userId, familyId) > 0;
		log.info("Revoke session {} of user {}: {}", familyId, userId, revoked ? "revoked" : "not found");
		return revoked;
	}

	/** When the user's session started (its login), or empty if it isn't theirs or was revoked. */
	@Transactional(readOnly = true)
	Optional<Instant> sessionCreatedAt(UUID userId, UUID familyId) {
		log.debug("Looking up start of session {} of user {}", familyId, userId);
		return tokens.findFirstByUserIdAndFamilyIdAndRevokedFalse(userId, familyId).map(RefreshToken::getSessionCreatedAt);
	}

	/** Every session but {@code keep}; all of them if {@code keep} is null (an access token from before {@code sid}). */
	@Transactional
	void revokeOtherSessions(UUID userId, UUID keep) {
		log.info("Revoking sessions of user {} except {}", userId, keep == null ? "none" : keep);
		if (keep == null) {
			tokens.revokeAll(userId);
		} else {
			tokens.revokeOtherFamilies(userId, keep);
		}
	}

	private String save(UUID userId, UUID familyId, boolean keepLoggedIn, String userAgent, Instant sessionCreatedAt) {
		var raw = randomToken();
		var ttl = keepLoggedIn ? props.refreshTtlKeepLoggedIn() : props.refreshTtl();
		tokens.save(new RefreshToken(userId, hash(raw), familyId, Instant.now().plus(ttl), keepLoggedIn, userAgent, sessionCreatedAt));
		return raw;
	}

	/** 256 random bits, URL-safe: refresh and password reset tokens. */
	static String randomToken() {
		var bytes = new byte[32];
		RANDOM.nextBytes(bytes);
		return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
	}

	static String hash(String raw) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(raw.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e); // every JVM ships SHA-256
		}
	}

	private byte[] secret(String configured) {
		if (configured == null || configured.isBlank()) {
			log.warn("colony.auth.jwt-secret is not set: using a random key, so sessions end on restart (dev only)");
			var bytes = new byte[MIN_SECRET_BYTES];
			RANDOM.nextBytes(bytes);
			return bytes;
		}
		var bytes = configured.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException("colony.auth.jwt-secret must be at least " + MIN_SECRET_BYTES + " bytes");
		}
		return bytes;
	}
}
