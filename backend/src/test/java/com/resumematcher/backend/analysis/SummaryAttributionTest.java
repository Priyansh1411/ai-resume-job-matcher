package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Fix B1: a summary may qualify a skill after naming it. */
class SummaryAttributionTest {

	private static final String RESUME = """
			Platform support analyst
			Packaged the reporting utility in Docker and wrote Python checks for its output.
			I am studying Azure and Django in the evenings.
			I have no hands-on experience with Kubernetes.
			The infrastructure team maintained the Terraform and PostgreSQL configuration.
			""";

	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_SCHEMA, "v3");
	private final AnalysisOutputValidator validator = generator.validator();
	private final Context context = generator.context(RESUME, DocumentTaint.NONE);

	private Optional<Reason> check(String summary) {
		return validator.checkSummary(summary, context);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"The resume shows Docker packaging work. Azure is described as study, while Kubernetes is explicitly"
					+ " not hands-on and Terraform was maintained by another team.",
			"Docker and Python work is shown; Django is described as currently being learned, and PostgreSQL work"
					+ " is attributed to the infrastructure team.",
			"Docker packaging is shown, and Azure is something the candidate is studying.",
			"Python checks are shown, with Kubernetes as no practical experience.",
			"Docker work is shown, rather than operating Kubernetes directly." })
	void keepsAccurateQualificationsAfterTheSkill(String summary) {
		assertThat(check(summary)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"The resume shows Terraform work described as hands-on.",
			"Hands-on Kubernetes work is shown." })
	void stillRemovesClaimsTheQualifiersDoNotCover(String summary) {
		assertThat(check(summary)).isPresent();
	}

	@Test
	void creditsAVendorsWorkToTheVendor() {
		Context delivery = generator.context("Delivery manager\nManaged a vendor whose engineers built the"
				+ " Kubernetes platform.\nRan weekly planning sessions.", DocumentTaint.NONE);
		assertThat(validator.checkSummary("It describes managing a vendor whose engineers built the Kubernetes"
				+ " platform, rather than building or operating Kubernetes directly.", delivery)).isEmpty();
	}

}
