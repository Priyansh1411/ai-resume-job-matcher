package com.resumematcher.backend.controller;

import java.util.Map;

import com.resumematcher.backend.dto.DeleteAccountRequest;
import com.resumematcher.backend.security.AccountDeletionService;
import com.resumematcher.backend.security.AccountNotFoundException;
import com.resumematcher.backend.security.IncorrectPasswordException;
import com.resumematcher.backend.security.JwtClaims;
import com.resumematcher.backend.security.JwtService;
import com.resumematcher.backend.security.RateLimitExceededException;
import com.resumematcher.backend.security.RevocationStatusUnavailableException;
import jakarta.validation.Valid;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.transaction.TransactionException;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/**
 * The caller's own account. There is deliberately no account id in the path:
 * the account deleted is always the one the token was issued to.
 */
@RestController
public class AccountController {

	private static final String BEARER_PREFIX = "Bearer ";

	private static final String UNAVAILABLE_MESSAGE =
			"Your account could not be deleted right now. Please try again shortly.";

	private final AccountDeletionService accountDeletionService;
	private final JwtService jwtService;

	public AccountController(AccountDeletionService accountDeletionService, JwtService jwtService) {
		this.accountDeletionService = accountDeletionService;
		this.jwtService = jwtService;
	}

	/**
	 * Permanently deletes the account, its resumes and everything stored with
	 * them, and ends all of the account's sessions. 204 on success.
	 */
	@DeleteMapping("/api/account")
	public ResponseEntity<Void> deleteAccount(@RequestHeader("Authorization") String authorizationHeader,
			@Valid @RequestBody DeleteAccountRequest request) {
		String token = authorizationHeader.substring(BEARER_PREFIX.length());

		// /api/account requires authentication, so reaching here without valid
		// claims means the security configuration let an unauthenticated request
		// through: a bug to fail loudly on, as in AuthController's logout.
		JwtClaims claims = jwtService.validateAndGetClaims(token)
				.orElseThrow(() -> new IllegalStateException(
						"Authenticated request reached account deletion without valid claims"));

		accountDeletionService.deleteOwnAccount(claims, request.currentPassword());
		return ResponseEntity.noContent().build();
	}

	// 403 with a JSON body: the frontend treats it as an ordinary error, not as
	// an ended session (sessionRejection.ts).
	@ExceptionHandler(IncorrectPasswordException.class)
	public ResponseEntity<Map<String, String>> handleIncorrectPassword(IncorrectPasswordException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", ex.getMessage()));
	}

	// The account was deleted by a concurrent request after this one passed the
	// authentication filter: the session has ended, exactly as the filter would
	// have said.
	@ExceptionHandler(AccountNotFoundException.class)
	public ResponseEntity<Map<String, String>> handleAccountNotFound(AccountNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
				.body(Map.of("error", "Authentication is required to access this resource"));
	}

	// Same status, header and body as login's per-account limit.
	@ExceptionHandler(RateLimitExceededException.class)
	public ResponseEntity<Map<String, String>> handleRateLimitExceeded(RateLimitExceededException ex) {
		return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
				.header("Retry-After", String.valueOf(ex.getRetryAfterSeconds()))
				.body(Map.of("error", ex.getMessage()));
	}

	// The transaction rolled back, or its outcome is unknown: never reported as
	// a deletion, and never as "nothing was deleted" either, since a failed
	// commit can't always tell. The client may retry; if the account is in fact
	// gone, its next request is answered 401.
	@ExceptionHandler({ RevocationStatusUnavailableException.class, DataAccessException.class,
			TransactionException.class })
	public ResponseEntity<Map<String, String>> handleUnavailable(RuntimeException ex) {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", UNAVAILABLE_MESSAGE));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<Map<String, String>> handleValidationError(MethodArgumentNotValidException ex) {
		String message = ex.getBindingResult().getFieldErrors().stream()
				.findFirst()
				.map(error -> error.getDefaultMessage())
				.orElse("Invalid request");
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", message));
	}

}
