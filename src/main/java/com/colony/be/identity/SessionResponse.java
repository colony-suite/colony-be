package com.colony.be.identity;

import java.time.Instant;
import java.util.UUID;

/** A signed-in session (refresh token family). {@code lastUsedAt} is its last login or refresh. */
public record SessionResponse(UUID id, String userAgent, Instant createdAt, Instant lastUsedAt, boolean current) {
}
