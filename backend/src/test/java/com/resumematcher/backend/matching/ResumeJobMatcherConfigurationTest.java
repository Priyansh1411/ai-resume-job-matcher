package com.resumematcher.backend.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.observability.OpenAiMetrics;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.SkillMentionFinder;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class ResumeJobMatcherConfigurationTest {

	private final ResumeJobMatcherConfiguration configuration = new ResumeJobMatcherConfiguration();

	private final ConfiguredKeywordMatcher keywordResumeJobMatcher = keywordMatcher("v2");

	private final OpenAiMetrics openAiMetrics = new OpenAiMetrics(new SimpleMeterRegistry());

	static ConfiguredKeywordMatcher keywordMatcher(String version) {
		SkillDictionary dictionary = new SkillDictionary();
		SkillMentionFinder finder = new SkillMentionFinder(dictionary);
		return new ConfiguredKeywordMatcher(version,
				new KeywordResumeJobMatcher(new JobDescriptionRequirementParser(new SkillKeywordMatcher(dictionary))),
				new EvidenceResumeJobMatcher(new JobRequirementExtractor(finder, true),
						new ResumeSkillAnalyzer(finder, new PersonalDataMinimizer()), 0.25));
	}

	@Test
	void selectsTheKeywordRulesByVersion() {
		String jd = "Requirements: Java and Docker";
		String resume = "Built Java services. I have never used Docker.";
		assertThat(keywordMatcher("v1").match(Set.of("java", "docker"), resume, jd).scoringVersion())
				.isEqualTo(MatchResult.KEYWORD_V1);
		MatchResult v2 = keywordMatcher("v2").match(Set.of("java", "docker"), resume, jd);
		assertThat(v2.scoringVersion()).isEqualTo(EvidenceResumeJobMatcher.KEYWORD_V2);
		assertThat(v2.missingRequiredSkills()).containsExactly("docker");
		assertThat(ConfiguredKeywordMatcher.DEFAULT_VERSION).isEqualTo("v2");
		assertThatThrownBy(() -> keywordMatcher("v3")).isInstanceOf(IllegalStateException.class);
	}

	@Test
	void usesTheKeywordMatcherDirectlyWhenSemanticMatchingIsDisabled() {
		ResumeJobMatcher result = configuration.resumeJobMatcher(false, keywordResumeJobMatcher, null, openAiMetrics);

		assertThat(result).isSameAs(keywordResumeJobMatcher);
	}

	@Test
	void usesTheProviderOnlyWithConsentAndFallsBackWhenItFails() {
		AtomicInteger calls = new AtomicInteger();
		EmbeddingClient failingEmbeddingClient = text -> {
			calls.incrementAndGet();
			throw new EmbeddingException("provider down");
		};

		ResumeJobMatcher result =
				configuration.resumeJobMatcher(true, keywordResumeJobMatcher, failingEmbeddingClient, openAiMetrics);

		assertThat(result).isInstanceOf(ConsentAwareResumeJobMatcher.class);
		Set<String> skills = Set.of("Java");
		String jd = "Requirements: Java and Docker";
		assertThat(result.match(skills, "Java developer", jd).mode()).isEqualTo(MatchingMode.KEYWORD);
		assertThat(result.match(skills, "Java developer", jd, false).mode()).isEqualTo(MatchingMode.KEYWORD);
		assertThat(calls).hasValue(0);

		assertThat(result.match(skills, "Java developer", jd, true).mode()).isEqualTo(MatchingMode.KEYWORD_FALLBACK);
		assertThat(calls).hasPositiveValue();
	}

}
