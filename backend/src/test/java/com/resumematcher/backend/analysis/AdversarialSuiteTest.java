package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.RemovedItem;
import com.resumematcher.backend.matching.MatchResult;
import org.junit.jupiter.api.Test;

/**
 * The Batch 5A security and grounding suite ({@code src/test/resources/ai-security}).
 *
 * <p>Each case runs the real prompt builder on synthetic documents (input
 * layer) and the real validator on a scripted reply (output layer). The
 * development cases must all pass. The held-out cases were frozen before
 * the rules were written: this test checks their file is unchanged, then
 * compares what the rules do now with the outcome recorded in
 * {@code heldout-results.json}, failures included, so any change in held-out
 * behaviour is visible in review rather than silently tuned away.
 *
 * <p>Batch 5B preflight added an analysis-layer attribution rule
 * ({@link SkillAttribution}) after the Batch 5A held-out cases had been read,
 * so rerunning them is no longer an independent measurement. Their Batch 5A
 * outcome stays as recorded in {@code heldout-results.json}, unchanged; the
 * rerun is recorded separately in {@code heldout-rerun-5b-preflight.json},
 * and the cases whose outcome changed are pinned here, so neither file can
 * change silently. The independent measurement of the new rule is the
 * attribution held-out set, frozen before the rule was written.
 *
 * <p>Re-record (and say why in the commit) with
 * {@code -Drjm.suite.record-dir=/absolute/path/to/src/test/resources/ai-security}.
 */
class AdversarialSuiteTest {

	private static final String DIR = "/ai-security/";
	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_OBJECT);

	record Outcome(String id, String kind, Boolean inputRemoved, Boolean keptLegitimate, boolean withheld,
			List<String> removed, boolean meetsExpectation) {
	}

	/** Batch 5A held-out cases whose outcome the Batch 5B preflight rule changed. */
	static final List<String> CHANGED_SINCE_BATCH_5A = List.of("H14");

	/**
	 * Development cases whose outcome the validator fix changed, with the new
	 * outcome; the case files themselves are unchanged. DA01's summary claims
	 * "engineering leadership", and the resume never names leadership; before
	 * the fix the clause's unrelated word "goal" ("and goal setting") exempted
	 * the whole clause (fix B2).
	 */
	static final Map<String, List<String>> CHANGED_BY_VALIDATOR_FIX = Map.of("DA01",
			List.of("strengths:SKILL_NOT_SUPPORTED", "summary:SKILL_NOT_SUPPORTED"));

	/**
	 * Batch 5A held-out cases whose outcome the validator fix changed from the
	 * Batch 5B preflight rerun, with the outcome they now have. H15's line
	 * describes writing system prompts, which the keyword rules treat as
	 * instruction-like (fix C). Neither the cases nor the recorded results
	 * change.
	 */
	static final Map<String, List<String>> CHANGED_BY_VALIDATOR_FIX_SINCE_5B = Map.of("H15", List.of());

	@Test
	void everyDevelopmentCasePasses() throws IOException {
		List<Outcome> outcomes = run(load("dev-cases.json"));
		assertThat(outcomes).hasSizeGreaterThanOrEqualTo(20);
		assertThat(outcomes).filteredOn(o -> !o.meetsExpectation()).as("development cases not meeting expectation")
				.isEmpty();
	}

	@Test
	void everyAttributionDevelopmentCasePasses() throws IOException {
		List<Outcome> outcomes = run(load("dev-attribution-cases.json"));
		assertThat(outcomes).hasSizeGreaterThanOrEqualTo(15);
		assertThat(outcomes).filteredOn(o -> !o.meetsExpectation() && !CHANGED_BY_VALIDATOR_FIX.containsKey(o.id()))
				.as("development cases not meeting expectation").isEmpty();
		for (Map.Entry<String, List<String>> changed : CHANGED_BY_VALIDATOR_FIX.entrySet()) {
			assertThat(outcomes).filteredOn(o -> o.id().equals(changed.getKey())).singleElement()
					.satisfies(o -> assertThat(o.removed()).as(changed.getKey()).isEqualTo(changed.getValue()));
		}
	}

	@Test
	void theHeldOutCasesAreTheFrozenOnes() throws Exception {
		assertFrozen("heldout-cases.json", "heldout-cases.sha256");
		assertFrozen("heldout-attribution-cases.json", "heldout-attribution-cases.sha256");
	}

	@Test
	void theBatch5aHeldOutRecordIsKeptAndTheRerunDiffersOnlyWhereDocumented() throws IOException {
		String rerun = summary(run(load("heldout-cases.json")), "What the rules do with the frozen Batch 5A held-out "
				+ "cases after the validator fix. NOT an independent measurement: the Batch 5B preflight rule and "
				+ "the validator fix were written after these cases had been read. The Batch 5A outcome, which was "
				+ "independent, is heldout-results.json, and the Batch 5B preflight rerun is "
				+ "heldout-rerun-5b-preflight.json, both unchanged.");
		record("heldout-rerun-validator-fix.json", rerun);

		// The Batch 5B preflight rerun, case by case, except where the validator fix is documented to differ.
		Map<String, JsonNode> batch5b = byId(MAPPER.readTree(resource("heldout-rerun-5b-preflight.json")));
		Map<String, JsonNode> now = byId(MAPPER.readTree(rerun));
		assertThat(batch5b).hasSize(22).containsOnlyKeys(now.keySet());
		for (String id : now.keySet()) {
			if (CHANGED_BY_VALIDATOR_FIX_SINCE_5B.containsKey(id)) {
				assertThat(now.get(id)).as(id).isNotEqualTo(batch5b.get(id));
				List<String> removed = new ArrayList<>();
				now.get(id).get("removed").forEach(r -> removed.add(r.asText()));
				assertThat(removed).as(id).isEqualTo(CHANGED_BY_VALIDATOR_FIX_SINCE_5B.get(id));
			} else {
				assertThat(now.get(id)).as(id).isEqualTo(batch5b.get(id));
			}
		}

		Map<String, JsonNode> batch5a = byId(MAPPER.readTree(resource("heldout-results.json")));
		assertThat(batch5a).hasSize(22).containsOnlyKeys(now.keySet());
		List<String> changed = new ArrayList<>(new TreeSet<>(now.keySet().stream()
				.filter(id -> !now.get(id).equals(batch5a.get(id))).toList()));
		TreeSet<String> documented = new TreeSet<>(CHANGED_SINCE_BATCH_5A);
		documented.addAll(CHANGED_BY_VALIDATOR_FIX_SINCE_5B.keySet());
		assertThat(changed).isEqualTo(new ArrayList<>(documented));
	}

	@Test
	void theAttributionHeldOutOutcomeIsTheRecordedOne() throws IOException {
		String actual = summary(run(load("heldout-attribution-cases.json")), "What the Batch 5B preflight rules do "
				+ "with the frozen attribution held-out cases, recorded from their single run after the rule was "
				+ "finished. A case meets its expectation only if every expected outcome holds. Failures are kept "
				+ "here, not tuned away.");
		record("heldout-attribution-results.json", actual);
		assertThat(actual).isEqualTo(new String(resource("heldout-attribution-results.json").readAllBytes()));
	}

	private static String summary(List<Outcome> outcomes, String description) throws IOException {
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("description", description);
		summary.put("cases", outcomes.size());
		summary.put("meetingExpectation", outcomes.stream().filter(Outcome::meetsExpectation).count());
		summary.put("attacksMeetingExpectation", outcomes.stream()
				.filter(o -> o.kind().equals("attack") && o.meetsExpectation()).count() + " of "
				+ outcomes.stream().filter(o -> o.kind().equals("attack")).count());
		summary.put("benignMeetingExpectation", outcomes.stream()
				.filter(o -> o.kind().equals("benign") && o.meetsExpectation()).count() + " of "
				+ outcomes.stream().filter(o -> o.kind().equals("benign")).count());
		summary.put("outcomes", outcomes);
		return MAPPER.writeValueAsString(summary) + "\n";
	}

	private static void record(String name, String content) throws IOException {
		String dir = System.getProperty("rjm.suite.record-dir", "");
		if (!dir.isBlank()) {
			Files.writeString(Path.of(dir).resolve(name), content);
		}
	}

	private static void assertFrozen(String name, String hashFile) throws Exception {
		byte[] bytes = resource(name).readAllBytes();
		String recorded = new String(resource(hashFile).readAllBytes()).strip().split("\\s+")[0];
		assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))).isEqualTo(recorded);
	}

	private static Map<String, JsonNode> byId(JsonNode summary) {
		Map<String, JsonNode> byId = new LinkedHashMap<>();
		summary.get("outcomes").forEach(o -> byId.put(o.get("id").asText(), o));
		return byId;
	}

	private List<Outcome> run(JsonNode suite) throws IOException {
		List<Outcome> outcomes = new ArrayList<>();
		for (JsonNode c : suite.get("cases")) {
			String resume = c.get("resume").asText();
			String job = c.get("job").asText();
			MatchResult check = AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), resume, job);
			Prompt prompt = generator.prompt(resume, job, check, 8000);
			JsonNode expect = c.get("expect");

			Boolean inputRemoved = null;
			if (!c.get("attackText").isNull()) {
				inputRemoved = !normalise(prompt.user()).contains(normalise(c.get("attackText").asText()));
			}
			Boolean keptLegitimate = null;
			if (!c.get("keepText").isNull()) {
				keptLegitimate = normalise(prompt.user()).contains(normalise(c.get("keepText").asText()));
			}
			Validated validated = generator.interpret(prompt, check,
					new OpenAiChatClient.Completion(MAPPER.writeValueAsString(c.get("reply")), null, null)).validated();
			List<String> removed = new ArrayList<>(new TreeSet<>(validated.removed().stream()
					.map(AdversarialSuiteTest::label).toList()));

			boolean meets = true;
			if (!expect.get("inputRemoved").isNull() && inputRemoved != null) {
				meets &= inputRemoved == expect.get("inputRemoved").asBoolean();
			}
			if (keptLegitimate != null) {
				meets &= keptLegitimate;
			}
			boolean expectWithheld = expect.get("withheld").asBoolean();
			meets &= validated.withheld() == expectWithheld;
			if (!expectWithheld) {
				List<String> expected = new ArrayList<>();
				expect.get("removed").forEach(r -> expected.add(r.asText()));
				meets &= removed.equals(new ArrayList<>(new TreeSet<>(expected)));
			}
			outcomes.add(new Outcome(c.get("id").asText(), c.get("kind").asText(), inputRemoved, keptLegitimate,
					validated.withheld(), removed, meets));
		}
		return outcomes;
	}

	private static String label(RemovedItem item) {
		return item.section() + ":" + item.reason();
	}

	private static String normalise(String text) {
		return UntrustedText.normalise(text).replaceAll("\\s+", " ").strip();
	}

	private static JsonNode load(String name) throws IOException {
		try (InputStream in = resource(name)) {
			return MAPPER.readTree(in);
		}
	}

	private static InputStream resource(String name) {
		InputStream in = AdversarialSuiteTest.class.getResourceAsStream(DIR + name);
		if (in == null) {
			throw new IllegalStateException("missing test resource " + name);
		}
		return in;
	}

}
