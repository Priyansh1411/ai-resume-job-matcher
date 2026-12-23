package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.dto.JobDescriptionText;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Pair;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * The matching benchmark (docs/matching-benchmark.md). Checks that the
 * dataset is well formed, that scores are bounded and deterministic, and that
 * the keyword matcher's metrics are exactly the recorded baseline - so any
 * change to matching shows up here as a metrics diff to review and, if
 * intended, record. Writes the full report to target/matching-benchmark/.
 */
class MatchingBenchmarkTest {

	private static final String BASELINE = "matching-benchmark/baseline.json";
	private static final Path REPORT_DIR = Path.of("target", "matching-benchmark");

	private static BenchmarkDataset dataset;
	private static MatchingBenchmark benchmark;
	private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	@BeforeAll
	static void load() {
		dataset = BenchmarkDataset.load();
		benchmark = new MatchingBenchmark(dataset);
	}

	@Test
	void datasetIsWellFormed() {
		Set<String> jobIds = new HashSet<>();
		dataset.jobs().forEach(j -> assertThat(jobIds.add(j.id())).as("duplicate job %s", j.id()).isTrue());
		Set<String> resumeIds = new HashSet<>();
		dataset.resumes().forEach(r -> assertThat(resumeIds.add(r.id())).as("duplicate resume %s", r.id()).isTrue());
		Set<String> pairKeys = new HashSet<>();
		for (Pair pair : dataset.pairs()) {
			assertThat(jobIds).contains(pair.jobId());
			assertThat(resumeIds).contains(pair.resumeId());
			assertThat(pair.relevance()).isBetween(0, 3);
			assertThat(pairKeys.add(pair.jobId() + "/" + pair.resumeId())).as("duplicate pair").isTrue();
		}
		assertThat(dataset.pairs()).hasSizeBetween(60, 100);

		Set<String> vocabulary = benchmark.vocabulary();
		for (Job job : dataset.jobs()) {
			assertThat(job.split()).isIn("dev", "heldout");
			assertThat(job.required()).as("job %s", job.id()).isSubsetOf(vocabulary);
			assertThat(job.preferred()).as("job %s", job.id()).isSubsetOf(vocabulary);
			assertThat(job.oovRequired()).filteredOn(vocabulary::contains).isEmpty();
			assertThat(job.oovPreferred()).filteredOn(vocabulary::contains).isEmpty();
			assertThat(job.required()).filteredOn(job.preferred()::contains).isEmpty();
			// Every job is a valid API input and has at least one strong and one unrelated candidate.
			assertThat(job.text().strip().length())
					.isBetween(JobDescriptionText.MIN_CHARACTERS, JobDescriptionText.MAX_CHARACTERS);
			List<Integer> grades = dataset.pairs().stream().filter(p -> p.jobId().equals(job.id()))
					.map(Pair::relevance).toList();
			assertThat(grades).as("job %s", job.id()).contains(3, 0);
		}
		for (Resume resume : dataset.resumes()) {
			assertThat(resume.skills()).as("resume %s", resume.id()).isSubsetOf(vocabulary);
			assertThat(resume.oovSkills()).filteredOn(vocabulary::contains).isEmpty();
		}
		assertThat(dataset.jobs().stream().filter(j -> j.split().equals("heldout")).count()).isPositive();
	}

	@Test
	void everyScoreIsBoundedAndDeterministic() {
		for (Pair pair : dataset.pairs()) {
			Job job = dataset.job(pair.jobId());
			Resume resume = dataset.resume(pair.resumeId());
			int first = benchmark.keywordScore(job, resume);
			assertThat(first).isBetween(0, 100);
			assertThat(benchmark.keywordScore(job, resume)).isEqualTo(first);
			assertThat(benchmark.labelledSkillsScore(job, resume)).isBetween(0, 100);
		}
		assertThat(new MatchingBenchmark(dataset).run()).isEqualTo(benchmark.run());
	}

	@Test
	void keywordMatcherMetricsMatchTheRecordedBaseline() throws IOException {
		ObjectNode report = benchmark.run();
		Files.createDirectories(REPORT_DIR);
		mapper.writeValue(REPORT_DIR.resolve("report.json").toFile(), report);

		JsonNode baseline;
		try (InputStream in = new ClassPathResource(BASELINE).getInputStream()) {
			baseline = mapper.readTree(in);
		}
		if (!baseline.equals(report)) {
			fail("""
					Matching benchmark results differ from %s.
					If the change to matching is intended, review the difference and record it:
					  cp backend/target/matching-benchmark/report.json backend/src/test/resources/%s
					and update docs/matching-benchmark.md.""".formatted(BASELINE, BASELINE));
		}
	}

}
