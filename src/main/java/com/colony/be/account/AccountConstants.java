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
	public static final int AVATAR_URL_MAX_LENGTH = 2048;
	/** Keep in step with {@code spring.servlet.multipart.max-file-size}. */
	public static final int AVATAR_MAX_BYTES = 2 * 1024 * 1024;

	public static final String ERROR_EMAIL_TAKEN = "email_taken";
	public static final String ERROR_INVALID_PASSWORD = "invalid_password";
	public static final String ERROR_NOT_FOUND = "not_found";
	public static final String ERROR_LAST_SIGN_IN_METHOD = "last_sign_in_method";
	public static final String ERROR_UNSUPPORTED_IMAGE_TYPE = "unsupported_image_type";
	/** Same code the shared handler gives when the multipart limit trips first. */
	public static final String ERROR_PAYLOAD_TOO_LARGE = "payload_too_large";
}
