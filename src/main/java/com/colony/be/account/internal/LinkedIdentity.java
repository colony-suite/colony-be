package com.colony.be.account.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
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

	public LinkedIdentity(UUID userId, String provider, String providerUserId) {
		this.userId = userId;
		this.provider = provider;
		this.providerUserId = providerUserId;
	}
}
