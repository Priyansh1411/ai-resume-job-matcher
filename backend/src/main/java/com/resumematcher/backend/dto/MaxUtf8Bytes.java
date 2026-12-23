package com.resumematcher.backend.dto;

import java.lang.annotation.Documented;
import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

import jakarta.validation.Constraint;
import jakarta.validation.Payload;

/**
 * Limits a string by its UTF-8 encoded length in bytes rather than by its
 * character count - {@code @Size} counts UTF-16 code units, which under-counts
 * any non-ASCII text against a byte-based limit (a 38-unit string of emoji is
 * 76 bytes). {@code null} is considered valid; combine with {@code @NotBlank}
 * where a value is required.
 */
@Documented
@Constraint(validatedBy = MaxUtf8BytesValidator.class)
@Target({ ElementType.FIELD, ElementType.PARAMETER, ElementType.RECORD_COMPONENT, ElementType.METHOD })
@Retention(RetentionPolicy.RUNTIME)
public @interface MaxUtf8Bytes {

	int value();

	String message() default "Value is too long";

	Class<?>[] groups() default {};

	Class<? extends Payload>[] payload() default {};
}
