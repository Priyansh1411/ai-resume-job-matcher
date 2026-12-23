package com.resumematcher.backend.matching.benchmark;

import java.util.Set;

import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;

/** One way of extracting skills and scoring a pair, evaluated by {@link MatchingBenchmark}. */
interface BenchmarkPipeline {

	record JobSkills(Set<String> required, Set<String> preferred) {
	}

	/** Canonical skills the pipeline can recognise. */
	Set<String> vocabulary();

	/** Skills the pipeline credits the resume with. */
	Set<String> resumeSkills(String resumeText);

	JobSkills jobSkills(String jobDescriptionText);

	/** The 0-100 score the pipeline gives the pair. */
	int score(Job job, Resume resume);

	/**
	 * The same scoring formula fed the labelled skills of both sides instead of
	 * the extracted ones: separates extraction errors from the formula's limits.
	 */
	int labelledScore(Job job, Resume resume);

}
