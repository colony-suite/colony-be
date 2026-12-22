package com.colony.be.account;

import com.colony.be.account.internal.User;
import java.util.UUID;

public record UserResponse(UUID id, String name, String email, boolean emailVerified) {

	static UserResponse of(User u) {
		return new UserResponse(u.getId(), u.getName(), u.getEmail(), u.isEmailVerified());
	}
}
