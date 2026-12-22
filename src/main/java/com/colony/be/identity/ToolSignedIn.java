package com.colony.be.identity;

import java.time.Instant;
import java.util.UUID;

/** Published when a Colony tool (OIDC client) is issued an ID token for a user. {@code toolId} is the client id. */
public record ToolSignedIn(UUID userId, String toolId, Instant at) {
}
