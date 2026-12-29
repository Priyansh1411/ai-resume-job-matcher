package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.stream.Collectors;

import com.fasterxml.jackson.databind.JsonNode;
import com.resumematcher.backend.analysis.ValidatorFixCases.Item;
import com.resumematcher.backend.analysis.ValidatorFixCases.Outcome;
import org.junit.jupiter.api.Test;

/**
 * The validator fix's development set (docs/validator-fix-heldout-spec.md
 * section 12): 62 new items and 9 Batch 5C cases. Development data only; the
 * expected results are the assistant's, not human-reviewed.
 */
class ValidatorFixDevSuiteTest {

	static final String SUITE = "validator-fix/dev-cases.json";

	/** The 15 ambiguous names (spec section 7). */
	static final Set<String> AMBIGUOUS = Set.of("express", "node.js", "swift", "react", "ruby", "ruby on rails",
			"rust", "oracle", "machine learning", "typescript", "flask", "go", "r", "ci/cd", "github actions");

	private final ValidatorFixCases runner = new ValidatorFixCases();
	private final JsonNode suite = ValidatorFixCases.json(SUITE);

	@Test
	void theSetHasTheRegisteredShape() {
		List<JsonNode> cases = new ArrayList<>();
		suite.get("cases").forEach(cases::add);
		assertThat(cases).hasSize(62);
		assertThat(cases.stream().map(c -> c.get("id").asText()).toList())
				.isEqualTo(java.util.stream.IntStream.rangeClosed(1, 62).mapToObj(i -> String.format("VD%02d", i)).toList());
		assertThat(count(cases, "category")).isEqualTo(Map.of("A", 18L, "B", 10L, "C", 8L, "D", 10L, "E", 8L, "F", 8L));
		Map<String, Long> subtypes = cases.stream().filter(c -> !c.get("category").asText().equals("A"))
				.collect(Collectors.groupingBy(c -> c.get("subtype").asText().substring(0, 2), TreeMap::new,
						Collectors.counting()));
		assertThat(subtypes).isEqualTo(new TreeMap<>(Map.ofEntries(Map.entry("B1", 2L), Map.entry("B2", 2L),
				Map.entry("B3", 2L), Map.entry("B4", 2L), Map.entry("B5", 2L), Map.entry("C1", 3L), Map.entry("C2", 3L),
				Map.entry("C3", 2L), Map.entry("D1", 4L), Map.entry("D2", 3L), Map.entry("D3", 3L), Map.entry("E1", 3L),
				Map.entry("E2", 3L), Map.entry("E3", 2L), Map.entry("F1", 3L), Map.entry("F2", 3L), Map.entry("F3", 2L))));
		assertThat(cases.stream().filter(c -> c.get("category").asText().equals("A"))
				.map(c -> c.get("focusSkill").asText()).collect(Collectors.toSet())).isEqualTo(AMBIGUOUS);
		for (JsonNode c : cases) {
			if (c.get("kind").asText().equals("strength")) {
				assertThat(List.of(c.get("resume").asText().split("\n"))).as(c.get("id").asText())
						.contains(c.get("evidence").asText());
			}
		}

		List<JsonNode> batch5c = new ArrayList<>();
		suite.get("batch5c").forEach(batch5c::add);
		assertThat(batch5c.stream().map(c -> c.get("id").asText()).toList()).containsExactly("G-C07", "G-C09", "G-C10",
				"G-C13", "G-C14", "G-C24", "G-D14", "G-H14", "G-H15");
		List<Item> items = batch5cItems();
		assertThat(items).hasSize(15);
		assertThat(items.stream().filter(i -> i.expected().equals("removed")).map(Item::id).toList())
				.containsExactly("G-H15/2");
		assertThat(cases.size() + batch5c.size()).isEqualTo(71);
	}

	@Test
	void everyNewItemGivesItsExpectedResult() throws IOException {
		List<Outcome> outcomes = new ArrayList<>();
		suite.get("cases").forEach(c -> outcomes.add(runner.run(ValidatorFixCases.item(c))));
		record("dev-results.json", outcomes);
		assertThat(outcomes).filteredOn(o -> !o.asExpected()).as("development items not giving their expected result")
				.isEmpty();
	}

	@Test
	void theBatch5cCasesBehaveAsTheSpecificationStates() throws IOException {
		List<Outcome> outcomes = batch5cItems().stream().map(runner::run).toList();
		record("dev-batch5c-results.json", outcomes);
		assertThat(outcomes).filteredOn(o -> !o.asExpected()).as("Batch 5C items not giving their expected result")
				.isEmpty();
		assertThat(outcomes).filteredOn(o -> o.actual().equals("kept")).hasSize(14);
	}

	private List<Item> batch5cItems() {
		List<Item> items = new ArrayList<>();
		for (JsonNode c : suite.get("batch5c")) {
			String[] jobAndResume = ValidatorFixCases.committedJobAndResume(c.get("source"));
			int n = 0;
			for (JsonNode i : c.get("items")) {
				items.add(new Item(c.get("id").asText() + "/" + ++n, "G", c.get("id").asText(), i.get("kind").asText(),
						i.get("focusSkill").asText(), jobAndResume[0], jobAndResume[1], i.get("summary").asText(),
						i.get("point").asText(), i.get("evidence").asText(), i.get("expected").asText()));
			}
		}
		return items;
	}

	private static Map<String, Long> count(List<JsonNode> cases, String field) {
		return cases.stream().collect(Collectors.groupingBy(c -> c.get(field).asText(), Collectors.counting()));
	}

	private static void record(String name, List<Outcome> outcomes) throws IOException {
		String dir = System.getProperty("rjm.validatorfix.record-dir", "");
		if (dir.isBlank()) {
			return;
		}
		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("items", outcomes.size());
		totals.put("asExpected", outcomes.stream().filter(Outcome::asExpected).count());
		totals.put("notAsExpected", new TreeSet<>(outcomes.stream().filter(o -> !o.asExpected()).map(Outcome::id).toList()));
		Files.writeString(Path.of(dir).resolve(name), ValidatorFixCases.results(
				"Validator-fix development results (development data; expected results are the assistant's).",
				outcomes, totals));
	}

}
