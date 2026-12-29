package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Optional;

import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/** Fixes B1 and B2: summary qualifiers, judged per mention. */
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

	// Fix B2: the clause's wording applies only to the mention it qualifies.

	@ParameterizedTest
	@ValueSource(strings = {
			"Kubernetes work is not quantified.",
			"Terraform was maintained by the candidate.",
			"The resume shows machine learning training pipelines.",
			"No Azure experience is shown, and Terraform work is hands-on.",
			"Django study is mentioned, and Kubernetes operation is evidenced.",
			"The role asks for Kubernetes and the resume shows Terraform delivery.",
			"Led releases without downtime using Kubernetes.",
			"Terraform is listed, and PostgreSQL tuning is shown in detail." })
	void aQualifierForOneSkillDoesNotExemptAnother(String summary) {
		assertThat(check(summary)).isPresent();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"No Kubernetes experience or Terraform work is shown.",
			"Docker packaging is shown; Kubernetes would strengthen the application.",
			"Docker work is evident, and the role asks for Kubernetes.",
			"Kubernetes, Terraform and PostgreSQL are not shown.",
			"Docker work is shown without using Kubernetes.",
			"The resume mentions Kubernetes and Terraform.",
			"Docker is shown, and Kubernetes is preferred by the job." })
	void keepsQualifiersThatCoverTheSkill(String summary) {
		assertThat(check(summary)).isEmpty();
	}

	// Refinements found with the development set.

	@ParameterizedTest
	@ValueSource(strings = {
			"Docker work is shown, and Kubernetes has no practical use in the resume.",
			"Docker work is shown; Terraform configuration was maintained by another team.",
			"Docker work is shown, and Azure is described as weekend study.",
			"Docker work is shown, and Django appears as self-study through tutorials.",
			"Docker work is shown, and Kubernetes has not been shown." })
	void keepsRefinedQualifiers(String summary) {
		assertThat(check(summary)).isEmpty();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"The resume meets the role's main requirement with hands-on Kubernetes cluster operation.",
			"Terraform modules were built by the candidate.",
			"Kubernetes is described as hands-on study support for colleagues.",
			"The resume shows machine learning described as training work.",
			"Kubernetes payment jobs for the clinic are shown.",
			"Kubernetes has been used in production." })
	void refinementsDoNotExemptClaims(String summary) {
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
