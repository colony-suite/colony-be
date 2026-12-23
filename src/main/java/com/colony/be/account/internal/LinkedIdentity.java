package com.colony.be.account.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** A Google or GitHub account signed in as a Colony user. */
@Entity
@Table(name = "linked_identities")
@Getter
@NoArgsConstructor
public class LinkedIdentity {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;
	private UUID userId;
	private String provider;
	private String providerUserId;
	private Instant linkedAt;
	/** The provider's verified email, when it gave one. */
	private String email;
	/** The provider's handle (GitHub login); null for Google. */
	private String username;

	public LinkedIdentity(UUID userId, String provider, String providerUserId, String email, String username) {
		this.userId = userId;
		this.provider = provider;
		this.providerUserId = providerUserId;
		this.linkedAt = Instant.now();
		updateDetails(email, username);
	}

	/** Refreshes what the provider sent on this sign-in; null keeps the stored value. */
	public void updateDetails(String email, String username) {
		if (email != null) {
			this.email = email;
		}
		if (username != null) {
			this.username = username;
		}
	}
}
