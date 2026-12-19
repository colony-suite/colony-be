package com.colony.be.account;

/** Shared strings for the account API: validation rules and error codes. */
public final class AccountConstants {

	private AccountConstants() {
	}

	public static final String PASSWORD_REGEX =
			"^(?=.*[a-z])(?=.*[A-Z])(?=.*\\d)(?=.*[^A-Za-z0-9]).{8,72}$";
	public static final String PASSWORD_MESSAGE =
			"must be 8-72 characters with a lowercase letter, an uppercase letter, a digit and a special character";
	public static final String TERMS_MESSAGE = "must be accepted";

	public static final int NAME_MAX_LENGTH = 100;
	public static final int EMAIL_MAX_LENGTH = 254;

	public static final String ERROR_VALIDATION_FAILED = "validation_failed";
	public static final String ERROR_MALFORMED_REQUEST = "malformed_request";
	public static final String ERROR_EMAIL_TAKEN = "email_taken";
}
