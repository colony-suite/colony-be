package com.colony.be.account;

import jakarta.validation.constraints.AssertTrue;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;

public record SignupRequest(
		@NotBlank @Size(max = AccountConstants.NAME_MAX_LENGTH) String name,
		@NotBlank @Email @Size(max = AccountConstants.EMAIL_MAX_LENGTH) String email,
		@NotBlank @Pattern(regexp = AccountConstants.PASSWORD_REGEX, message = AccountConstants.PASSWORD_MESSAGE)
		String password,
		@AssertTrue(message = AccountConstants.TERMS_MESSAGE) boolean acceptedTerms) {
}
