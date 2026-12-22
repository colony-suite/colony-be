package com.colony.be.tools;

import io.swagger.v3.oas.annotations.Operation;
import io.swagger.v3.oas.annotations.responses.ApiResponse;
import java.util.List;
import java.util.UUID;
import lombok.RequiredArgsConstructor;
import org.springframework.security.core.Authentication;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api")
@RequiredArgsConstructor
class ToolsController {

	private final ToolsService tools;

	@Operation(summary = "The catalogue of Colony tools (public)")
	@ApiResponse(responseCode = "200", description = "Every tool, with status available or coming_soon")
	@GetMapping("/tools")
	List<Tool> catalogue() {
		return tools.catalogue();
	}

	@Operation(summary = "The tools this account has signed in to, with first and last sign-in")
	@ApiResponse(responseCode = "200", description = "Most recent sign-in first; empty if none")
	@ApiResponse(responseCode = "401", description = "Not signed in")
	@GetMapping("/account/tools")
	List<ToolSignInResponse> signedIn(Authentication auth) {
		return tools.signedIn(UUID.fromString(auth.getName()));
	}
}
