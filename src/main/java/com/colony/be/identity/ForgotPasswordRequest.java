package com.colony.be.identity;

import com.colony.be.account.AccountConstants;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record ForgotPasswordRequest(@NotBlank @Email @Size(max = AccountConstants.EMAIL_MAX_LENGTH) String email) {
}
