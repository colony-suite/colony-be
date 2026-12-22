package com.colony.be.identity;

import com.colony.be.account.AccountConstants;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;

/** {@code token} is the one from the emailed link. Same password rules as signup. */
public record ResetPasswordRequest(
		@NotBlank String token,
		@NotBlank @Pattern(regexp = AccountConstants.PASSWORD_REGEX, message = AccountConstants.PASSWORD_MESSAGE)
		String newPassword) {
}
