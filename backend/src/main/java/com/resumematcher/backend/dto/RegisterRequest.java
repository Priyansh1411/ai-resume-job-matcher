package com.resumematcher.backend.dto;

import com.resumematcher.backend.security.PasswordLimits;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.Size;

public record RegisterRequest(
		@NotBlank(message = "Email must not be blank")
		@Email(message = "Email must be a valid email address")
		// users.email is VARCHAR(255); @Email alone accepts addresses up to ~320
		// characters (64-character local part + 255-character domain).
		@Size(max = 255, message = "Email must be at most 255 characters")
		String email,

		@NotBlank(message = "Password must not be blank")
		@Size(min = 8, message = "Password must be at least 8 characters")
		// BCrypt only accepts up to 72 bytes of input, and Spring Security's
		// encoder throws (rather than silently truncating) beyond that.
		@MaxUtf8Bytes(value = PasswordLimits.MAX_PASSWORD_BYTES, message = "Password must be at most 72 bytes long")
		String password
) {
}
