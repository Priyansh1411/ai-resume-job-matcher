package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.junit.jupiter.api.Test;

/** Token bounds, deterministic truncation and personal-data minimisation. */
class TextSafeguardsTest {

	private final PersonalDataMinimizer minimizer = new PersonalDataMinimizer();

	@Test
	void tokenUpperBoundIsTheUtf8ByteLength() {
		assertThat(TokenEstimates.upperBound("abc")).isEqualTo(3);
		assertThat(TokenEstimates.upperBound("é")).isEqualTo(2);
		assertThat(TokenEstimates.upperBound("🙂")).isEqualTo(4);
		assertThat(TokenEstimates.upperBound(null)).isZero();
		assertThat(TokenEstimates.chatInputUpperBound(List.of("ab", "cde"), "{}"))
				.isEqualTo(TokenEstimates.PER_REQUEST_OVERHEAD + 2 + 2 * TokenEstimates.PER_MESSAGE_OVERHEAD + 5);
	}

	@Test
	void shortTextIsKeptWhole() {
		BoundedText bounded = BoundedText.of("line one\nline two", 1000);
		assertThat(bounded.truncated()).isFalse();
		assertThat(bounded.text()).isEqualTo("line one\nline two");
	}

	@Test
	void longTextKeepsWholeLeadingLinesAndSaysWhatWasLeftOut() {
		String text = "first line\n" + "second line\n" + "x".repeat(500);
		BoundedText bounded = BoundedText.of(text, 100);

		assertThat(bounded.truncated()).isTrue();
		assertThat(bounded.text()).startsWith("first line\nsecond line\n")
				.contains("[Truncated: the remaining " + (text.length() - bounded.includedChars())
						+ " characters were not included.]")
				.doesNotContain("xxx");
		assertThat(TokenEstimates.upperBound(bounded.text())).isLessThanOrEqualTo(100);
		// Deterministic.
		assertThat(BoundedText.of(text, 100)).isEqualTo(bounded);
	}

	@Test
	void aSingleOverlongLineIsCutAtACharacterBoundary() {
		String text = "é".repeat(200);
		BoundedText bounded = BoundedText.of(text, 120);
		assertThat(bounded.truncated()).isTrue();
		assertThat(TokenEstimates.upperBound(bounded.text())).isLessThanOrEqualTo(120);
		assertThat(bounded.text()).doesNotContain("\uFFFD");
	}

	@Test
	void removesContactDetailsLinksNamesAndPersonalAttributes() {
		String resume = """
				Riley Canary-Example
				riley.canary@example.com | +1 (415) 555-0199 | linkedin.com/in/riley-canary
				https://github.com/riley-canary
				Date of birth: 01/02/1990
				Nationality: Exampleland
				Backend engineer at Example Corp, 2019 - 2023. Built Java services for Riley Canary-Example's team.
				""";

		PersonalDataMinimizer.Minimized result = minimizer.minimize(resume);

		assertThat(result.text())
				.doesNotContain("riley.canary@example.com", "555-0199", "linkedin.com/in/riley-canary",
						"github.com/riley-canary", "01/02/1990", "Exampleland", "Riley Canary-Example")
				.contains("[email]", "[phone]", "[link]", "[name]", "Date of birth: [removed]",
						"Backend engineer at Example Corp, 2019 - 2023. Built Java services");
		assertThat(result.redactions()).containsKeys("email", "phone", "link", "name", "personalAttribute");
	}

	@Test
	void leavesYearsDatesAndNumbersThatAreNotPhoneNumbers() {
		String text = "Senior Engineer\n2015-2019, 2019 - 2023; cut costs by 1,200,000 USD; 2021-03-15; 99.95% uptime";
		assertThat(minimizer.minimize(text).text()).isEqualTo(text);
	}

	@Test
	void doesNotTreatATitleLineAsAName() {
		assertThat(PersonalDataMinimizer.leadingName("Senior Backend Engineer\nJava")).isNull();
		assertThat(PersonalDataMinimizer.leadingName("Resume\nJava")).isNull();
		assertThat(PersonalDataMinimizer.leadingName("Ana María López\nJava")).isEqualTo("Ana María López");
	}

}
