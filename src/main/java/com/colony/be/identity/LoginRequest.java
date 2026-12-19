package com.colony.be.identity;

import jakarta.validation.constraints.NotBlank;

/** {@code keepLoggedIn} is optional (Jackson 3 rejects a missing primitive), absent means false. */
public record LoginRequest(@NotBlank String email, @NotBlank String password, Boolean keepLoggedIn) {

	boolean keep() {
		return Boolean.TRUE.equals(keepLoggedIn);
	}
}
