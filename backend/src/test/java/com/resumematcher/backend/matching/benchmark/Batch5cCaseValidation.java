package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;

import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * For the owner, before sealing: checks the held-out cases in a private
 * folder against the guide (docs/batch5c-case-authoring.md, section 7, step
 * 0). Run it in the macOS Terminal, not in a terminal inside the Claude app:
 *
 * <pre>
 * ./mvnw test -Dtest=Batch5cCaseValidation -Drjm.5c.cases=/absolute/path/to/your/private/folder
 * </pre>
 *
 * <p>It only reads. It prints file names, line numbers, rule names and
 * counts, never any case text, and writes nothing. Without the property it
 * does nothing, so it never runs in an ordinary build.
 */
class Batch5cCaseValidation {

	@Test
	void validate() throws IOException {
		String folder = System.getProperty("rjm.5c.cases", "");
		Assumptions.assumeTrue(!folder.isBlank(), "Runs only with -Drjm.5c.cases=<absolute path>");
		System.out.println(report(Path.of(folder)));
	}

	/** The printed report: rules and counts only. */
	static String report(Path folder) throws IOException {
		if (!folder.isAbsolute() || !Files.isDirectory(folder)) {
			return "Give the absolute path of the folder that holds C01.md to C24.md.";
		}
		Batch5cCaseImporter.Result result = new Batch5cCaseImporter().importDirectory(folder,
				Batch5cCaseImporter.Kind.HELDOUT);
		StringBuilder out = new StringBuilder("Batch 5C held-out case check\n");
		List<Batch5cCaseImporter.Problem> problems = new java.util.ArrayList<>(result.problems());
		Path authorship = folder.resolve(Batch5cHeldout.AUTHORSHIP);
		if (Files.isRegularFile(authorship)) {
			problems.addAll(Batch5cCaseImporter.checkAuthorship(Files.readString(authorship, StandardCharsets.UTF_8),
					result.cases()));
		} else {
			problems.add(new Batch5cCaseImporter.Problem(Batch5cHeldout.AUTHORSHIP, 0, "missing", true));
		}
		problems.forEach(p -> out.append(p).append('\n'));
		Map<String, Long> groups = result.cases().stream().collect(Collectors.groupingBy(c -> c.about().group(),
				TreeMap::new, Collectors.counting()));
		long independent = result.cases().stream()
				.filter(c -> Batch5cCaseImporter.OWNER_INDEPENDENT.equals(c.about().authorship())).count();
		long aiLabelled = result.cases().stream()
				.filter(c -> Batch5cCaseImporter.AI_LABELLED.equals(c.about().authorship())).count();
		long errors = problems.stream().filter(Batch5cCaseImporter.Problem::blocking).count();
		out.append("Cases read: ").append(result.cases().size()).append(" of 24. Groups: ").append(groups)
				.append(". Strong: ").append(result.cases().stream().filter(c -> c.about().strong()).count())
				.append(". Written \"owner, independent\": ").append(independent)
				.append(". \"").append(Batch5cCaseImporter.AI_LABELLED).append("\": ").append(aiLabelled).append(".\n");
		out.append(errors == 0 ? "NO ERRORS. Notes, if any, are for you to check; then continue with step 1."
				: errors + " ERRORS. Fix them before writing the manifest.");
		return out.toString();
	}

}
