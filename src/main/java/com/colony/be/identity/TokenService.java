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

	private final SecureRandom random = new SecureRandom();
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

	record Rotated(UUID userId, String refreshToken, boolean keepLoggedIn) {
	}

	String accessToken(UUID userId) {
		var now = Instant.now();
		var claims = JwtClaimsSet.builder().subject(userId.toString()).issuedAt(now).expiresAt(now.plus(props.accessTtl())).build();
		return encoder.encode(JwtEncoderParameters.from(JwsHeader.with(MacAlgorithm.HS256).build(), claims)).getTokenValue();
	}

	record AccessToken(UUID userId, Instant issuedAt) {
	}

	/** The user id and issue time of a valid, unexpired access token signed by us. */
	Optional<AccessToken> verifyAccessToken(String token) {
		try {
			var jwt = decoder.decode(token);
			return Optional.of(new AccessToken(UUID.fromString(jwt.getSubject()), jwt.getIssuedAt()));
		} catch (JwtException | IllegalArgumentException | NullPointerException e) {
			return Optional.empty();
		}
	}

	/** Starts a new token family (one per login) and returns the raw token for the cookie. */
	@Transactional
	String issueRefreshToken(UUID userId, boolean keepLoggedIn) {
		return save(userId, UUID.randomUUID(), keepLoggedIn);
	}

	/**
	 * Consumes a refresh token and returns its successor in the same family. A token that was already used or
	 * revoked means someone else holds a copy, so the whole family is revoked and the caller must log in again.
	 */
	@Transactional
	Optional<Rotated> rotate(String raw) {
		var token = tokens.findByTokenHash(hash(raw)).orElse(null);
		if (token == null) {
			return Optional.empty();
		}
		if (token.isRevoked() || tokens.markUsed(token.getId()) == 0) {
			tokens.revokeFamily(token.getFamilyId());
			return Optional.empty();
		}
		if (token.getExpiresAt().isBefore(Instant.now())) {
			return Optional.empty();
		}
		var next = save(token.getUserId(), token.getFamilyId(), token.isKeepLoggedIn());
		return Optional.of(new Rotated(token.getUserId(), next, token.isKeepLoggedIn()));
	}

	/** Logout: revokes the token's whole family. Unknown tokens are ignored. */
	@Transactional
	void revoke(String raw) {
		tokens.findByTokenHash(hash(raw)).ifPresent(t -> tokens.revokeFamily(t.getFamilyId()));
	}

	private String save(UUID userId, UUID familyId, boolean keepLoggedIn) {
		var bytes = new byte[32];
		random.nextBytes(bytes);
		var raw = Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
		var ttl = keepLoggedIn ? props.refreshTtlKeepLoggedIn() : props.refreshTtl();
		tokens.save(new RefreshToken(userId, hash(raw), familyId, Instant.now().plus(ttl), keepLoggedIn));
		return raw;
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
			random.nextBytes(bytes);
			return bytes;
		}
		var bytes = configured.getBytes(StandardCharsets.UTF_8);
		if (bytes.length < MIN_SECRET_BYTES) {
			throw new IllegalStateException("colony.auth.jwt-secret must be at least " + MIN_SECRET_BYTES + " bytes");
		}
		return bytes;
	}
}
