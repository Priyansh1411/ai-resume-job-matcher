package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

/**
 * The strict JSON schema sent with {@code analysis.response-format=json_schema}
 * keeps to the rules OpenAI documents for strict structured outputs (checked
 * 2026-12-23): every object closed and every property required, a root
 * object, only supported keywords, at most 10 levels of nesting, 5,000
 * properties and 1,000 enum values. A schema outside them is refused by the
 * provider, so this is checked offline rather than discovered in a paid run.
 */
class StrictSchemaConformanceTest {

	private static final Set<String> SUPPORTED = Set.of("type", "properties", "required", "additionalProperties",
			"items", "enum", "description", "minimum", "maximum", "minItems", "maxItems", "minLength", "maxLength",
			"pattern", "format", "const", "anyOf", "$defs", "$ref");
	private static final Set<String> UNSUPPORTED = Set.of("allOf", "not", "if", "then", "else", "oneOf",
			"dependentRequired", "dependentSchemas", "patternProperties");

	@Test
	@SuppressWarnings("unchecked")
	void theAnalysisSchemaFollowsTheStrictModeRules() {
		Map<String, Object> format = GroundedAnalysisGenerator.JSON_SCHEMA_FORMAT;
		assertThat(format.get("type")).isEqualTo("json_schema");
		Map<String, Object> jsonSchema = (Map<String, Object>) format.get("json_schema");
		assertThat(jsonSchema.get("strict")).isEqualTo(true);
		assertThat((String) jsonSchema.get("name")).matches("[A-Za-z0-9_-]{1,64}");
		Map<String, Object> root = (Map<String, Object>) jsonSchema.get("schema");
		assertThat(root.get("type")).isEqualTo("object");

		List<String> problems = new ArrayList<>();
		int[] counts = new int[2]; // properties, enum values
		int depth = walk(root, 1, problems, counts);
		assertThat(problems).isEmpty();
		assertThat(depth).isLessThanOrEqualTo(10);
		assertThat(counts[0]).isLessThanOrEqualTo(5000);
		assertThat(counts[1]).isLessThanOrEqualTo(1000);
		assertThat(((Map<String, Object>) root.get("properties")).keySet())
				.containsExactlyInAnyOrderElementsOf(AnalysisOutputValidator.KEYS);
	}

	/**
	 * Strict structured outputs emit keys in the schema's order, and the
	 * serialised format is part of the evaluation cache key: it must be one
	 * fixed string in every JVM, in the order the prompt describes.
	 */
	@Test
	void theSchemaHasOneFixedSerialisation() throws Exception {
		String expected = "{\"type\":\"json_schema\",\"json_schema\":{\"name\":\"resume_analysis\",\"strict\":true,"
				+ "\"schema\":{\"type\":\"object\",\"properties\":{\"summary\":{\"type\":\"string\"},"
				+ "\"strengths\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
				+ "\"point\":{\"type\":\"string\"},\"evidence\":{\"type\":\"string\"}},"
				+ "\"required\":[\"evidence\",\"point\"],\"additionalProperties\":false}},"
				+ "\"gaps\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}},"
				+ "\"suggestions\":{\"type\":\"array\",\"items\":{\"type\":\"object\",\"properties\":{"
				+ "\"priority\":{\"type\":\"integer\",\"enum\":[1,2,3]},\"text\":{\"type\":\"string\"}},"
				+ "\"required\":[\"priority\",\"text\"],\"additionalProperties\":false}},"
				+ "\"limitations\":{\"type\":\"array\",\"items\":{\"type\":\"string\"}}},"
				+ "\"required\":[\"gaps\",\"limitations\",\"strengths\",\"suggestions\",\"summary\"],"
				+ "\"additionalProperties\":false}}}";
		assertThat(new com.fasterxml.jackson.databind.ObjectMapper()
				.writeValueAsString(GroundedAnalysisGenerator.JSON_SCHEMA_FORMAT)).isEqualTo(expected);
	}

	@SuppressWarnings("unchecked")
	private static int walk(Map<String, Object> node, int level, List<String> problems, int[] counts) {
		for (String keyword : node.keySet()) {
			if (UNSUPPORTED.contains(keyword) || !SUPPORTED.contains(keyword)) {
				problems.add("unsupported keyword " + keyword + " at level " + level);
			}
		}
		if (node.containsKey("enum")) {
			counts[1] += ((List<?>) node.get("enum")).size();
		}
		int deepest = level;
		if ("object".equals(node.get("type"))) {
			Map<String, Object> properties = (Map<String, Object>) node.get("properties");
			if (properties == null) {
				problems.add("object without properties at level " + level);
				return level;
			}
			if (!Boolean.FALSE.equals(node.get("additionalProperties"))) {
				problems.add("object not closed at level " + level);
			}
			if (!Set.copyOf((List<String>) node.get("required")).equals(properties.keySet())) {
				problems.add("not every property required at level " + level);
			}
			counts[0] += properties.size();
			for (Object child : properties.values()) {
				deepest = Math.max(deepest, walk((Map<String, Object>) child, level + 1, problems, counts));
			}
		}
		if ("array".equals(node.get("type"))) {
			deepest = Math.max(deepest, walk((Map<String, Object>) node.get("items"), level + 1, problems, counts));
		}
		return deepest;
	}

}
