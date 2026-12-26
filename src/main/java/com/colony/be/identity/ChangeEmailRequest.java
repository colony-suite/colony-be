package com.colony.be.identity;

import com.colony.be.account.AccountConstants;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

/** {@code password} is required when the user has one; a Google/GitHub-only user leaves it out. */
public record ChangeEmailRequest(
		@NotBlank @Email @Size(max = AccountConstants.EMAIL_MAX_LENGTH) String newEmail,
		String password) {
}
