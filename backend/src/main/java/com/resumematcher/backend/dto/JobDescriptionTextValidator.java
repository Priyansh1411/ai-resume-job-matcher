package com.resumematcher.backend.dto;

import jakarta.validation.ConstraintValidator;
import jakarta.validation.ConstraintValidatorContext;

public class JobDescriptionTextValidator implements ConstraintValidator<JobDescriptionText, CharSequence> {

	static final String BLANK_MESSAGE = "Job description must not be blank";
	static final String TOO_SHORT_MESSAGE =
			"Job description must be at least " + JobDescriptionText.MIN_CHARACTERS + " characters";
	static final String TOO_LONG_MESSAGE =
			"Job description must be at most " + JobDescriptionText.MAX_CHARACTERS + " characters";

	@Override
	public boolean isValid(CharSequence value, ConstraintValidatorContext context) {
		String message = violation(value);
		if (message == null) {
			return true;
		}
		context.disableDefaultConstraintViolation();
		context.buildConstraintViolationWithTemplate(message).addConstraintViolation();
		return false;
	}

	/** The rule {@code value} breaks, or {@code null} if it is acceptable. */
	static String violation(CharSequence value) {
		// Blank by Java's definition too (as the @NotBlank this replaced), so
		// nothing that was rejected as blank before is accepted now.
		if (value == null || value.toString().isBlank() || ecmaScriptTrimmedLength(value) == 0) {
			return BLANK_MESSAGE;
		}
		if (value.length() > JobDescriptionText.MAX_CHARACTERS) {
			return TOO_LONG_MESSAGE;
		}
		if (ecmaScriptTrimmedLength(value) < JobDescriptionText.MIN_CHARACTERS) {
			return TOO_SHORT_MESSAGE;
		}
		return null;
	}

	/** {@code value.trim().length} as JavaScript computes it. */
	static int ecmaScriptTrimmedLength(CharSequence value) {
		int start = 0;
		int end = value.length();
		while (start < end && isEcmaScriptWhitespace(value.charAt(start))) {
			start++;
		}
		while (end > start && isEcmaScriptWhitespace(value.charAt(end - 1))) {
			end--;
		}
		return end - start;
	}

	/**
	 * ECMAScript's WhiteSpace and LineTerminator code points (ECMA-262,
	 * "White Space" and "Line Terminators"), which is what
	 * {@code String.prototype.trim()} strips. Unlike Java's
	 * {@code Character.isWhitespace}, this includes no-break spaces (U+00A0,
	 * U+2007, U+202F) and U+FEFF, and excludes U+001C-U+001F.
	 */
	static boolean isEcmaScriptWhitespace(char c) {
		return switch (c) {
			case '\t', '\u000B', '\f', '\uFEFF', '\n', '\r', '\u2028', '\u2029' -> true;
			default -> Character.getType(c) == Character.SPACE_SEPARATOR;
		};
	}
}
