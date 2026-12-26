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

/** A change-email token for {@code newEmail}, stored only as its SHA-256 hash. {@code usedAt} is set once it is consumed or replaced. */
@Entity
@Table(name = "email_change_tokens")
@Getter
@NoArgsConstructor
public class EmailChangeToken {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;
	private UUID userId;
	private String newEmail;
	private String tokenHash;
	private Instant expiresAt;
	private Instant usedAt;
	private Instant createdAt;

	public EmailChangeToken(UUID userId, String newEmail, String tokenHash, Instant expiresAt) {
		this.userId = userId;
		this.newEmail = newEmail;
		this.tokenHash = tokenHash;
		this.expiresAt = expiresAt;
		this.createdAt = Instant.now();
	}
}
