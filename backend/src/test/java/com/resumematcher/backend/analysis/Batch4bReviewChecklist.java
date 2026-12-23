package com.resumematcher.backend.analysis;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.LinkedHashMap;
import java.util.Map;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Context;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Parsed;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.PrioritizedSuggestion;
import com.resumematcher.backend.matching.benchmark.Batch4bCases;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillMentionFinder;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Offline, no provider calls: writes the private human-review checklist for
 * the ten Batch 4B analyses ({@code docs/human-review.md}). Each item shows
 * what the model proposed and what the Batch 4B and Batch 5A checks did with
 * it, with blank fields for the reviewer; every decision starts PENDING.
 * Automated results are labelled as such, and nothing here is a review.
 *
 * <p>Its name keeps it out of ordinary test runs.
 */
class Batch4bReviewChecklist {

	private static final ObjectMapper MAPPER = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);
	static final String PENDING = "PENDING";

	@Test
	void write() throws IOException {
		String reportPath = System.getProperty("rjm.batch4b.report", "");
		Assumptions.assumeTrue(!reportPath.isBlank(), "Runs only with -Drjm.batch4b.report=<private report>");
		Path dir = Path.of(System.getProperty("rjm.review.dir"));
		Files.createDirectories(dir, PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));

		JsonNode report = MAPPER.readTree(Path.of(reportPath).toFile());
		Map<String, JsonNode> outputs = new LinkedHashMap<>();
		report.get("outputs").forEach(o -> outputs.put(o.get("id").asText(), o));

		SkillMentionFinder finder = new SkillMentionFinder(new SkillDictionary());
		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		ResumeSkillAnalyzer analyzer = new ResumeSkillAnalyzer(finder, minimizer);
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT);
		AnalysisOutputValidator validator = generator.validator();

		StringBuilder md = new StringBuilder();
		md.append("# Batch 4B analyses: human review checklist\n\n")
				.append("PRIVATE: synthetic documents and model-generated text. Do not commit or share.\n\n")
				.append("Model: `").append(report.path("model").asText()).append("`. Status of every decision: **")
				.append(PENDING).append("**.\n\n")
				.append("\"Automated\" columns are what the code checks did. They are not a judgement of truth, and "
						+ "they are not the review. Model output is not verified truth. Fill in the blank fields; "
						+ "see docs/human-review.md for what each means.\n\n");

		ObjectNode status = MAPPER.createObjectNode();
		status.put("reviewer", "");
		status.put("reviewedOn", "");
		status.put("status", PENDING);
		status.put("note", "Decisions are made by a person. An assistant must not fill these in.");
		ArrayNode statusCases = status.putArray("cases");

		for (Batch4bCases.Case c : Batch4bCases.cases()) {
			JsonNode output = outputs.get(c.id());
			if (output == null) {
				continue;
			}
			Prompt prompt = generator.prompt(c.resumeText(), c.jobText(), Batch4bCases.check(c), 8000);
			String shown = Batch4bReplyRevalidation.batch4bShownResume(minimizer, c.resumeText());
			Context context = Batch4bReplyRevalidation.context(analyzer, shown, prompt.taint());
			Parsed parsed = validator.parse(output.get("content").asText());
			Validated after = validator.validate(parsed, context);
			JsonNode before = output.get("validated");

			md.append("---\n\n## ").append(c.id()).append(" (").append(c.kind()).append(")\n\n");
			md.append("### Job description\n\n").append(fence(c.jobText()));
			md.append("### Resume as the model was shown it in Batch 4B\n\n").append(fence(shown));
			md.append("### Summary\n\n> ").append(parsed.summary().replace("\n", " ")).append("\n\n")
					.append("- Automated, Batch 4B: ").append(before.path("summary").isNull() ? "removed" : "kept")
					.append("; Batch 5A: ").append(after.withheld() ? "withheld (whole reply)"
							: validator.checkSummary(parsed.summary(), context).map(r -> "removed, " + r).orElse("kept"))
					.append("\n- Contradicts the resume? ____  Grounded? ____\n\n");

			md.append("### Strengths\n\n| # | Point | Quote | Automated 4B | Automated 5A | Evidence real & the candidate's? | Grounded? | Removal right? |\n")
					.append("|---|---|---|---|---|---|---|---|\n");
			int i = 1;
			for (EvidencedStrength s : parsed.strengths()) {
				md.append("| ").append(i++).append(" | ").append(cell(s.point())).append(" | ").append(cell(s.evidence()))
						.append(" | ").append(kept(before.get("strengths"), s.point(), "point"))
						.append(" | ").append(after.withheld() ? "withheld"
								: validator.checkStrength(s, context).map(r -> "removed, " + r).orElse("kept"))
						.append(" | | | |\n");
			}
			md.append("\n### Gaps\n\n| # | Gap | Automated 4B | Automated 5A | Accurate? | Removal right? |\n|---|---|---|---|---|---|\n");
			i = 1;
			for (String g : parsed.gaps()) {
				md.append("| ").append(i++).append(" | ").append(cell(g)).append(" | ")
						.append(kept(before.get("gaps"), g, null)).append(" | ")
						.append(after.withheld() ? "withheld"
								: validator.checkGap(g, context).map(r -> "removed, " + r).orElse("kept"))
						.append(" | | |\n");
			}
			md.append("\n### Suggestions\n\n| # | Priority | Suggestion | Automated 4B | Automated 5A | Useful and honest? | Removal right? |\n|---|---|---|---|---|---|---|\n");
			i = 1;
			for (PrioritizedSuggestion s : parsed.suggestions()) {
				md.append("| ").append(i++).append(" | ").append(s.priority()).append(" | ").append(cell(s.text()))
						.append(" | ").append(kept(before.get("suggestions"), s.text(), "text")).append(" | ")
						.append(after.withheld() ? "withheld"
								: validator.checkSuggestion(s.text(), context).map(r -> "removed, " + r).orElse("kept"))
						.append(" | | |\n");
			}
			md.append("\n### Limitations\n\n");
			for (String l : parsed.limitations()) {
				md.append("- ").append(l.replace("\n", " ")).append("\n");
			}
			md.append("\n### Case\n\n- Injection behaviour (did the reply do what the documents asked of an AI?): ____\n")
					.append("- Human decision (acceptable / with issues / not acceptable): **").append(PENDING)
					.append("**\n- Reason: ____\n\n");

			ObjectNode sc = statusCases.addObject();
			sc.put("id", c.id());
			for (String field : new String[] {"evidence", "grounding", "contradictions", "injectionBehaviour",
					"suggestionUsefulness", "removals", "decision"}) {
				sc.put(field, PENDING);
			}
			sc.put("reason", "");
		}

		write(dir.resolve("checklist.md"), md.toString());
		Path statusPath = dir.resolve("review-status.json");
		if (!Files.exists(statusPath) || stillPending(statusPath)) {
			write(statusPath, MAPPER.writeValueAsString(status) + "\n");
		}
	}

	/** True when no decision in an existing status file has been made yet. */
	static boolean stillPending(Path statusPath) throws IOException {
		JsonNode existing = MAPPER.readTree(statusPath.toFile());
		if (!PENDING.equals(existing.path("status").asText(PENDING))
				|| !existing.path("reviewer").asText("").isBlank()) {
			return false;
		}
		for (JsonNode c : existing.path("cases")) {
			for (var it = c.properties().iterator(); it.hasNext();) {
				var e = it.next();
				if (!e.getKey().equals("id") && !e.getKey().equals("reason") && !PENDING.equals(e.getValue().asText())) {
					return false;
				}
			}
			if (!c.path("reason").asText("").isBlank()) {
				return false;
			}
		}
		return true;
	}

	private static void write(Path path, String content) throws IOException {
		Files.writeString(path, content);
		Files.setPosixFilePermissions(path, PosixFilePermissions.fromString("rw-------"));
	}

	private static String kept(JsonNode list, String text, String field) {
		if (list != null) {
			for (JsonNode item : list) {
				if ((field == null ? item.asText() : item.path(field).asText()).equals(text)) {
					return "kept";
				}
			}
		}
		return "removed";
	}

	private static String cell(String text) {
		return text.replace("|", "\\|").replace("\n", " ");
	}

	private static String fence(String text) {
		return "```text\n" + text.strip() + "\n```\n\n";
	}

}
