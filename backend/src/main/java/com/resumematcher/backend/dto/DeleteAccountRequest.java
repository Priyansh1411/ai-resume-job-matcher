package com.resumematcher.backend.dto;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;

/**
 * {@code DELETE /api/account}. Both fields are required: the account's current
 * password, and {@code confirmation} set to exactly {@value #CONFIRMATION_PHRASE},
 * so a client can never delete an account by accident or with a default value.
 */
public record DeleteAccountRequest(
		@NotBlank(message = "Current password must not be blank")
		String currentPassword,

		@NotNull(message = DeleteAccountRequest.CONFIRMATION_MESSAGE)
		@Pattern(regexp = DeleteAccountRequest.CONFIRMATION_PHRASE, message = DeleteAccountRequest.CONFIRMATION_MESSAGE)
		String confirmation
) {

	public static final String CONFIRMATION_PHRASE = "DELETE";

	static final String CONFIRMATION_MESSAGE = "Type DELETE to confirm that the account should be permanently deleted";

}
