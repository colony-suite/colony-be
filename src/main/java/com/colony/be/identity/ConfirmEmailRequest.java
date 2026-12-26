package com.colony.be.identity;

import jakarta.validation.constraints.NotBlank;

/** {@code token} is the one from the emailed link. */
public record ConfirmEmailRequest(@NotBlank String token) {
}
