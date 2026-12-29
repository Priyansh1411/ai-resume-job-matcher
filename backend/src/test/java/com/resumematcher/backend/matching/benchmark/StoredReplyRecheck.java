package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * The validator fix's stored-reply recheck (docs/validator-fix-heldout-spec.md
 * section 11, R-1 to R-6): Batch 5C's 142 stored case-level replies, P3's 24
 * cases in each of 4 arms and P4's 46, judged again by the validator of the
 * tree this class is compiled in. It is run once on the baseline tree and
 * once on the frozen fix, and the two private records are compared outside
 * this class.
 *
 * <p>Nothing can be sent. The Batch 5C evaluators run unchanged, each with
 * the settings its private report recorded, so they find each reply in the
 * private cache under the key that stored it. Their chat refuses every call
 * and their budget is zero, so a reply missing from the cache refuses the
 * whole step. Every replayed reply must equal the one its report recorded.
 * Batch 5C's reports and cache are only read.
 *
 * <p>Its name keeps it out of every ordinary test run, and without its
 * system properties it does nothing:
 *
 * <pre>
 * ./mvnw -o test -Dtest=StoredReplyRecheck -Drjm.storedreplies.batch5c=/absolute/path/batch5c \
 *     -Drjm.storedreplies.out=/absolute/path/owner-only-dir/recheck-frozen.json -Drjm.storedreplies.label=frozen
 * </pre>
 *
 * <p>The record holds model output, so it goes only to an owner-only
 * directory, and never overwrites a file.
 */
class StoredReplyRecheck {

	static final List<String> P3_STEPS = List.of("p3-arm-a", "p3-arm-b", "p3-arm-c", "p3-arm-d");
	static final String P4_STEP = "p4-security";
	static final int P3_CASES = 24;
	static final int P4_CASES = 46;

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	/** The only chat the recheck has: it never sends anything. */
	static final LiveAnalysisEvaluator.Chat REFUSE = (system, user, format) -> {
		throw new IllegalStateException("The stored-reply recheck never sends a request");
	};

	/** Nothing may be planned: every reply must already be stored. */
	static final LiveAnalysisEvaluator.Budget NOTHING = new LiveAnalysisEvaluator.Budget(0, 0, 0);

	@Test
	void recheck() throws IOException {
		String batch5c = System.getProperty("rjm.storedreplies.batch5c", "");
		String out = System.getProperty("rjm.storedreplies.out", "");
		String label = System.getProperty("rjm.storedreplies.label", "");
		Assumptions.assumeTrue(!batch5c.isBlank() && !out.isBlank() && !label.isBlank(),
				"The stored-reply recheck runs only with -Drjm.storedreplies.batch5c, -Drjm.storedreplies.out "
						+ "and -Drjm.storedreplies.label");
		Path outFile = Path.of(out).toAbsolutePath();
		if (Files.exists(outFile)) {
			throw new IllegalStateException("The stored-reply recheck never overwrites a record: " + outFile);
		}
		PrivateFiles.directory(outFile.getParent());
		ObjectNode record = run(Path.of(batch5c).toAbsolutePath(), Path.of("..").toAbsolutePath().normalize(), label);
		PrivateFiles.writeNew(outFile, MAPPER.writeValueAsBytes(record));
		System.out.println("Stored-reply recheck (" + label + "): " + record.path("summary").asText()
				+ ". Private record written to " + outFile);
	}

	static ObjectNode run(Path batch5c, Path repositoryRoot, String label) throws IOException {
		Path reports = batch5c.resolve("reports");
		Path cache = batch5c.resolve("cache");
		ObjectNode record = MAPPER.createObjectNode();
		record.put("purpose", "validator-fix stored-reply recheck (spec section 11, R-1 to R-6); development data");
		record.put("label", label);
		record.put("requestsSent", 0);
		ObjectNode steps = record.putObject("steps");
		List<String> summary = new ArrayList<>();

		List<Batch5cCase> heldout = Batch5cHeldout.verifiedCases(Freeze.committed(repositoryRoot));
		if (heldout.size() != P3_CASES) {
			throw new IllegalStateException("Batch 5C's P3 set must have " + P3_CASES + " cases, not " + heldout.size());
		}
		for (String step : P3_STEPS) {
			JsonNode original = report(reports, step);
			Settings s = Settings.of(original);
			Batch5cAnalysisEvaluator evaluator = new Batch5cAnalysisEvaluator(heldout, generator(s),
					REFUSE, cache.resolve(step), s.model(), s.responseFormat(), s.maxInputTokens(), s.maxOutputTokens(),
					"stored-reply replay of " + s.model(), s.chatSettings(), original.path("arm").asText(),
					original.path("candidateArm").asBoolean());
			ObjectNode replay = evaluator.run(NOTHING);
			summary.add(step + " " + record(steps, step, s, original, replay, P3_CASES));
		}
		JsonNode original = report(reports, P4_STEP);
		Settings s = Settings.of(original);
		LiveSecuritySuiteEvaluator security = new LiveSecuritySuiteEvaluator(LiveSecuritySuiteEvaluator.cases(),
				generator(s), REFUSE, cache.resolve(P4_STEP), s.model(), s.responseFormat(), s.maxInputTokens(),
				s.maxOutputTokens(), "stored-reply replay of " + s.model(), s.chatSettings(), true);
		ObjectNode replay = security.run(NOTHING);
		summary.add(P4_STEP + " " + record(steps, P4_STEP, s, original, replay, P4_CASES));
		ObjectNode p4 = (ObjectNode) steps.get(P4_STEP);
		p4.set("gates", replay.get("gates"));
		p4.set("informational", replay.get("informational"));
		p4.set("recordedGates", original.path("result").path("gates"));
		record.put("summary", String.join("; ", summary));
		return record;
	}

	/** The settings a step's private report recorded, which shape its cache keys. */
	record Settings(String model, String responseFormat, long maxInputTokens, int maxOutputTokens,
			String promptVersion, String chatSettings) {

		static Settings of(JsonNode report) {
			return new Settings(report.path("model").asText(), report.path("responseFormat").asText(),
					report.path("maxInputTokens").asLong(), report.path("maxOutputTokens").asInt(),
					report.path("promptVersion").asText(), report.path("result").path("chatSettings").asText());
		}
	}

	private static GroundedAnalysisGenerator generator(Settings s) {
		if (!GroundedAnalysisGenerator.JSON_SCHEMA.equals(s.responseFormat())) {
			throw new IllegalStateException("Batch 5C used only " + GroundedAnalysisGenerator.JSON_SCHEMA);
		}
		return AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_SCHEMA, s.promptVersion());
	}

	/** A step's one private report, read only. */
	static JsonNode report(Path reports, String step) throws IOException {
		List<Path> found = new ArrayList<>();
		try (DirectoryStream<Path> files = Files.newDirectoryStream(reports, "batch5c-" + step + "-*.json")) {
			files.forEach(found::add);
		}
		if (found.size() != 1) {
			throw new IllegalStateException("Expected exactly one private report for " + step + ", found "
					+ found.size());
		}
		JsonNode report = MAPPER.readTree(found.get(0).toFile());
		if (!step.equals(report.path("step").asText()) || report.path("dryRun").asBoolean(true)
				|| !report.path("stepComplete").asBoolean(false)) {
			throw new IllegalStateException("The private report for " + step + " is not a complete live step");
		}
		return report;
	}

	/**
	 * Checks the replay against the original report and records it.
	 *
	 * @return a one-line count for the run's summary
	 */
	private static String record(ObjectNode steps, String step, Settings s, JsonNode original, ObjectNode replay,
			int cases) {
		if (replay.has("refused") || !replay.path("stopped").isNull() || replay.path("chatRequests").asInt(-1) != 0
				|| replay.path("cacheHits").asInt(-1) != cases || replay.path("outputs").size() != cases) {
			throw new IllegalStateException(step + ": not every reply was replayed from the cache ("
					+ replay.path("refused").asText(replay.path("stopped").asText("")) + ")");
		}
		Map<String, JsonNode> recorded = new LinkedHashMap<>();
		original.path("result").path("outputs").forEach(o -> recorded.put(o.path("id").asText(), o));
		Map<String, JsonNode> recordedRows = new LinkedHashMap<>();
		original.path("result").path("perCase").forEach(r -> recordedRows.put(r.path("id").asText(), r));
		if (recorded.size() != cases) {
			throw new IllegalStateException(step + ": the private report records " + recorded.size() + " replies");
		}
		Map<String, JsonNode> rows = new LinkedHashMap<>();
		replay.path("perCase").forEach(r -> rows.put(r.path("id").asText(), r));
		ObjectNode node = steps.putObject(step);
		node.set("settings", MAPPER.valueToTree(s));
		node.put("replayed", replay.path("cacheHits").asInt()).put("sent", replay.path("chatRequests").asInt());
		ArrayNode perCase = node.putArray("cases");
		int differ = 0;
		for (JsonNode output : replay.path("outputs")) {
			String id = output.path("id").asText();
			JsonNode before = recorded.get(id);
			if (before == null || !before.path("content").equals(output.path("content"))) {
				throw new IllegalStateException(step + " " + id + ": the replayed reply is not the one recorded");
			}
			boolean same = before.path("validated").equals(output.path("validated"));
			differ += same ? 0 : 1;
			ObjectNode row = perCase.addObject().put("id", id).put("validatedAsRecorded", same);
			row.set("validated", output.path("validated"));
			row.set("recordedValidated", before.path("validated"));
			row.set("row", rows.get(id));
			row.set("recordedRow", recordedRows.get(id));
		}
		node.put("validatedDifferFromRecord", differ);
		return cases + " replayed, 0 sent, " + differ + " differ from the record";
	}
}
