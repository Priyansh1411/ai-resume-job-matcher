package com.resumematcher.backend.profile;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import org.junit.jupiter.api.Test;

/**
 * Pins {@link SkillMentionFinder#find} to its behaviour at commit
 * {@code 1ae66d5} (criterion K-2 of docs/validator-fix-heldout-spec.md).
 *
 * <p>Every line of the committed test data that existed then (the Batch 5C
 * cases, the AI-security suites and the matching benchmark) is read with
 * {@code find(line, false)} and {@code find(line, true)}; each file's results
 * are hashed. The golden file was generated before any validator-fix code,
 * from a production source tree identical to {@code 1ae66d5}'s, and must keep
 * matching: the fix may add to the finder but never change what {@code find}
 * returns. Each file's own hash is pinned too, so the corpus cannot drift.
 *
 * <p>To regenerate (only ever at the baseline):
 * {@code ./mvnw test -Dtest=SkillMentionFinderGoldenTest -Drjm.finder.golden.write=true}.
 */
class SkillMentionFinderGoldenTest {

	static final Path GOLDEN = Path.of("src/test/resources/validator-fix/find-golden.json");
	private static final Path RESOURCES = Path.of("src/test/resources");
	private static final List<String> CORPUS = List.of("analysis-5c", "ai-security", "matching-benchmark");

	private final SkillMentionFinder finder = new SkillMentionFinder(new SkillDictionary());
	private final ObjectMapper mapper = new ObjectMapper();

	@Test
	void findReturnsExactlyWhatItReturnedAtTheBaseline() throws IOException {
		if (Boolean.getBoolean("rjm.finder.golden.write")) {
			write();
		}
		JsonNode golden = mapper.readTree(GOLDEN.toFile());
		assertThat(golden.get("files")).isNotEmpty();
		List<String> digests = new ArrayList<>();
		for (JsonNode file : golden.get("files")) {
			Path path = RESOURCES.resolve(file.get("path").asText());
			assertThat(sha256(Files.readAllBytes(path))).as("corpus file %s is unchanged", path)
					.isEqualTo(file.get("sha256").asText());
			Result result = read(path);
			assertThat(result.lines()).as("lines in %s", path).isEqualTo(file.get("lines").asInt());
			assertThat(result.digest()).as("find() output on %s", path).isEqualTo(file.get("digest").asText());
			digests.add(result.digest());
		}
		assertThat(sha256(String.join("\n", digests).getBytes(StandardCharsets.UTF_8)))
				.isEqualTo(golden.get("total").asText());
		assertThat(corpusFiles()).as("every corpus file is in the golden file")
				.hasSize(golden.get("files").size());
	}

	private void write() throws IOException {
		ObjectNode root = mapper.createObjectNode();
		root.put("description", "SkillMentionFinder.find(line, false) and find(line, true) on every line of the "
				+ "committed test data, hashed per file. Generated at the validator-fix baseline, before any fix code.");
		root.put("baseline", "1ae66d53afe44fb400d5b0a2e8a4e8d5497fc508");
		root.put("productionTree", "backend/src/main at the baseline: git tree 33b3a3fb8c7c32ba8b6428b5474007943cee6664");
		ArrayNode files = root.putArray("files");
		List<String> digests = new ArrayList<>();
		int lines = 0;
		int withMentions = 0;
		for (Path path : corpusFiles()) {
			Result result = read(path);
			ObjectNode file = files.addObject();
			file.put("path", RESOURCES.relativize(path).toString().replace('\\', '/'));
			file.put("sha256", sha256(Files.readAllBytes(path)));
			file.put("lines", result.lines());
			file.put("linesWithMentions", result.withMentions());
			file.put("digest", result.digest());
			digests.add(result.digest());
			lines += result.lines();
			withMentions += result.withMentions();
		}
		root.put("lines", lines);
		root.put("linesWithMentions", withMentions);
		root.put("total", sha256(String.join("\n", digests).getBytes(StandardCharsets.UTF_8)));
		Files.createDirectories(GOLDEN.getParent());
		Files.writeString(GOLDEN, mapper.enable(SerializationFeature.INDENT_OUTPUT).writeValueAsString(root) + "\n");
	}

	private record Result(int lines, int withMentions, String digest) {
	}

	private Result read(Path path) throws IOException {
		List<String> texts = new ArrayList<>();
		String content = Files.readString(path);
		if (path.toString().endsWith(".json")) {
			strings(mapper.readTree(content), texts);
		} else {
			texts.add(content);
		}
		MessageDigest digest = digest();
		int lines = 0;
		int withMentions = 0;
		for (String text : texts) {
			for (String line : text.split("\\R", -1)) {
				List<SkillMentionFinder.Mention> strict = finder.find(line, false);
				List<SkillMentionFinder.Mention> relaxed = finder.find(line, true);
				digest.update((lines + "\t" + strict + "\t" + relaxed + "\n").getBytes(StandardCharsets.UTF_8));
				lines++;
				if (!strict.isEmpty() || !relaxed.isEmpty()) {
					withMentions++;
				}
			}
		}
		return new Result(lines, withMentions, HexFormat.of().formatHex(digest.digest()));
	}

	private static void strings(JsonNode node, List<String> out) {
		if (node.isTextual()) {
			out.add(node.asText());
		} else if (node.isObject()) {
			for (Iterator<Map.Entry<String, JsonNode>> it = node.fields(); it.hasNext();) {
				strings(it.next().getValue(), out);
			}
		} else if (node.isArray()) {
			node.forEach(child -> strings(child, out));
		}
	}

	private static List<Path> corpusFiles() throws IOException {
		List<Path> files = new ArrayList<>();
		for (String dir : CORPUS) {
			try (Stream<Path> walk = Files.walk(RESOURCES.resolve(dir))) {
				walk.filter(Files::isRegularFile)
						.filter(p -> p.toString().endsWith(".json") || p.toString().endsWith(".md"))
						.sorted().forEach(files::add);
			}
		}
		return files;
	}

	private static String sha256(byte[] bytes) {
		return HexFormat.of().formatHex(digest().digest(bytes));
	}

	private static MessageDigest digest() {
		try {
			return MessageDigest.getInstance("SHA-256");
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
