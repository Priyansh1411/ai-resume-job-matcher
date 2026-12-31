package com.resumematcher.backend.controller;

import java.time.Instant;
import java.util.Map;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.security.AccountNotFoundException;
import com.resumematcher.backend.security.CurrentUserProvider;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/account}: the caller's own account - its email, when it was
 * created and, in the public demo, when it expires and is deleted (UTC).
 */
@RestController
public class AccountInfoController {

	public record AccountView(String email, Instant createdAt, Instant expiresAt) {
	}

	private final UserRepository userRepository;
	private final CurrentUserProvider currentUserProvider;

	public AccountInfoController(UserRepository userRepository, CurrentUserProvider currentUserProvider) {
		this.userRepository = userRepository;
		this.currentUserProvider = currentUserProvider;
	}

	@GetMapping("/api/account")
	public AccountView account() {
		String userId = currentUserProvider.getCurrentUserId()
				.orElseThrow(() -> new IllegalStateException("Authenticated user id was not available"));
		User user = userRepository.findById(userId)
				.orElseThrow(() -> new AccountNotFoundException("The account no longer exists"));
		return new AccountView(user.getEmail(), AccountExpiryPolicy.toInstant(user.getCreatedAt()),
				AccountExpiryPolicy.toInstant(user.getExpiresAt()));
	}

	// Deleted by a concurrent request after this one passed the filter.
	@ExceptionHandler(AccountNotFoundException.class)
	public ResponseEntity<Map<String, String>> handleAccountNotFound(AccountNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.UNAUTHORIZED)
				.body(Map.of("error", "Authentication is required to access this resource"));
	}

}
