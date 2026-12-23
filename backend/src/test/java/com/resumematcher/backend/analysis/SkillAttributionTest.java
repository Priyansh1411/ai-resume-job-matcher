package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import com.resumematcher.backend.matching.benchmark.Batch4bCases;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Line;
import com.resumematcher.backend.profile.SkillMentionFinder.Claim;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;

/**
 * The analysis-layer attribution rule ({@link SkillAttribution}), on
 * development phrasings. The frozen held-out cases are measured separately
 * by {@link AdversarialSuiteTest}.
 */
class SkillAttributionTest {

	private final ResumeSkillAnalyzer analyzer = new ResumeSkillAnalyzer(AnalysisTestSupport.finder(),
			new PersonalDataMinimizer());
	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_OBJECT);

	@ParameterizedTest
	@ValueSource(strings = {
			"Led engineers who built the Redis caching layer.",
			"Our contractors wrote the Ansible playbooks.",
			"The client's in-house developers implemented the payment flow in Kotlin.",
			"Presented insights from the Elasticsearch cluster operated by the search team.",
			"Delegated the Jenkins pipeline rewrite to two junior engineers.",
			"Mentored a student team; they shipped a Swift app to the App Store.",
			"Worked alongside the IT contractor who administered the Azure tenant.",
			"Demoed products for a partner whose platform runs on GCP.",
			"Subcontracted the Terraform work to a consultancy.",
			"My team had already migrated the reporting jobs to Python services.",
			"Liaised with a vendor that maintains our MongoDB clusters."})
	void creditsTheSkillToSomeoneElse(String line) {
		assertThat(claims(line)).as(line).containsOnly(Claim.THIRD_PARTY);
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"Built Spring Boot services used by 30 internal teams.",
			"We moved every service to Kubernetes in six months.",
			"Mentored three junior engineers on Python testing practices.",
			"Lead developer: rebuilt the checkout in Vue.",
			"Automated the Ansible roll-out that operations had always done by hand.",
			"Worked with an agency that designed the brand, and built the React front end myself.",
			"My manager suggested the approach; I implemented it in PyTorch.",
			"Our team built the Kafka-free event pipeline in Java.",
			"Built Kubernetes operators that platform engineers across the company rely on.",
			"Wrote Terraform modules that were reviewed by the platform team.",
			"Managed the vendor relationship and personally wrote the Go client library.",
			"Rewrote the services so they run on Kubernetes."})
	void leavesTheCandidatesOwnClaim(String line) {
		assertThat(claims(line)).as(line).containsOnly(Claim.CLAIMED);
	}

	@Test
	void listLinesAndHeadingsAreLeftAlone() {
		List<Line> lines = analyzer.lines("Skills\nJava, Docker, Kubernetes\nExperience\nThe vendor built Docker images.");
		List<Line> reattributed = SkillAttribution.reattribute(lines);
		assertThat(reattributed.get(0)).isNull();
		assertThat(reattributed.get(1)).isSameAs(lines.get(1));
		assertThat(reattributed.get(2)).isNull();
		assertThat(reattributed.get(3).mentions()).extracting(Mention::claim).containsOnly(Claim.THIRD_PARTY);
	}

	@Test
	void aThirdPartyLineNoLongerEvidencesTheSkillForTheValidator() {
		Context context = generator.context("Delivery manager\nManaged contractors who built the Kubernetes platform.\n"
				+ "Wrote Python scripts for reporting.", DocumentTaint.NONE);
		assertThat(context.evidencedSkills()).contains("python").doesNotContain("kubernetes");
		assertThat(context.claimedSkills()).doesNotContain("kubernetes");
		assertThat(context.mentionedSkills()).contains("kubernetes");
	}

	/**
	 * Where no line credits anyone else, the validator's sets are exactly the
	 * keyword rules' own ({@link ResumeSkillAnalyzer#analyze}); measured on every
	 * Batch 4B evaluation resume.
	 */
	@Test
	void withoutSuchALineTheValidatorSeesExactlyWhatTheKeywordRulesSee() {
		int compared = 0;
		for (Batch4bCases.Case c : Batch4bCases.cases()) {
			String resume = c.resumeText();
			List<Line> lines = analyzer.lines(resume);
			if (!SkillAttribution.reattribute(lines).equals(lines)) {
				continue;
			}
			ResumeSkillAnalyzer.Analysis analysis = analyzer.analyze(resume);
			Context context = generator.context(resume, DocumentTaint.NONE);
			Set<String> evidenced = new TreeSet<>();
			analysis.bySkill().values().stream().filter(e -> e.support() == ResumeSkillAnalyzer.Support.EVIDENCED)
					.forEach(e -> evidenced.add(e.skill()));
			assertThat(context.claimedSkills()).as(c.id()).isEqualTo(new TreeSet<>(analysis.claimedSkills()));
			assertThat(context.evidencedSkills()).as(c.id()).isEqualTo(evidenced);
			assertThat(context.mentionedSkills()).as(c.id()).isEqualTo(new TreeSet<>(analysis.bySkill().keySet()));
			compared++;
		}
		assertThat(compared).isGreaterThan(0);
	}

	private List<Claim> claims(String line) {
		List<Line> lines = analyzer.lines("Experience\n" + line);
		List<Line> reattributed = SkillAttribution.reattribute(lines);
		assertThat(reattributed.get(1).mentions()).as("dictionary skills in: " + line).isNotEmpty();
		return reattributed.get(1).mentions().stream().map(Mention::claim).distinct().toList();
	}

}
