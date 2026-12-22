package com.colony.be.account;

import java.time.Instant;
import java.util.UUID;

/** Published after a user row is deleted, for modules that keep data the cascade doesn't reach. */
public record AccountDeleted(UUID userId, Instant at) {
}
