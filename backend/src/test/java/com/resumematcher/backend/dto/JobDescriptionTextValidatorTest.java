package com.resumematcher.backend.dto;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;

import jakarta.validation.ConstraintViolation;
import jakarta.validation.Validation;
import jakarta.validation.Validator;
import jakarta.validation.ValidatorFactory;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * Boundaries of the job description rules, through the real Bean Validation
 * engine on both request types that carry one. The frontend counterpart is
 * JobDescriptionCard (maxLength 5000 on value.length, minimum 100 on
 * value.trim().length).
 */
class JobDescriptionTextValidatorTest {

	private static ValidatorFactory factory;
	private static Validator validator;

	@BeforeAll
	static void createValidator() {
		factory = Validation.buildDefaultValidatorFactory();
		validator = factory.getValidator();
	}

	@AfterAll
	static void closeFactory() {
		factory.close();
	}

	@Test
	void acceptsExactlyTheMinimumAndExactlyTheMaximum() {
		assertThat(messages("a".repeat(100))).isEmpty();
		assertThat(messages("a".repeat(5000))).isEmpty();
	}

	@Test
	void rejectsOneBelowTheMinimumAndOneAboveTheMaximum() {
		assertThat(messages("a".repeat(99))).containsExactly("Job description must be at least 100 characters");
		assertThat(messages("a".repeat(5001))).containsExactly("Job description must be at most 5000 characters");
	}

	@Test
	void theMinimumCountsTrimmedTextButTheMaximumCountsEverything() {
		// 99 real characters padded far past 100 still too short - as the frontend says.
		assertThat(messages("   " + "a".repeat(99) + "\n\n\t ")).containsExactly(
				"Job description must be at least 100 characters");
		// Inner whitespace counts towards the minimum, as in value.trim().length.
		assertThat(messages("a".repeat(50) + " ".repeat(20) + "a".repeat(30))).isEmpty();
		// 100 real characters plus padding that takes the raw length past 5000:
		// the textarea's maxLength would never allow it, so neither does the API.
		assertThat(messages("a".repeat(100) + " ".repeat(4901))).containsExactly(
				"Job description must be at most 5000 characters");
		assertThat(messages("a".repeat(100) + " ".repeat(4900))).isEmpty();
	}

	@Test
	void blankAndMissingValuesReportBlank() {
		for (String blank : new String[] {null, "", " ", "\n\t\r", "\u00A0\u2007\u202F\u3000\uFEFF\u2028"}) {
			assertThat(messages(blank)).as("%s", blank == null ? "null" : blank.codePoints().boxed().toList())
					.containsExactly("Job description must not be blank");
		}
	}

	@Test
	void anythingJavaConsidersBlankIsStillRejected() {
		// U+001C..U+001F are whitespace to Java (the old @NotBlank) but not to
		// JavaScript's trim(). Still rejected, so the new rule is no weaker.
		assertThat(messages("\u001C\u001D\u001E\u001F".repeat(40))).containsExactly(
				"Job description must not be blank");
	}

	@Test
	void trimsExactlyWhatJavaScriptTrims() {
		// Stripped by JS trim() (no-break spaces, BOM, line/paragraph separators)...
		String jsWhitespace = "\u00A0\u1680\u2000\u200A\u2007\u202F\u205F\u3000\uFEFF\u2028\u2029\u000B\f";
		assertThat(messages(jsWhitespace + "a".repeat(99) + jsWhitespace)).containsExactly(
				"Job description must be at least 100 characters");
		// ...but zero-width space U+200B and U+180E are not whitespace to JS, so they count.
		assertThat(JobDescriptionTextValidator.ecmaScriptTrimmedLength("\u200B" + "a".repeat(99))).isEqualTo(100);
		assertThat(JobDescriptionTextValidator.ecmaScriptTrimmedLength("\u180E" + "a".repeat(99))).isEqualTo(100);
	}

	@Test
	void countsUtf16CodeUnitsLikeJavaScript() {
		// U+1F600 is one code point but two UTF-16 code units, as JS String.length counts it.
		String emoji = "\uD83D\uDE00";
		assertThat(messages(emoji.repeat(50))).isEmpty();
		assertThat(messages(emoji.repeat(49) + "a")).containsExactly(
				"Job description must be at least 100 characters");
		assertThat(messages(emoji.repeat(2500))).isEmpty();
		assertThat(messages(emoji.repeat(2500) + "a")).containsExactly(
				"Job description must be at most 5000 characters");
		// Accented text as precomposed and as combining sequences: each code unit counts.
		assertThat(messages("\u00E9".repeat(100))).isEmpty();
		assertThat(messages("e\u0301".repeat(50))).isEmpty();
		assertThat(messages("e\u0301".repeat(49) + "e")).containsExactly(
				"Job description must be at least 100 characters");
	}

	@Test
	void bothRequestTypesApplyTheSameRule() {
		String tooLong = "a".repeat(5001);
		Set<ConstraintViolation<AnalysisRequest>> analysis = validator.validate(new AnalysisRequest(tooLong));
		assertThat(analysis).extracting(ConstraintViolation::getMessage)
				.containsExactly("Job description must be at most 5000 characters");
	}

	private static List<String> messages(String jobDescription) {
		return validator.validate(new ResumeMatchRequest(jobDescription)).stream()
				.map(ConstraintViolation::getMessage)
				.toList();
	}

}
