package com.resumematcher.backend.matching;

import com.resumematcher.backend.observability.OpenAiMetrics;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

@Configuration
public class ResumeJobMatcherConfiguration {

	@Bean
	public ResumeJobMatcher resumeJobMatcher(
			@Value("${matching.semantic.enabled:false}") boolean semanticMatchingEnabled,
			ConfiguredKeywordMatcher keywordMatcher,
			EmbeddingClient embeddingClient,
			OpenAiMetrics openAiMetrics) {

		if (!semanticMatchingEnabled) {
			return keywordMatcher;
		}

		EmbeddingResumeJobMatcher embeddingResumeJobMatcher =
				new EmbeddingResumeJobMatcher(embeddingClient, keywordMatcher);

		return new ConsentAwareResumeJobMatcher(
				new FallbackResumeJobMatcher(embeddingResumeJobMatcher, keywordMatcher, openAiMetrics),
				keywordMatcher);
	}

}
