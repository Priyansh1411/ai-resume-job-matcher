package com.resumematcher.backend.matching;

import java.util.List;
import java.util.Set;

import com.resumematcher.backend.ai.BoundedText;
import com.resumematcher.backend.ai.PersonalDataMinimizer;

/**
 * Semantic matching: the score and the skill breakdown always come from the
 * deterministic keyword matcher. The cosine similarity of the two documents'
 * embeddings (clamped to 0-1, times 100) is added beside them as
 * {@code semanticSimilarityPercentage}. It is uncalibrated and has not been
 * evaluated on a real embedding model (see docs/matching-benchmark.md), so it
 * never replaces or adjusts the score.
 *
 * <p>Only a minimised copy of each document is sent to the provider (see
 * {@link PersonalDataMinimizer}), bounded to the client's input limit; if
 * either had to be shortened the result says so in its notice.
 */
public class EmbeddingResumeJobMatcher implements ResumeJobMatcher {

	static final String TRUNCATION_NOTICE =
			"Only the first part of a long document was used for the semantic comparison.";

	private final EmbeddingClient embeddingClient;
	private final ResumeJobMatcher keywordResumeJobMatcher;
	private final PersonalDataMinimizer minimizer;

	public EmbeddingResumeJobMatcher(EmbeddingClient embeddingClient,
			ResumeJobMatcher keywordResumeJobMatcher) {
		this(embeddingClient, keywordResumeJobMatcher, new PersonalDataMinimizer());
	}

	public EmbeddingResumeJobMatcher(EmbeddingClient embeddingClient,
			ResumeJobMatcher keywordResumeJobMatcher, PersonalDataMinimizer minimizer) {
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

		int similarityPercentage = (int) Math.round(Math.max(0, Math.min(1, similarity)) * 100);
		String notice = resume.truncated() || job.truncated() ? TRUNCATION_NOTICE : null;
		// The score stays the validated keyword score. Cosine similarity is
		// reported beside it, uncalibrated: it is not a probability, has not
		// been evaluated on real embeddings, and must not hide missing
		// requirements.
		return keywordResult.withSemanticSimilarity(similarityPercentage, notice);
	}

}
