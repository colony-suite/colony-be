package com.colony.be.account.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

/** An uploaded profile photo, one per user. */
@Entity
@Table(name = "avatars")
@Getter
@NoArgsConstructor
public class Avatar {

	@Id
	private UUID userId;
	private String contentType;
	private byte[] data;
	private Instant updatedAt;

	public Avatar(UUID userId, String contentType, byte[] data) {
		this.userId = userId;
		this.contentType = contentType;
		this.data = data;
		this.updatedAt = Instant.now();
	}
}
