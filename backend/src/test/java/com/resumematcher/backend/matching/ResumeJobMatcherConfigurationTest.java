package com.resumematcher.backend.matching;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Set;
import java.util.concurrent.atomic.AtomicInteger;

import com.resumematcher.backend.observability.OpenAiMetrics;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;

class ResumeJobMatcherConfigurationTest {

	private final ResumeJobMatcherConfiguration configuration = new ResumeJobMatcherConfiguration();

	private final KeywordResumeJobMatcher keywordResumeJobMatcher = new KeywordResumeJobMatcher(
			new JobDescriptionRequirementParser(new SkillKeywordMatcher(new SkillDictionary())));

	private final OpenAiMetrics openAiMetrics = new OpenAiMetrics(new SimpleMeterRegistry());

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
