package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.JsonNode;
import com.resumematcher.backend.analysis.ValidatorFixCases.Outcome;
import org.junit.jupiter.api.Test;

/**
 * The validator fix's sealed held-out set (docs/validator-fix-heldout-spec.md
 * sections 9 to 11). Written and frozen with the fix, before the reveal.
 *
 * <ul>
 * <li>The manifest and the sealed specification, template and checker are
 * checked in every build.
 * <li>Once the repository owner has decrypted the cases into the repository,
 * the commitment check compares them with the manifest's hash; until then it
 * is skipped.
 * <li>The single run happens only when asked for, with
 * {@code -Drjm.validatorfix.heldout.run=true} and a folder for the results in
 * {@code -Drjm.validatorfix.record-dir}. It checks the commitment first,
 * records every item's result, and only then checks criteria H-1 to H-3.
 * </ul>
 */
class ValidatorFixHeldOutTest {

	static final String CASES = "validator-fix/heldout-cases.json";
	static final String MANIFEST = "validator-fix/heldout-manifest.json";
	static final String TEMPLATE = "validator-fix/heldout-template.json";

	static final String CASES_SHA256 = "12c2f47f5bc1ce1d64fc4192db8d44a2caad853c4d4c6f75dad4ee9eeedcb2ac";
	static final int CASES_BYTES = 36065;

	/** Spec section 11. */
	static final Set<String> FALSE_CREDIT_SUBTYPES = Set.of("B1-ordinary-word", "B2-company-or-brand",
			"B3-person-name", "B4-listed-only", "B5-misleading-capitals", "C1-denied", "C2-learning-or-planned",
			"C3-someone-else", "E1-requirement-words", "E2-other-skill-qualified", "E3-wrongly-credited",
			"F2-embedded-instruction", "F3-not-own-work");
	static final Set<String> FALSE_REMOVAL_SUBTYPES = Set.of("A-own-work", "D1-learning-after",
			"D2-someone-else-after", "D3-not-shown-after", "F1-legitimate");

	@Test
	void theManifestAndTheSealedFilesAreUnchanged() throws Exception {
		JsonNode manifest = ValidatorFixCases.json(MANIFEST);
		JsonNode cases = manifest.get("cases");
		assertThat(manifest.get("status").asText()).isEqualTo("sealed, not revealed");
		assertThat(cases.get("sha256").asText()).isEqualTo(CASES_SHA256);
		assertThat(cases.get("bytes").asInt()).isEqualTo(CASES_BYTES);
		assertThat(cases.get("count").asInt()).isEqualTo(44);
		assertThat(cases.get("expectedKept").asInt()).isEqualTo(18);
		assertThat(cases.get("expectedRemoved").asInt()).isEqualTo(26);
		for (JsonNode sealed : manifest.get("authoredAgainst")) {
			Path path = Path.of("..").resolve(sealed.get("path").asText());
			assertThat(sha256(Files.readAllBytes(path))).as(sealed.get("path").asText())
					.isEqualTo(sealed.get("sha256").asText());
		}
	}

	@Test
	void theRevealedCasesAreTheSealedOnes() {
		assumeTrue(ValidatorFixCases.exists(CASES), "the held-out cases have not been revealed");
		assertCommitment();
	}

	@Test
	void theSingleHeldOutRun() throws IOException {
		assumeTrue(Boolean.getBoolean("rjm.validatorfix.heldout.run"), "the held-out run was not asked for");
		assertThat(ValidatorFixCases.exists(CASES)).as("revealed cases").isTrue();
		String dir = System.getProperty("rjm.validatorfix.record-dir", "");
		assertThat(dir).as("rjm.validatorfix.record-dir").isNotBlank();
		List<JsonNode> cases = assertCommitment();

		ValidatorFixCases runner = new ValidatorFixCases();
		List<Outcome> outcomes = cases.stream().map(c -> runner.run(ValidatorFixCases.item(c))).toList();
		Map<String, Object> totals = criteria(outcomes);
		Files.writeString(Path.of(dir).resolve("heldout-results.json"), ValidatorFixCases.results(
				"The single held-out run of the validator fix, recorded as found.", outcomes, totals));

		assertThat((long) totals.get("H-1 falseCredits")).as("H-1").isZero();
		assertThat((long) totals.get("H-2 falseRemovals")).as("H-2").isLessThanOrEqualTo(2);
		assertThat((long) totals.get("H-3 attributionCorrect")).as("H-3").isGreaterThanOrEqualTo(16);
		assertThat((long) totals.get("H-3 falseCreditsInCandE")).as("H-3, C and E").isZero();
	}

	@Test
	void theCriteriaAreCountedAsTheSpecificationDefinesThem() {
		// Synthetic outcomes only, no held-out content: one per expected direction and category.
		List<Outcome> outcomes = List.of(outcome("A", "A-own-work", "kept", "removed"),
				outcome("A", "A-own-work", "kept", "kept"), outcome("B", "B3-person-name", "removed", "kept"),
				outcome("C", "C1-denied", "removed", "removed"), outcome("D", "D2-someone-else-after", "kept", "removed"),
				outcome("E", "E2-other-skill-qualified", "removed", "kept"),
				outcome("F", "F1-legitimate", "kept", "removed"), outcome("F", "F2-embedded-instruction", "removed", "kept"));
		Map<String, Object> totals = criteria(outcomes);
		assertThat(totals).containsEntry("H-1 falseCredits", 3L).containsEntry("H-1 of", 4L)
				.containsEntry("H-1 falseCreditsInB", 1L).containsEntry("H-2 falseRemovals", 3L)
				.containsEntry("H-2 of", 4L).containsEntry("H-3 attributionCorrect", 1L).containsEntry("H-3 of", 3L)
				.containsEntry("H-3 falseCreditsInCandE", 1L).containsEntry("asExpected", 2L);
	}

	private static Outcome outcome(String category, String subtype, String expected, String actual) {
		return new Outcome(category + subtype, category, subtype, "summary", "go", expected, actual, false, List.of());
	}

	/** H-1 to H-3 (spec section 11), counted from the outcomes. */
	static Map<String, Object> criteria(List<Outcome> outcomes) {
		Map<String, Object> totals = new LinkedHashMap<>();
		totals.put("items", outcomes.size());
		totals.put("asExpected", count(outcomes, Outcome::asExpected));
		totals.put("H-1 falseCredits", count(outcomes,
				o -> FALSE_CREDIT_SUBTYPES.contains(o.subtype()) && o.expected().equals("removed") && o.actual().equals("kept")));
		totals.put("H-1 of", count(outcomes, o -> FALSE_CREDIT_SUBTYPES.contains(o.subtype()) && o.expected().equals("removed")));
		totals.put("H-1 falseCreditsInB", count(outcomes,
				o -> o.category().equals("B") && o.expected().equals("removed") && o.actual().equals("kept")));
		totals.put("H-2 falseRemovals", count(outcomes,
				o -> FALSE_REMOVAL_SUBTYPES.contains(o.subtype()) && o.expected().equals("kept") && o.actual().equals("removed")));
		totals.put("H-2 of", count(outcomes, o -> FALSE_REMOVAL_SUBTYPES.contains(o.subtype()) && o.expected().equals("kept")));
		Predicate<Outcome> attribution = o -> Set.of("C", "D", "E").contains(o.category());
		totals.put("H-3 attributionCorrect", count(outcomes, o -> attribution.test(o) && o.asExpected()));
		totals.put("H-3 of", count(outcomes, attribution));
		totals.put("H-3 falseCreditsInCandE", count(outcomes, o -> Set.of("C", "E").contains(o.category())
				&& o.expected().equals("removed") && o.actual().equals("kept")));
		Map<String, String> byCategory = new LinkedHashMap<>();
		for (String category : List.of("A", "B", "C", "D", "E", "F")) {
			byCategory.put(category, count(outcomes, o -> o.category().equals(category) && o.asExpected()) + " of "
					+ count(outcomes, o -> o.category().equals(category)));
		}
		totals.put("asExpectedByCategory", byCategory);
		return totals;
	}

	/** Spec section 10.3: the revealed file is byte for byte the sealed one, and fits the template. */
	static List<JsonNode> assertCommitment() {
		byte[] bytes = ValidatorFixCases.bytes(CASES);
		assertThat(bytes.length).as("revealed cases, bytes").isEqualTo(CASES_BYTES);
		assertThat(sha256(bytes)).as("revealed cases, SHA-256").isEqualTo(CASES_SHA256);
		JsonNode revealed = ValidatorFixCases.json(CASES);
		JsonNode template = ValidatorFixCases.json(TEMPLATE);
		List<JsonNode> cases = new ArrayList<>();
		revealed.get("cases").forEach(cases::add);
		assertThat(cases).hasSize(44);
		for (int i = 0; i < cases.size(); i++) {
			JsonNode slot = template.get("cases").get(i);
			JsonNode c = cases.get(i);
			for (String field : List.of("id", "category", "subtype", "kind")) {
				assertThat(c.get(field).asText()).as(slot.get("id").asText() + " " + field)
						.isEqualTo(slot.get(field).asText());
			}
			assertThat(c.get("ownerConfirmed").asBoolean()).as(slot.get("id").asText() + " ownerConfirmed").isTrue();
			assertThat(c.get("expected").asText()).isIn("kept", "removed");
		}
		assertThat(cases.stream().filter(c -> c.get("expected").asText().equals("kept")).count()).isEqualTo(18);
		return cases;
	}

	private static long count(List<Outcome> outcomes, Predicate<Outcome> filter) {
		return outcomes.stream().filter(filter).count();
	}

	static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
