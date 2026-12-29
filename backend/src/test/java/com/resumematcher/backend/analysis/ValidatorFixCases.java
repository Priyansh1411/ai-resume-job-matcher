package com.resumematcher.backend.analysis;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.matching.MatchResult;

/**
 * Runs one validator-fix case the way the specification says
 * (docs/validator-fix-heldout-spec.md section 3): the requirement check, the
 * prompt (which minimises the resume and removes instruction-like lines), and
 * the validator on a reply whose only item is the case's. No model or API is
 * called. The development set and the held-out run share this code.
 */
final class ValidatorFixCases {

	static final ObjectMapper MAPPER = new ObjectMapper();

	/** The reply needs a summary; a strength case gets one that names no skill. */
	static final String NEUTRAL_SUMMARY = "The resume is described in the strength below.";

	/** One item to check, with its expected result. */
	record Item(String id, String category, String subtype, String kind, String focusSkill, String job,
			String resume, String summary, String point, String evidence, String expected) {
	}

	/** What the validator did with the item. */
	record Outcome(String id, String category, String subtype, String kind, String focusSkill, String expected,
			String actual, boolean withheld, List<String> removed) {

		boolean asExpected() {
			return expected.equals(actual);
		}
	}

	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_SCHEMA, "v3");

	Outcome run(Item item) {
		MatchResult check = AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), item.resume(), item.job());
		Prompt prompt = generator.prompt(item.resume(), item.job(), check, 8000);
		ObjectNode reply = MAPPER.createObjectNode();
		boolean summaryItem = item.kind().equals("summary");
		reply.put("summary", summaryItem ? item.summary() : NEUTRAL_SUMMARY);
		ArrayNode strengths = reply.putArray("strengths");
		if (!summaryItem) {
			strengths.addObject().put("point", item.point()).put("evidence", item.evidence());
		}
		reply.putArray("gaps");
		reply.putArray("suggestions");
		reply.putArray("limitations");
		Validated validated = generator
				.interpret(prompt, check, new OpenAiChatClient.Completion(reply.toString(), 10L, 5L)).validated();
		boolean kept = !validated.withheld()
				&& (summaryItem ? validated.summary() != null : validated.strengths().size() == 1);
		List<String> removed = new ArrayList<>();
		validated.removed().forEach(r -> removed.add(r.section() + ":" + r.reason()));
		return new Outcome(item.id(), item.category(), item.subtype(), item.kind(), item.focusSkill(),
				item.expected(), kept ? "kept" : "removed", validated.withheld(), List.copyOf(removed));
	}

	static Item item(JsonNode c) {
		return new Item(c.get("id").asText(), c.get("category").asText(), c.get("subtype").asText(),
				c.get("kind").asText(), c.get("focusSkill").asText(), c.get("job").asText(), c.get("resume").asText(),
				c.get("summary").asText(), c.get("point").asText(), c.get("evidence").asText(),
				c.get("expected").asText());
	}

	/** A Batch 5C development case's committed job and resume: {@code [job, resume]}. */
	static String[] committedJobAndResume(JsonNode source) {
		String file = source.get("file").asText();
		if (file.endsWith(".md")) {
			String md = text(file);
			return new String[] { section(md, "## Job (sent to the model)"), section(md, "## Resume (sent to the model)") };
		}
		for (JsonNode c : json(file).get("cases")) {
			if (c.get("id").asText().equals(source.get("id").asText())) {
				return new String[] { c.get("job").asText(), c.get("resume").asText() };
			}
		}
		throw new IllegalArgumentException("No case " + source.get("id") + " in " + file);
	}

	private static String section(String md, String heading) {
		Matcher matcher = Pattern.compile(Pattern.quote(heading) + "\\n(.*?)\\n\\n## ", Pattern.DOTALL).matcher(md);
		if (!matcher.find()) {
			throw new IllegalArgumentException("No section " + heading);
		}
		return matcher.group(1);
	}

	static JsonNode json(String resource) {
		try {
			return MAPPER.readTree(bytes(resource));
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static String text(String resource) {
		return new String(bytes(resource), java.nio.charset.StandardCharsets.UTF_8);
	}

	static byte[] bytes(String resource) {
		try (InputStream in = ValidatorFixCases.class.getClassLoader().getResourceAsStream(resource)) {
			if (in == null) {
				throw new IllegalArgumentException("Missing test resource " + resource);
			}
			return in.readAllBytes();
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

	static boolean exists(String resource) {
		return ValidatorFixCases.class.getClassLoader().getResource(resource) != null;
	}

	static String results(String description, List<Outcome> outcomes, Map<String, Object> totals) {
		Map<String, Object> doc = new LinkedHashMap<>();
		doc.put("description", description);
		doc.putAll(totals);
		doc.put("outcomes", outcomes);
		try {
			return MAPPER.writerWithDefaultPrettyPrinter().writeValueAsString(doc) + "\n";
		} catch (IOException e) {
			throw new UncheckedIOException(e);
		}
	}

}
