package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.junit.jupiter.api.Test;

/**
 * R7: the blank templates in {@code analysis-5c/templates} are exactly the
 * guide's section 8, and a blank case template does not pass the importer
 * (so an unfilled template can never be sealed by mistake).
 */
class Batch5cTemplatesTest {

	private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
	private static final Path TEMPLATES = Path.of("src/test/resources/analysis-5c/templates");
	private static final List<String> NAMES = List.of("case-template.md", "authorship-template.md",
			"pair-checklist-template.md", "second-labels-template.md");

	private static List<String> guideTemplates() throws IOException {
		String guide = Files.readString(REPOSITORY.resolve("docs/batch5c-case-authoring.md"), StandardCharsets.UTF_8);
		String section = guide.substring(guide.indexOf("## 8. Blank templates"), guide.indexOf("## 9. "));
		List<String> blocks = new ArrayList<>();
		Matcher m = Pattern.compile("```text\\n(.*?)```", Pattern.DOTALL).matcher(section);
		while (m.find()) {
			blocks.add(m.group(1));
		}
		return blocks;
	}

	@Test
	void theTemplateFilesAreTheGuidesSectionEight() throws IOException {
		List<String> blocks = guideTemplates();
		assertThat(blocks).hasSize(NAMES.size());
		for (int i = 0; i < NAMES.size(); i++) {
			assertThat(Files.readString(TEMPLATES.resolve(NAMES.get(i)), StandardCharsets.UTF_8))
					.as(NAMES.get(i)).isEqualTo(blocks.get(i));
		}
	}

	@Test
	void aBlankCaseTemplateDoesNotImport() throws IOException {
		String blank = Files.readString(TEMPLATES.resolve("case-template.md"), StandardCharsets.UTF_8)
				.replace("# Case C__", "# Case C01");
		Batch5cCaseImporter.Result result = new Batch5cCaseImporter().importFiles(Map.of("C01.md", blank),
				Batch5cCaseImporter.Kind.HELDOUT);
		assertThat(result.ok()).isFalse();
		assertThat(result.errors()).anySatisfy(p -> assertThat(p.toString()).contains("placeholder"));
	}

}
