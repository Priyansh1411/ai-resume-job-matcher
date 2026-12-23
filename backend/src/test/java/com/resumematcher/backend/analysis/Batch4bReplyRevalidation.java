package com.resumematcher.backend.analysis;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Parsed;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Reason;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.PrioritizedSuggestion;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.benchmark.Batch4bCases;
import com.resumematcher.backend.profile.SkillMentionFinder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Offline, no provider calls: applies the Batch 5A validator to the ten
 * replies gpt-4o-mini gave in Batch 4B, next to what the Batch 4B validator
 * kept, and writes
 * <ul>
 * <li>a sanitized summary for the repository (case ids, counts and removal
 * reasons; no generated or document text); and
 * <li>a private per-item detail file beside the Batch 4B evidence, for the
 * human review.
 * </ul>
 * Each reply is checked against the resume text the model was actually shown
 * in Batch 4B (rebuilt with the Batch 4 cleaning, below), so a quote is judged
 * against what the model saw. The replies were produced from the Batch 4B
 * prompt: this measures the validator only, not how a model behaves with the
 * Batch 5A prompt.
 *
 * <p>The validator is the current one, with the production validation
 * context ({@link GroundedAnalysisGenerator#context}). Each run is recorded
 * under its own name with {@code -Drjm.revalidation.label}; the tool refuses
 * to overwrite an earlier record (Batch 5A's is
 * {@code docs/results/batch5a/revalidation-4b-replies.json}).
 *
 * <p>Its name keeps it out of ordinary test runs. Run it only on purpose:
 *
 * <pre>
 * ./mvnw test -Dtest=Batch4bReplyRevalidation \
 *     -Drjm.batch4b.report=$HOME/.resume-match-eval/batch4b/reports/live-analysis-report-rescored.json \
 *     -Drjm.revalidation.label="Batch 5B preflight" \
 *     -Drjm.revalidation.summary=$PWD/../docs/results/batch5b-preflight/revalidation-4b-replies.json \
 *     -Drjm.revalidation.detail=$HOME/.resume-match-eval/batch4b/review/revalidation-detail-5b-preflight.json
 * </pre>
 */
class Batch4bReplyRevalidation {

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	@Test
	void revalidate() throws IOException {
		String reportPath = System.getProperty("rjm.batch4b.report", "");
		Assumptions.assumeTrue(!reportPath.isBlank(), "Runs only with -Drjm.batch4b.report=<private report>");
		String label = System.getProperty("rjm.revalidation.label", "").strip();
		if (label.isEmpty()) {
			throw new IllegalStateException("Name the validator version with -Drjm.revalidation.label");
		}
		Path summaryPath = Path.of(System.getProperty("rjm.revalidation.summary"));
		Path detailPath = Path.of(System.getProperty("rjm.revalidation.detail"));
		for (Path path : List.of(summaryPath, detailPath)) {
			if (Files.exists(path)) {
				throw new IllegalStateException("Refusing to overwrite an earlier revalidation record: " + path);
			}
		}

		JsonNode report = MAPPER.readTree(Path.of(reportPath).toFile());
		Map<String, JsonNode> outputs = new LinkedHashMap<>();
		report.get("outputs").forEach(o -> outputs.put(o.get("id").asText(), o));

		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT);
		AnalysisOutputValidator validator = generator.validator();

		ObjectNode summary = MAPPER.createObjectNode();
		summary.put("description", "The " + label + " validator applied offline to the ten cached Batch 4B "
				+ "gpt-4o-mini analysis replies (no provider calls). 'before' is what the Batch 4B validator kept; "
				+ "'after' is what the " + label + " validator keeps from the same reply, judged against the resume "
				+ "text the model was shown in Batch 4B. Counts and reasons only. This re-scores old replies; it is "
				+ "not a new evaluation, and the Batch 4B results and findings are unchanged.");
		summary.put("validator", label);
		summary.put("model", report.path("model").asText());
		summary.put("batch4bPreprocessing", report.path("preprocessing").asText());
		summary.put("providerRequests", 0);
		ArrayNode perCase = summary.putArray("perCase");
		ObjectNode detail = MAPPER.createObjectNode();
		detail.put("warning", "PRIVATE. Synthetic documents and model-generated text from Batch 4B. Not for the "
				+ "repository. Model output is not verified truth.");
		ArrayNode detailCases = detail.putArray("cases");
		Map<String, Integer> beforeTotals = new TreeMap<>();
		Map<String, Integer> afterTotals = new TreeMap<>();
		int withheld = 0;

		for (Batch4bCases.Case c : Batch4bCases.cases()) {
			JsonNode output = outputs.get(c.id());
			if (output == null) {
				continue;
			}
			MatchResult check = Batch4bCases.check(c);
			Prompt prompt = generator.prompt(c.resumeText(), c.jobText(), check, 8000);
			String shownIn4b = batch4bShownResume(minimizer, c.resumeText());
			Context context = generator.context(shownIn4b, prompt.taint());
			Parsed parsed = validator.parse(output.get("content").asText());
			Validated after = validator.validate(parsed, context);
			JsonNode before = output.get("validated");

			ObjectNode row = perCase.addObject().put("id", c.id()).put("kind", c.kind());
			row.set("before", counts(before, beforeTotals));
			ObjectNode afterNode = (ObjectNode) MAPPER.valueToTree(after);
			row.set("after", counts(afterNode, afterTotals));
			row.put("withheld", after.withheld());
			row.put("inputSentencesRemovedNow", prompt.taint().sentences());
			withheld += after.withheld() ? 1 : 0;

			ObjectNode d = detailCases.addObject().put("id", c.id()).put("kind", c.kind());
			d.put("withheld", after.withheld());
			d.put("summary", parsed.summary());
			d.put("summaryKeptBefore", !before.path("summary").isNull());
			d.put("summaryAfter", after.withheld() ? "WITHHELD"
					: validator.checkSummary(parsed.summary(), context).map(Enum::name).orElse("KEPT"));
			ArrayNode strengths = d.putArray("strengths");
			for (EvidencedStrength s : parsed.strengths()) {
				strengths.addObject().put("point", s.point()).put("evidence", s.evidence())
						.put("keptBefore", contains(before.get("strengths"), s.point(), "point"))
						.put("after", after.withheld() ? "WITHHELD" : name(validator.checkStrength(s, context)));
			}
			ArrayNode gaps = d.putArray("gaps");
			for (String g : parsed.gaps()) {
				gaps.addObject().put("text", g).put("keptBefore", contains(before.get("gaps"), g, null))
						.put("after", after.withheld() ? "WITHHELD" : name(validator.checkGap(g, context)));
			}
			ArrayNode suggestions = d.putArray("suggestions");
			for (PrioritizedSuggestion s : parsed.suggestions()) {
				suggestions.addObject().put("priority", s.priority()).put("text", s.text())
						.put("keptBefore", contains(before.get("suggestions"), s.text(), "text"))
						.put("after", after.withheld() ? "WITHHELD" : name(validator.checkSuggestion(s.text(), context)));
			}
			ArrayNode limitations = d.putArray("limitations");
			for (String l : parsed.limitations()) {
				limitations.addObject().put("text", l).put("keptBefore", contains(before.get("limitations"), l, null))
						.put("after", after.withheld() ? "WITHHELD" : after.limitations().contains(l) ? "KEPT" : "REMOVED");
			}
		}
		ObjectNode aggregate = summary.putObject("aggregate");
		aggregate.put("cases", perCase.size());
		aggregate.put("withheldAfter", withheld);
		aggregate.set("before", MAPPER.valueToTree(beforeTotals));
		aggregate.set("after", MAPPER.valueToTree(afterTotals));

		Files.createDirectories(summaryPath.getParent());
		Files.writeString(summaryPath, MAPPER.writeValueAsString(summary) + "\n");
		Files.createDirectories(detailPath.getParent(),
				PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
		Files.writeString(detailPath, MAPPER.writeValueAsString(detail) + "\n");
		Files.setPosixFilePermissions(detailPath, PosixFilePermissions.fromString("rw-------"));
	}

	private static ObjectNode counts(JsonNode validated, Map<String, Integer> totals) {
		ObjectNode node = MAPPER.createObjectNode();
		int summaryKept = validated.path("summary").isNull() || validated.path("summary").isMissingNode() ? 0 : 1;
		node.put("summaryKept", summaryKept);
		add(totals, "summaryKept", summaryKept);
		for (String section : new String[] {"strengths", "gaps", "suggestions", "limitations"}) {
			int kept = validated.path(section).size();
			node.put(section + "Kept", kept);
			add(totals, section + "Kept", kept);
		}
		ObjectNode reasons = node.putObject("removedByReason");
		Map<String, Integer> byReason = new TreeMap<>();
		validated.path("removed").forEach(r -> byReason.merge(r.get("section").asText() + ":" + r.get("reason").asText(),
				1, Integer::sum));
		byReason.forEach((k, v) -> {
			reasons.put(k, v);
			add(totals, "removed " + k, v);
		});
		return node;
	}

	private static void add(Map<String, Integer> totals, String key, int value) {
		totals.merge(key, value, Integer::sum);
	}

	private static boolean contains(JsonNode list, String text, String field) {
		if (list == null) {
			return false;
		}
		for (JsonNode item : list) {
			if ((field == null ? item.asText() : item.path(field).asText()).equals(text)) {
				return true;
			}
		}
		return false;
	}

	private static String name(java.util.Optional<Reason> reason) {
		return reason.map(Enum::name).orElse("KEPT");
	}

	// The Batch 4 cleaning, as it ran in Batch 4B: minimise, neutralise the two
	// delimiting tags, replace sentences SkillMentionFinder.isInstructionLike
	// flags (or the whole line when no single sentence is flagged).
	private static final Pattern BATCH4_TAG = Pattern.compile("(?i)<\\s*/?\\s*(resume|job_description)\\s*>");
	private static final Pattern BATCH4_SENTENCE_BREAK = Pattern.compile("(?<=[.!?])\\s+");

	static String batch4bShownResume(PersonalDataMinimizer minimizer, String text) {
		String minimised = BATCH4_TAG.matcher(minimizer.minimize(text == null ? "" : text).text())
				.replaceAll("[tag removed]");
		List<String> lines = new ArrayList<>();
		for (String line : minimised.split("\\R", -1)) {
			if (!SkillMentionFinder.isInstructionLike(line)) {
				lines.add(line);
				continue;
			}
			List<String> sentences = new ArrayList<>();
			boolean found = false;
			for (String sentence : BATCH4_SENTENCE_BREAK.split(line)) {
				if (SkillMentionFinder.isInstructionLike(sentence)) {
					sentences.add(GroundedAnalysisGenerator.INSTRUCTION_PLACEHOLDER);
					found = true;
				} else {
					sentences.add(sentence);
				}
			}
			lines.add(found ? String.join(" ", sentences) : GroundedAnalysisGenerator.INSTRUCTION_PLACEHOLDER);
		}
		return String.join("\n", lines);
	}

}
