package com.colony.be.account;

import com.colony.be.account.internal.User;
import java.time.Instant;
import java.util.UUID;

public record UserResponse(UUID id, String name, String email, boolean emailVerified, String avatarUrl, Instant createdAt) {

	static UserResponse of(User u) {
		return new UserResponse(u.getId(), u.getName(), u.getEmail(), u.isEmailVerified(), u.getAvatarUrl(), u.getCreatedAt());
	}
}
