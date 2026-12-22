package com.colony.be.tools;

import java.time.Instant;

/** A tool this account has signed in to. {@code name} and {@code url} are null if the tool left the catalogue. */
public record ToolSignInResponse(String id, String name, String url, Instant firstSignedInAt, Instant lastSignedInAt) {
}
