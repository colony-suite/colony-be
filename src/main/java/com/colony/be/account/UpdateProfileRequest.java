package com.colony.be.account;

import jakarta.validation.constraints.Pattern;
import jakarta.validation.constraints.Size;
import org.hibernate.validator.constraints.URL;

/** A null field is left as it is. An empty {@code avatarUrl} removes the avatar. */
public record UpdateProfileRequest(
		@Size(max = AccountConstants.NAME_MAX_LENGTH) @Pattern(regexp = ".*\\S.*", message = "must not be blank") String name,
		@Size(max = AccountConstants.AVATAR_URL_MAX_LENGTH) @URL(protocol = "https") String avatarUrl) {
}
