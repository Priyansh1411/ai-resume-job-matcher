package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.fail;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/**
 * Mode A (keyword-v1) against mode B (keyword-v2) on the original benchmark
 * and the frozen challenge set. The recorded report is a regression check:
 * any change to matching shows up as a diff to review.
 */
class ModeComparisonTest {

	private static final String RECORDED = "matching-benchmark/comparison.json";
	private static final Path REPORT_DIR = Path.of("target", "matching-benchmark");

	private static ModeComparison comparison;
	private static ObjectNode report;
	private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	@BeforeAll
	static void run() {
		comparison = new ModeComparison(BenchmarkDataset.load(),
				BenchmarkDataset.load(BenchmarkDataset.CHALLENGE_RESOURCE));
		report = comparison.run();
	}

	@Test
	void productionDefaultsAreTheValuesTunedOnTheDevelopmentSplit() {
		assertThat(comparison.tune()).isEqualTo(ModeComparison.productionDefaults());
	}

	@Test
	void semanticAndHybridModesAreNotClaimed() {
		assertThat(report.at("/modes/C/status").asText()).startsWith("NOT EVALUATED");
		assertThat(report.at("/modes/D/status").asText()).startsWith("NOT EVALUATED");
	}

	@Test
	void theChallengeSetSharesNothingWithTheOriginal() {
		assertThat(report.at("/leakage/challengeTextsAlsoInOriginal").asInt()).isZero();
		assertThat(report.at("/leakage/challengeIdsAlsoInOriginal").asInt()).isZero();
	}

	@Test
	void comparisonMatchesTheRecordedReport() throws IOException {
		Files.createDirectories(REPORT_DIR);
		mapper.writeValue(REPORT_DIR.resolve("comparison.json").toFile(), report);
		JsonNode recorded;
		try (InputStream in = new ClassPathResource(RECORDED).getInputStream()) {
			recorded = mapper.readTree(in);
		}
		if (!recorded.equals(report)) {
			fail("""
					Mode comparison differs from %s.
					If the change to matching is intended, review the difference and record it:
					  cp backend/target/matching-benchmark/comparison.json backend/src/test/resources/%s
					and update docs/matching-benchmark.md.""".formatted(RECORDED, RECORDED));
		}
	}

}
