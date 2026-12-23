package com.colony.be.shared.web;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.NoSuchElementException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.http.converter.HttpMessageNotReadableException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;
import org.springframework.web.method.annotation.MethodArgumentTypeMismatchException;
import org.springframework.web.multipart.MaxUploadSizeExceededException;
import org.springframework.web.multipart.MultipartException;
import org.springframework.web.multipart.support.MissingServletRequestPartException;

/** One JSON error shape: {"error": code, "fields": {...}?}. Never leaks stack traces. Module-specific errors live in their controllers. */
@RestControllerAdvice
class ApiExceptionHandler {

	static final String ERROR_VALIDATION_FAILED = "validation_failed";
	static final String ERROR_MALFORMED_REQUEST = "malformed_request";
	static final String ERROR_NOT_FOUND = "not_found";
	static final String ERROR_PAYLOAD_TOO_LARGE = "payload_too_large";

	@ExceptionHandler(MethodArgumentNotValidException.class)
	ResponseEntity<Map<String, Object>> invalid(MethodArgumentNotValidException e) {
		Map<String, String> fields = new LinkedHashMap<>();
		e.getBindingResult().getFieldErrors().forEach(f -> fields.putIfAbsent(f.getField(), f.getDefaultMessage()));
		return ResponseEntity.badRequest().body(Map.of("error", ERROR_VALIDATION_FAILED, "fields", fields));
	}

	/** Malformed JSON, a wrong-typed field or path variable, or a broken upload: still the one error shape, never Spring's empty 400. */
	@ExceptionHandler({HttpMessageNotReadableException.class, MultipartException.class, MissingServletRequestPartException.class,
			MethodArgumentTypeMismatchException.class})
	ResponseEntity<Map<String, Object>> unreadable() {
		return ResponseEntity.badRequest().body(Map.of("error", ERROR_MALFORMED_REQUEST));
	}

	/** An upload over {@code spring.servlet.multipart.max-file-size}, caught before any controller runs. */
	@ExceptionHandler(MaxUploadSizeExceededException.class)
	ResponseEntity<Map<String, Object>> tooLarge() {
		return ResponseEntity.status(HttpStatus.CONTENT_TOO_LARGE).body(Map.of("error", ERROR_PAYLOAD_TOO_LARGE));
	}

	/** A lookup came up empty, e.g. an access cookie that outlived its deleted account. */
	@ExceptionHandler(NoSuchElementException.class)
	ResponseEntity<Map<String, Object>> notFound() {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ERROR_NOT_FOUND));
	}
}
