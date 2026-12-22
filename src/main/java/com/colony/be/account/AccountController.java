package com.colony.be.account;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import jakarta.validation.Valid;
import java.util.Map;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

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
			description = "Email can't be changed here: that needs re-verification, which waits for email sending.")
	@ApiResponse(responseCode = "200", description = "Updated; body is the user")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@PatchMapping("/api/account/me")
	UserResponse update(@Valid @RequestBody UpdateProfileRequest request, Authentication auth) {
		return accounts.updateProfile(UUID.fromString(auth.getName()), request);
	}

	@ExceptionHandler(AccountService.DuplicateEmailException.class)
	ResponseEntity<Map<String, Object>> duplicate() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", AccountConstants.ERROR_EMAIL_TAKEN));
	}
}
