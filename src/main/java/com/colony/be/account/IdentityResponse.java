package com.colony.be.account;

import com.colony.be.account.internal.LinkedIdentity;
import java.time.Instant;

/** A linked Google or GitHub account; email and username are null until the provider sends them. */
public record IdentityResponse(String provider, Instant linkedAt, String email, String username) {

	static IdentityResponse of(LinkedIdentity i) {
		return new IdentityResponse(i.getProvider(), i.getLinkedAt(), i.getEmail(), i.getUsername());
	}
}
