package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The descriptive 2 × 2 from synthetic arm reports: counts and the pre-registered wording only. */
class Batch5cComparisonTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();

	@TempDir
	Path reports;

	/** Writes one arm's report, with one pair outcome per pair, P1 to P6. */
	private void arm(String step, boolean complete, String model, String prompt, String... outcomes)
			throws IOException {
		ObjectNode report = MAPPER.createObjectNode().put("stepComplete", complete);
		ObjectNode result = report.putObject("result").put("model", model).put("promptVersion", prompt);
		result.putObject("labelProvenance").put("referenceLabels", Batch5cAnalysisEvaluator.AI_REFERENCE_LABELS)
				.put("humanConfirmedGroundTruth", false);
		ObjectNode proxies = result.putObject("proxies");
		ArrayNode pairs = proxies.putArray("pairs");
		int credited = 0;
		for (int i = 0; i < outcomes.length; i++) {
			int score = switch (outcomes[i]) {
				case "both" -> 2;
				case "neither" -> 0;
				default -> 1;
			};
			credited += score;
			pairs.addObject().put("pair", "P" + (i + 1)).put("outcome", outcomes[i]).put("score", score);
		}
		proxies.put("strongCases", 12).put("strongCasesWithProxyC1a", credited).put("proxyC1bCredited", 30)
				.put("proxyC1bOf", 40).put("proxyC2Credits", 0);
		Path file = reports.resolve("batch5c-" + step + "-20270105T060000Z" + (complete ? "" : "-partial") + ".json");
		Files.writeString(file, MAPPER.writeValueAsString(report));
	}

	private void fullDesign() throws IOException {
		arm("p3-arm-a", true, "gpt-6-luna", "v2", "neither", "neither", "detailed only", "neither", "neither", "both");
		arm("p3-arm-b", true, "gpt-6-luna", "v3", "both", "both", "both", "both", "both", "both");
		arm("p3-arm-c", true, "gpt-4o-mini", "v2", "both", "detailed only", "neither", "both", "terse only", "both");
		arm("p3-arm-d", true, "gpt-4o-mini", "v3", "both", "detailed only", "neither", "both", "terse only", "both");
	}

	@Test
	void theFullDesignGivesEachArmTheFourContrastsAndThePairTable() throws IOException {
		fullDesign();
		Files.writeString(reports.resolve("batch5c-progress.json"), "{}");
		Files.writeString(reports.resolve("batch5c-p2-development-20261226T130908Z.json"), "{\"stepComplete\":true}");
		String text = Batch5cComparison.report(reports);

		assertThat(text).contains("Arm A (gpt-6-luna, v2): strong cases with proxy C1a 3 of 12; proxy C1b 30 of 40; "
				+ "proxy C2 0; pairs with the detailed case only 1 of 6. Labels: "
				+ Batch5cAnalysisEvaluator.AI_REFERENCE_LABELS + ".");
		assertThat(text).contains("Pair scores (cases with proxy credit, 0 to 2) | A | B | C | D | B-A | D-C\n")
				.contains("P1 | 0 | 2 | 2 | 2 | +2 | 0\n").contains("P6 | 2 | 2 | 2 | 2 | 0 | 0\n");
		assertThat(text).contains("A against B (prompt effect on gpt-6-luna): 0 pairs higher in A, 5 higher in B, "
				+ "1 equal, of 6: a consistent difference in this run, on these synthetic cases: B scored higher");
		assertThat(text).contains("C against D (prompt effect on gpt-4o-mini): 0 pairs higher in C, 0 higher in D, "
				+ "6 equal, of 6: no consistent difference in this run, on these synthetic cases");
		assertThat(text).contains("A against C (model effect under v2): ").contains("B against D (model effect under v3): ");
		assertThat(text).contains("Automated proxies, not gates").contains("no significance test")
				.contains("Interaction: shown only by the B-A and D-C columns");
		for (String word : List.of("significant ", "proves", "caused")) {
			assertThat(text).doesNotContain(word);
		}
	}

	@Test
	void withArmsCAndDDroppedOnlyTheLunaPromptContrastIsReported() throws IOException {
		arm("p3-arm-a", true, "gpt-6-luna", "v2", "neither", "both", "both", "both", "both", "both");
		arm("p3-arm-b", true, "gpt-6-luna", "v3", "both", "both", "both", "both", "both", "both");
		String text = Batch5cComparison.report(reports);
		assertThat(text).contains("A against B (prompt effect on gpt-6-luna): 0 pairs higher in A, 1 higher in B, "
				+ "5 equal, of 6: no consistent difference in this run, on these synthetic cases");
		assertThat(text).contains("C against D (prompt effect on gpt-4o-mini): not run, arms C and D were dropped")
				.contains("B against D (model effect under v3): not run").doesNotContain("B-A").doesNotContain("Arm C");
	}

	@Test
	void anIncompleteReportIsNotUsed() throws IOException {
		fullDesign();
		arm("p3-arm-b", false, "gpt-6-luna", "v3", "neither", "neither", "neither", "neither", "neither", "neither");
		assertThat(Batch5cComparison.report(reports)).contains("P1 | 0 | 2 | 2 | 2 | +2 | 0\n");
	}

	@Test
	void itRefusesWhatItCannotCompare() throws IOException {
		arm("p3-arm-a", true, "gpt-6-luna", "v2", "both", "both", "both", "both", "both", "both");
		assertThatThrownBy(() -> Batch5cComparison.report(reports)).hasMessageContaining("arm B has no complete report");

		arm("p3-arm-b", false, "gpt-6-luna", "v3", "both", "both", "both", "both", "both", "both");
		assertThatThrownBy(() -> Batch5cComparison.report(reports)).hasMessageContaining("arm B has no complete report");

		arm("p3-arm-b", true, "gpt-6-luna", "v3", "both", "both", "both", "both", "both");
		assertThatThrownBy(() -> Batch5cComparison.report(reports)).hasMessageContaining("other pairs than arm A");

		arm("p3-arm-b", true, "gpt-6-luna", "v3", "both", "both", "both", "both", "both", "both");
		arm("p3-arm-c", true, "gpt-4o-mini", "v2", "both", "both", "both", "both", "both", "both");
		assertThatThrownBy(() -> Batch5cComparison.report(reports)).hasMessageContaining("only one has a complete report");

		Files.copy(reports.resolve("batch5c-p3-arm-c-20270105T060000Z.json"),
				reports.resolve("batch5c-p3-arm-c-20270105T070000Z.json"));
		assertThatThrownBy(() -> Batch5cComparison.report(reports))
				.hasMessageContaining("p3-arm-c has 2 complete reports");

		Files.delete(reports.resolve("batch5c-p3-arm-c-20270105T070000Z.json"));
		arm("p3-arm-d", true, "gpt-4o-mini", "v3", "both", "both", "half", "both", "both", "both");
		assertThatThrownBy(() -> Batch5cComparison.report(reports)).hasMessageContaining("unknown pair outcome half");
	}

}
