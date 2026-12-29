package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;

import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.api.Test;

/** Fix A: ambiguous skill names on narrative lines without a technical cue word (validator only). */
class ValidatorEvidenceTest {

	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_SCHEMA, "v3");

	private static final String TECHNICAL_TITLE = "Client developer\n";

	private Context context(String resume, String... jobSkills) {
		return generator.context(resume, DocumentTaint.NONE, Set.of(jobSkills));
	}

	@ParameterizedTest(name = "credits {1} in \"{0}\"")
	@CsvSource(delimiter = '|', value = {
			"React booking screens with a separate view for cancelled visits.|react",
			"I built Ruby conflict logic for shared meeting rooms.|ruby",
			"Go scheduler for nightly stock reconciliation.|go",
			"Rewrote the invoice importer in Rust after repeated failures.|rust",
			"Swift onboarding screens for a pharmacy loyalty scheme.|swift",
			"Built booking screens with React and kept them accessible.|react",
			"Trained ML churn models on two years of renewal history.|machine learning",
			"R regression models for clinic waiting times.|r",
			"Oracle stored procedures for monthly ledger closing.|oracle",
			"Flask views for a volunteer sign-up form.|flask" })
	void creditsAnAmbiguousNameUsedForSoftwareWork(String line, String skill) {
		Context context = context(TECHNICAL_TITLE + line, skill);
		assertThat(context.evidencedSkills()).contains(skill);
	}

	@ParameterizedTest(name = "no credit for {1} in \"{0}\"")
	@CsvSource(delimiter = '|', value = {
			"React quickly to stock alerts from the warehouse.|react",
			"React to customer complaints within one working day.|react",
			"Go live checklist owner for the store opening.|go",
			"Worked at Oracle as an office coordinator.|oracle",
			"Swift Logistics account coordinator for northern routes.|swift",
			"Ruby Patel and I planned the training rota.|ruby",
			"Reported to Ruby on weekly stock counts.|ruby",
			"Swift Response Award For Customer Care Excellence|swift",
			"EXPRESS DELIVERY COORDINATOR FOR REGIONAL DEPOTS|express",
			"Express interest forms for the volunteer programme.|express",
			"Rust removal on the warehouse shelving frames.|rust",
			"Oracle's regional office relocation project.|oracle" })
	void givesNoCreditForOrdinaryNameOrCompanyUses(String line, String skill) {
		Context context = context(TECHNICAL_TITLE + line, skill);
		assertThat(context.evidencedSkills()).doesNotContain(skill);
		assertThat(context.claimedSkills()).doesNotContain(skill);
	}

	@Test
	void anImpliedSkillComesWithTheName() {
		Context context = context(TECHNICAL_TITLE + "GHA workflows for tagging releases.", "github actions");
		assertThat(context.evidencedSkills()).contains("github actions", "ci/cd");
	}

	@Test
	void needsTheJobToNameTheSkill() {
		String resume = TECHNICAL_TITLE + "React booking screens with a separate view for cancelled visits.";
		assertThat(context(resume, "vue").evidencedSkills()).doesNotContain("react");
		assertThat(generator.context(resume, DocumentTaint.NONE).evidencedSkills()).doesNotContain("react");
	}

	@Test
	void needsATechnicalSettingElsewhereInTheResume() {
		assertThat(context("Shop assistant\nReact booking screens for the shop.", "react").evidencedSkills())
				.doesNotContain("react");
	}

	@Test
	void keepsTheClaimRulesForNegatedLearningAndOthersWork() {
		String resume = TECHNICAL_TITLE + "Built TypeScript forms for refunds.\n"
				+ "I have never built React screens for a live product.\n"
				+ "Currently learning Go scheduler patterns.\n"
				+ "Contractors built the Swift onboarding screens.";
		Context context = context(resume, "react", "go", "swift", "typescript");
		assertThat(context.evidencedSkills()).containsExactly("typescript");
	}

	@Test
	void neverAddsCreditToSkillsLists() {
		Context context = context(TECHNICAL_TITLE + "Skills: React, Git\nPlanned the office move.", "react");
		assertThat(context.evidencedSkills()).doesNotContain("react");
		assertThat(context.claimedSkills()).contains("react");
	}

	@Test
	void leavesLinesTheKeywordRulesAlreadyReadUnchanged() {
		String resume = TECHNICAL_TITLE + "Built React components for the web app.";
		assertThat(context(resume, "react").lines()).isEqualTo(generator.context(resume, DocumentTaint.NONE).lines());
	}

}
