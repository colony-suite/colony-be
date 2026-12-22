package com.colony.be.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

public record ChangePasswordRequest(
		@NotBlank String currentPassword,
		@NotBlank @Pattern(regexp = AccountConstants.PASSWORD_REGEX, message = AccountConstants.PASSWORD_MESSAGE)
		String newPassword) {
}
