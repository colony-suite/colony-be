package com.colony.be.account;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** @param currentPassword required when the account has a password; left out to set a first one */
public record ChangePasswordRequest(
		String currentPassword,
		@NotBlank @Pattern(regexp = AccountConstants.PASSWORD_REGEX, message = AccountConstants.PASSWORD_MESSAGE)
		String newPassword) {
}
