package com.colony.be.account.internal;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.PrePersist;
import jakarta.persistence.PreUpdate;
import jakarta.persistence.Table;
import java.time.Instant;
import java.util.UUID;
import lombok.Getter;
import lombok.NoArgsConstructor;

@Entity
@Table(name = "users")
@Getter
@NoArgsConstructor
public class User {

	@Id
	@GeneratedValue(strategy = GenerationType.UUID)
	private UUID id;
	private String name;
	private String email;
	private String passwordHash;
	private boolean emailVerified;
	private String avatarUrl;
	private Instant createdAt;
	private Instant updatedAt;

	public User(String name, String email, String passwordHash) {
		this.name = name;
		this.email = email;
		this.passwordHash = passwordHash;
	}

	public void updateProfile(String name, String avatarUrl) {
		this.name = name;
		this.avatarUrl = avatarUrl;
	}

	public void changePassword(String passwordHash) {
		this.passwordHash = passwordHash;
	}

	public void verifyEmail() {
		this.emailVerified = true;
	}

	/** A confirmed change: the new address is verified by the emailed link. */
	public void changeEmail(String email) {
		this.email = email;
		this.emailVerified = true;
	}

	@PrePersist
	void onCreate() {
		createdAt = updatedAt = Instant.now();
	}

	@PreUpdate
	void onUpdate() {
		updatedAt = Instant.now();
	}
}
