package com.resumematcher.backend.matching;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.ai.BoundedText;
import com.resumematcher.backend.ai.PersonalDataMinimizer;

/**
 * Semantic matching: the skill breakdown always comes from the deterministic
 * keyword matcher, and only the percentage is replaced by the cosine
 * similarity of the two documents' embeddings (clamped to 0-1, times 100;
 * uncalibrated - see docs/matching-benchmark.md).
 *
 * <p>Only a minimised copy of each document is sent to the provider (see
 * {@link PersonalDataMinimizer}), bounded to the client's input limit; if
 * either had to be shortened the result says so in its notice.
 */
public class EmbeddingResumeJobMatcher implements ResumeJobMatcher {

	static final String TRUNCATION_NOTICE =
			"Only the first part of a long document was used for the semantic comparison.";

	private final EmbeddingClient embeddingClient;
	private final KeywordResumeJobMatcher keywordResumeJobMatcher;
	private final PersonalDataMinimizer minimizer;

	public EmbeddingResumeJobMatcher(EmbeddingClient embeddingClient,
			KeywordResumeJobMatcher keywordResumeJobMatcher) {
		this(embeddingClient, keywordResumeJobMatcher, new PersonalDataMinimizer());
	}

	public EmbeddingResumeJobMatcher(EmbeddingClient embeddingClient,
			KeywordResumeJobMatcher keywordResumeJobMatcher, PersonalDataMinimizer minimizer) {
		this.embeddingClient = embeddingClient;
		this.keywordResumeJobMatcher = keywordResumeJobMatcher;
		this.minimizer = minimizer;
	}

	@Override
	public MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText) {
		MatchResult keywordResult = keywordResumeJobMatcher.match(resumeSkills, resumeText, jobDescriptionText);

		long limit = embeddingClient.maxInputTokens();
		BoundedText resume = BoundedText.of(minimizer.minimize(resumeText).text(), limit);
		BoundedText job = BoundedText.of(minimizer.minimize(jobDescriptionText).text(), limit);

		double similarity;
		try {
			List<float[]> embeddings = embeddingClient.embed(List.of(resume.text(), job.text()));
			similarity = CosineSimilarity.compute(embeddings.get(0), embeddings.get(1));
		} catch (IllegalArgumentException e) {
			// The provider returned embeddings of mismatched dimensionality -
			// treat this the same as any other expected provider failure.
			throw new EmbeddingException("Embedding vectors were not comparable", e);
		}
		if (!Double.isFinite(similarity)) {
			throw new EmbeddingException("Embedding similarity was not a finite number");
		}

		int matchScorePercentage = (int) Math.round(Math.max(0, Math.min(1, similarity)) * 100);
		String notice = resume.truncated() || job.truncated() ? TRUNCATION_NOTICE : null;
		return new MatchResult(
				matchScorePercentage,
				keywordResult.matchedSkills(),
				keywordResult.missingSkills(),
				keywordResult.matchedRequiredSkills(),
				keywordResult.missingRequiredSkills(),
				keywordResult.matchedPreferredSkills(),
				keywordResult.missingPreferredSkills(),
				MatchingMode.SEMANTIC,
				notice);
	}

}
