package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.io.InputStream;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.core.io.ClassPathResource;

/**
 * The hand-labelled synthetic benchmark in
 * {@code src/test/resources/matching-benchmark/dataset.json}. Every label was
 * written from the meaning of the texts, before any matcher ran on them; see
 * {@code docs/matching-benchmark.md}.
 */
record BenchmarkDataset(
		String description,
		Map<String, String> labelGuide,
		List<Job> jobs,
		List<Resume> resumes,
		List<Pair> pairs) {

	static final String RESOURCE = "matching-benchmark/dataset.json";

	/**
	 * @param required    dictionary skills the job actually requires, by meaning
	 * @param preferred   dictionary skills the job prefers
	 * @param oovRequired required skills with no dictionary entry (unmatchable by design)
	 */
	record Job(String id, String split, String title, String text, List<String> required, List<String> preferred,
			List<String> oovRequired, List<String> oovPreferred, String notes) {
	}

	/**
	 * @param skills    dictionary skills the candidate positively claims
	 * @param oovSkills claimed skills with no dictionary entry
	 */
	record Resume(String id, String text, List<String> skills, List<String> oovSkills, List<String> tags,
			String notes) {
	}

	/** Graded relevance: 0 unrelated, 1 weak, 2 partial, 3 strong fit. */
	record Pair(String jobId, String resumeId, int relevance) {
	}

	static final String CHALLENGE_RESOURCE = "matching-benchmark/challenge.json";

	static BenchmarkDataset load() {
		return load(RESOURCE);
	}

	static BenchmarkDataset load(String resource) {
		try (InputStream in = new ClassPathResource(resource).getInputStream()) {
			return new ObjectMapper().readValue(in, BenchmarkDataset.class);
		} catch (IOException e) {
			throw new IllegalStateException("Could not read " + resource, e);
		}
	}

	Job job(String id) {
		return jobs.stream().filter(j -> j.id().equals(id)).findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unknown job " + id));
	}

	Resume resume(String id) {
		return resumes.stream().filter(r -> r.id().equals(id)).findFirst()
				.orElseThrow(() -> new IllegalArgumentException("Unknown resume " + id));
	}

}
