package com.colony.be.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.io.IOException;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.multipart.MultipartFile;

@RestController
@RequiredArgsConstructor
class AccountController {

	private final AccountService accounts;

	@Operation(summary = "Create an account with email and password")
	@ApiResponse(responseCode = "201", description = "Account created")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "409", description = "Email already registered")
	@PostMapping("/api/auth/signup")
	@ResponseStatus(HttpStatus.CREATED)
	UserResponse signup(@Valid @RequestBody SignupRequest request) {
		return accounts.signup(request);
	}

	/** {@code /api/auth/me} stays until colony-fe moves to {@code /api/account/me}. */
	@Operation(summary = "The signed-in user")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping({"/api/account/me", "/api/auth/me"})
	UserResponse me(Authentication auth) {
		return accounts.get(UUID.fromString(auth.getName()));
	}

	@Operation(summary = "Update name and avatar URL; omitted fields stay as they are, an empty avatarUrl removes it",
			description = "Email can't be changed here: use POST /api/account/email, which confirms the new address by email.")
	@ApiResponse(responseCode = "200", description = "Updated; body is the user")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@PatchMapping("/api/account/me")
	UserResponse update(@Valid @RequestBody UpdateProfileRequest request, Authentication auth) {
		return accounts.updateProfile(UUID.fromString(auth.getName()), request);
	}

	@Operation(summary = "Upload a profile photo (JPEG, PNG or WebP, up to 2 MB); replaces any earlier one and sets avatarUrl")
	@ApiResponse(responseCode = "200", description = "Stored; body is the user")
	@ApiResponse(responseCode = "400", description = "unsupported_image_type, or malformed_request without a file part")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@ApiResponse(responseCode = "413", description = "payload_too_large: over 2 MB")
	@PutMapping(path = "/api/account/avatar", consumes = MediaType.MULTIPART_FORM_DATA_VALUE)
	UserResponse uploadAvatar(@RequestParam("file") MultipartFile file, Authentication auth) throws IOException {
		return accounts.uploadAvatar(UUID.fromString(auth.getName()), file.getBytes());
	}

	@Operation(summary = "A user's uploaded profile photo; public, so tools can show it with a plain <img>")
	@ApiResponse(responseCode = "200", description = "The image")
	@ApiResponse(responseCode = "404", description = "No uploaded photo")
	@GetMapping("/api/account/avatar/{userId}")
	ResponseEntity<byte[]> avatar(@PathVariable UUID userId) {
		var avatar = accounts.avatar(userId);
		// avatarUrl carries ?v=<upload time>, so a URL's bytes never change
		return ResponseEntity.ok().contentType(MediaType.parseMediaType(avatar.getContentType()))
				.cacheControl(CacheControl.maxAge(Duration.ofDays(365)).cachePublic().immutable()).body(avatar.getData());
	}

	@Operation(summary = "Remove the profile photo: deletes an uploaded one and clears avatarUrl")
	@ApiResponse(responseCode = "204", description = "Removed")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@DeleteMapping("/api/account/avatar")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void deleteAvatar(Authentication auth) {
		accounts.deleteAvatar(UUID.fromString(auth.getName()));
	}

	@Operation(summary = "Linked Google and GitHub accounts, oldest first")
	@ApiResponse(responseCode = "200", description = "Linked accounts; email and username are null when not known")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping("/api/account/identities")
	List<IdentityResponse> identities(Authentication auth) {
		return accounts.identities(UUID.fromString(auth.getName()));
	}

	@Operation(summary = "Unlink a Google or GitHub account")
	@ApiResponse(responseCode = "204", description = "Unlinked")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@ApiResponse(responseCode = "403", description = "Missing CSRF token")
	@ApiResponse(responseCode = "404", description = "No account of that provider is linked")
	@ApiResponse(responseCode = "409", description = "last_sign_in_method: no password and no other linked account")
	@DeleteMapping("/api/account/identities/{provider}")
	@ResponseStatus(HttpStatus.NO_CONTENT)
	void unlink(@PathVariable String provider, Authentication auth) {
		accounts.unlink(UUID.fromString(auth.getName()), provider);
	}

	@ExceptionHandler(AccountService.LastSignInMethodException.class)
	ResponseEntity<Map<String, Object>> lastSignInMethod() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", AccountConstants.ERROR_LAST_SIGN_IN_METHOD));
	}

	@ExceptionHandler(AccountService.UnsupportedImageException.class)
	ResponseEntity<Map<String, Object>> unsupportedImage() {
		return ResponseEntity.badRequest().body(Map.of("error", AccountConstants.ERROR_UNSUPPORTED_IMAGE_TYPE));
	}

	@ExceptionHandler(AccountService.AvatarTooLargeException.class)
	ResponseEntity<Map<String, Object>> avatarTooLarge() {
		return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", AccountConstants.ERROR_PAYLOAD_TOO_LARGE));
	}

	@ExceptionHandler(AccountService.DuplicateEmailException.class)
	ResponseEntity<Map<String, Object>> duplicate() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", AccountConstants.ERROR_EMAIL_TAKEN));
	}
}
