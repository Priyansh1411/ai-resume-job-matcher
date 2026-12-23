package com.resumematcher.backend.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class EmbeddingResumeJobMatcherTest {

	@Mock
	private EmbeddingClient embeddingClient;

	private final KeywordResumeJobMatcher keywordResumeJobMatcher = new KeywordResumeJobMatcher(
			new JobDescriptionRequirementParser(new SkillKeywordMatcher(new SkillDictionary())));

	@org.junit.jupiter.api.BeforeEach
	void stubInputLimit() {
		org.mockito.Mockito.lenient().when(embeddingClient.maxInputTokens()).thenReturn(4000L);
	}

	@Test
	void reportsCosineSimilarityBesideTheUnchangedKeywordScore() {
		when(embeddingClient.embed(List.of("resume narrative", "job description text")))
				.thenReturn(List.of(new float[] { 1f, 0f }, new float[] { 1f, 0f }));

		EmbeddingResumeJobMatcher matcher = new EmbeddingResumeJobMatcher(embeddingClient, keywordResumeJobMatcher);

		MatchResult result = matcher.match(Set.of("java"), "resume narrative", "job description text");

		// Identical vectors => cosine similarity 1.0 => 100%, reported separately.
		assertThat(result.semanticSimilarityPercentage()).isEqualTo(100);
		assertThat(result.mode()).isEqualTo(MatchingMode.SEMANTIC);
		assertThat(result.matchScorePercentage())
				.isEqualTo(keywordResumeJobMatcher.match(Set.of("java"), "resume narrative", "job description text")
						.matchScorePercentage());
	}

	@Test
	void reportsLowerSimilarityWhenEmbeddingsAreDissimilar() {
		when(embeddingClient.embed(List.of("resume narrative", "job description text")))
				.thenReturn(List.of(new float[] { 1f, 0f }, new float[] { 0f, 1f }));

		EmbeddingResumeJobMatcher matcher = new EmbeddingResumeJobMatcher(embeddingClient, keywordResumeJobMatcher);

		MatchResult result = matcher.match(Set.of("java"), "resume narrative", "job description text");

		// Orthogonal vectors => cosine similarity 0.0 => 0%.
		assertThat(result.semanticSimilarityPercentage()).isZero();
	}

	@Test
	void similarityNeverChangesTheKeywordScoreOrBreakdown() {
		when(embeddingClient.embed(List.of("resume narrative", "job description text needs Java and Docker skills")))
				.thenReturn(List.of(new float[] { 1f, 0f }, new float[] { 0f, 1f }));

		EmbeddingResumeJobMatcher embeddingMatcher =
				new EmbeddingResumeJobMatcher(embeddingClient, keywordResumeJobMatcher);

		Set<String> resumeSkills = Set.of("java");
		String jobDescriptionText = "job description text needs Java and Docker skills";

		MatchResult embeddingResult = embeddingMatcher.match(resumeSkills, "resume narrative", jobDescriptionText);
		MatchResult keywordResult =
				keywordResumeJobMatcher.match(resumeSkills, "resume narrative", jobDescriptionText);

		// Score and breakdown must be identical to the pure keyword matcher's:
		// a low (or high) similarity must not hide or invent requirements.
		assertThat(embeddingResult.matchedSkills()).isEqualTo(keywordResult.matchedSkills());
		assertThat(embeddingResult.missingSkills()).isEqualTo(keywordResult.missingSkills());
		assertThat(embeddingResult.matchedRequiredSkills()).isEqualTo(keywordResult.matchedRequiredSkills());
		assertThat(embeddingResult.missingRequiredSkills()).isEqualTo(keywordResult.missingRequiredSkills());
		assertThat(embeddingResult.matchedPreferredSkills()).isEqualTo(keywordResult.matchedPreferredSkills());
		assertThat(embeddingResult.missingPreferredSkills()).isEqualTo(keywordResult.missingPreferredSkills());
		assertThat(embeddingResult.matchScorePercentage()).isEqualTo(keywordResult.matchScorePercentage());
		assertThat(embeddingResult.requirements()).isEqualTo(keywordResult.requirements());
		assertThat(embeddingResult.semanticSimilarityPercentage()).isZero();
		assertThat(keywordResult.semanticSimilarityPercentage()).isNull();
	}

	@Test
	void propagatesEmbeddingExceptionWhenTheClientFails() {
		when(embeddingClient.embed(List.of("resume narrative", "job description text")))
				.thenThrow(new EmbeddingException("provider unreachable"));

		EmbeddingResumeJobMatcher matcher = new EmbeddingResumeJobMatcher(embeddingClient, keywordResumeJobMatcher);

		assertThatThrownBy(() -> matcher.match(Set.of("java"), "resume narrative", "job description text"))
				.isInstanceOf(EmbeddingException.class);
	}

}
