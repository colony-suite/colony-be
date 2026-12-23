package com.colony.be.account;

/**
 * @param password required when the account has a password
 * @param email    the account's email, as confirmation, when it has no password (Google/GitHub only)
 */
public record DeleteAccountRequest(String password, String email) {
}
