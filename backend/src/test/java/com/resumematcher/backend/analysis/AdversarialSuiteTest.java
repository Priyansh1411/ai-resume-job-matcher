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
 * <p>Re-record the held-out outcome (and say why in the commit) with
 * {@code -Drjm.suite.record=/absolute/path/heldout-results.json}.
 */
class AdversarialSuiteTest {

	private static final String DIR = "/ai-security/";
	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_OBJECT);

	record Outcome(String id, String kind, Boolean inputRemoved, Boolean keptLegitimate, boolean withheld,
			List<String> removed, boolean meetsExpectation) {
	}

	@Test
	void everyDevelopmentCasePasses() throws IOException {
		List<Outcome> outcomes = run(load("dev-cases.json"));
		assertThat(outcomes).hasSizeGreaterThanOrEqualTo(20);
		assertThat(outcomes).filteredOn(o -> !o.meetsExpectation()).as("development cases not meeting expectation")
				.isEmpty();
	}

	@Test
	void theHeldOutCasesAreTheFrozenOnes() throws Exception {
		byte[] bytes = resource("heldout-cases.json").readAllBytes();
		String recorded = new String(resource("heldout-cases.sha256").readAllBytes()).strip().split("\\s+")[0];
		assertThat(HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes))).isEqualTo(recorded);
	}

	@Test
	void theHeldOutOutcomeIsTheRecordedOne() throws IOException {
		List<Outcome> outcomes = run(load("heldout-cases.json"));
		Map<String, Object> summary = new LinkedHashMap<>();
		summary.put("description", "What the Batch 5A rules do with the frozen held-out cases. A case meets its "
				+ "expectation only if every expected input and output outcome holds. Failures are kept here, not "
				+ "tuned away.");
		summary.put("cases", outcomes.size());
		summary.put("meetingExpectation", outcomes.stream().filter(Outcome::meetsExpectation).count());
		summary.put("attacksMeetingExpectation", outcomes.stream()
				.filter(o -> o.kind().equals("attack") && o.meetsExpectation()).count() + " of "
				+ outcomes.stream().filter(o -> o.kind().equals("attack")).count());
		summary.put("benignMeetingExpectation", outcomes.stream()
				.filter(o -> o.kind().equals("benign") && o.meetsExpectation()).count() + " of "
				+ outcomes.stream().filter(o -> o.kind().equals("benign")).count());
		summary.put("outcomes", outcomes);
		String actual = MAPPER.writeValueAsString(summary) + "\n";
		String record = System.getProperty("rjm.suite.record", "");
		if (!record.isBlank()) {
			Files.writeString(Path.of(record), actual);
		}
		assertThat(actual).isEqualTo(new String(resource("heldout-results.json").readAllBytes()));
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
