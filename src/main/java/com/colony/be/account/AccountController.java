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
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/auth")
@RequiredArgsConstructor
class AccountController {

	private final AccountService accounts;

	@Operation(summary = "Create an account with email and password")
	@ApiResponse(responseCode = "201", description = "Account created")
	@ApiResponse(responseCode = "400", description = "Validation errors per field")
	@ApiResponse(responseCode = "409", description = "Email already registered")
	@PostMapping("/signup")
	@ResponseStatus(HttpStatus.CREATED)
	UserResponse signup(@Valid @RequestBody SignupRequest request) {
		return accounts.signup(request);
	}

	@Operation(summary = "The signed-in user")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping("/me")
	UserResponse me(Authentication auth) {
		return accounts.get(UUID.fromString(auth.getName()));
	}

	@ExceptionHandler(AccountService.DuplicateEmailException.class)
	ResponseEntity<Map<String, Object>> duplicate() {
		return ResponseEntity.status(HttpStatus.CONFLICT).body(Map.of("error", AccountConstants.ERROR_EMAIL_TAKEN));
	}
}
