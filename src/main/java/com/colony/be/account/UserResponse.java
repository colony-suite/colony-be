package com.colony.be.account;

import java.util.UUID;

public record UserResponse(UUID id, String name, String email) {

	static UserResponse of(User u) {
		return new UserResponse(u.getId(), u.getName(), u.getEmail());
	}
}
