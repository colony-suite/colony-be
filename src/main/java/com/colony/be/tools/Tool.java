package com.colony.be.tools;

/** A catalogue entry. {@code status} is {@code available} or {@code coming_soon}. */
public record Tool(String id, String name, String description, String url, String status) {
}
