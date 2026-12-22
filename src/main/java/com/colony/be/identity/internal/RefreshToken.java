package com.colony.be.identity.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A refresh token, stored only as its SHA-256 hash. Every token rotated from one login shares a family. */
@Entity
@Table(name = "refresh_tokens")
@Getter
@NoArgsConstructor
public class RefreshToken {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;
	private UUID userId;
	private String tokenHash;
	private UUID familyId;
	private Instant expiresAt;
	private boolean used;
	private boolean revoked;
	private boolean keepLoggedIn;
	private String userAgent;
	/** When the family (the login) started; the same on every token rotated from it. */
	private Instant sessionCreatedAt;
	/** When this token was issued: for the family's active token, the session's last refresh. */
	private Instant createdAt;

	public RefreshToken(UUID userId, String tokenHash, UUID familyId, Instant expiresAt, boolean keepLoggedIn,
			String userAgent, Instant sessionCreatedAt) {
		this.userId = userId;
		this.tokenHash = tokenHash;
		this.familyId = familyId;
		this.expiresAt = expiresAt;
		this.keepLoggedIn = keepLoggedIn;
		this.userAgent = userAgent;
		this.createdAt = Instant.now();
		this.sessionCreatedAt = sessionCreatedAt == null ? createdAt : sessionCreatedAt;
	}
}
