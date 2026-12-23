package com.resumematcher.backend.dto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * The job description rules, enforced exactly as the frontend's
 * JobDescriptionCard enforces them, so the two can't disagree about whether a
 * given text is acceptable:
 * <ul>
 * <li>not blank;</li>
 * <li>at least {@link #MIN_CHARACTERS} characters after trimming leading and
 * trailing whitespace - with JavaScript's {@code String.prototype.trim()}
 * definition of whitespace, which the frontend uses, not Java's;</li>
 * <li>at most {@link #MAX_CHARACTERS} characters in total, untrimmed - the
 * textarea's {@code maxLength}.</li>
 * </ul>
 * "Characters" are UTF-16 code units on both sides: JavaScript's
 * {@code String.length}, the {@code maxLength} attribute and Java's
 * {@code String.length()} all count them, so an emoji outside the Basic
 * Multilingual Plane counts as 2 everywhere.
 *
 * <p>One constraint rather than {@code @NotBlank} + {@code @Size}, so a value
 * that breaks several rules always reports the same, most relevant message
 * instead of whichever violation the validator happens to list first.
 */
@Documented
@Constraint(validatedBy = JobDescriptionTextValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface JobDescriptionText {

	int MIN_CHARACTERS = 100;
	int MAX_CHARACTERS = 5000;

	String message() default "Invalid job description";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};
}
