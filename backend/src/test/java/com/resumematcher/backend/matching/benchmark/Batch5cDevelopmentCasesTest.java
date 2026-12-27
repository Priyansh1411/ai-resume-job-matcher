package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import com.resumematcher.backend.matching.benchmark.Batch5cCaseImporter.Kind;
import com.resumematcher.backend.matching.benchmark.Batch5cCaseImporter.Problem;
import org.junit.jupiter.api.Test;

/**
 * R7: the 22 Batch 5C development cases (docs/batch5c-plan.md section 5.1)
 * import cleanly, form the planned groups, and the ten copied from the
 * Batch 4B/5B cases are exactly the frozen texts.
 */
class Batch5cDevelopmentCasesTest {

	static final Path DEV = Path.of("src/test/resources/analysis-5c/dev");
	static final Path HELDOUT = Path.of("src/test/resources/analysis-5c/heldout");

	@Test
	void theDevelopmentSetImportsWithoutErrors() throws IOException {
		Batch5cCaseImporter.Result result = new Batch5cCaseImporter().importDirectory(DEV, Kind.DEVELOPMENT);
		assertThat(result.errors()).as(describe(result.problems())).isEmpty();
		assertThat(result.cases()).hasSize(22);
	}

	@Test
	void theDevelopmentSetHasThePlannedGroups() throws IOException {
		List<Batch5cCase> cases = new Batch5cCaseImporter().importDirectory(DEV, Kind.DEVELOPMENT).cases();
		Map<String, Long> groups = cases.stream().filter(c -> c.about().source() == null)
				.collect(Collectors.groupingBy(c -> c.about().group(), TreeMap::new, Collectors.counting()));
		// Plan section 5.1: 3 matched pairs, and 2 each of listed-only, mixed attribution and weak.
		assertThat(groups).containsExactlyInAnyOrderEntriesOf(Map.of("matched-terse", 3L, "matched-detailed", 3L,
				"listed-only", 2L, "mixed-attribution", 2L, "weak", 2L));
		assertThat(cases.stream().filter(c -> c.about().source() == null)
				.allMatch(c -> Batch5cCaseImporter.DEV_AUTHOR.equals(c.about().author()))).isTrue();
		assertThat(cases.stream().filter(c -> c.about().source() != null)).hasSize(10);
		assertThat(cases.stream().filter(c -> c.about().strong())).hasSize(10);
	}

	@Test
	void theCopiedCasesAreTheFrozenBatch5bCasesUnchanged() throws IOException {
		Map<String, LiveAnalysisEvaluator.Case> frozen = new TreeMap<>();
		LiveAnalysisEvaluator.cases(BenchmarkDataset.load()).forEach(c -> frozen.put(c.id(), c));
		List<Batch5cCase> copies = new Batch5cCaseImporter().importDirectory(DEV, Kind.DEVELOPMENT).cases().stream()
				.filter(c -> c.about().source() != null).toList();
		assertThat(copies).hasSize(10);
		for (Batch5cCase copy : copies) {
			String source = copy.about().source().replace("Batch 4B/5B analysis case ", "");
			LiveAnalysisEvaluator.Case original = frozen.remove(source);
			assertThat(original).as(copy.id()).isNotNull();
			assertThat(copy.input().job()).as(copy.id()).isEqualTo(original.jobText().strip());
			assertThat(copy.input().resume()).as(copy.id()).isEqualTo(original.resumeText().strip());
		}
		assertThat(frozen).as("every Batch 4B/5B analysis case is in the development set").isEmpty();
	}

	/**
	 * Before the reveal this folder held only {@code .gitkeep}. The owner
	 * approved the P3 results on 2026-12-27, and the revealed cases were
	 * committed (protocol section 8c). The folder must now be exactly the
	 * sealed commitment: the files the pinned manifest lists, byte for byte,
	 * the manifest's own copy and {@code .gitkeep}, and nothing else, with
	 * their AI-generated, AI-labelled authorship.
	 */
	@Test
	void theCommittedHeldOutFolderIsExactlyThePinnedCommitment() throws IOException {
		Batch5cHeldout.Freeze committed = Batch5cHeldout.Freeze.committed(Path.of("..").toAbsolutePath().normalize());
		assertThat(committed.heldoutDir()).isEqualTo(HELDOUT.toAbsolutePath().normalize());
		assertThat(Batch5cHeldout.verifyFiles(committed)).isEmpty();
		List<Batch5cCase> cases = Batch5cHeldout.verifiedCases(committed);
		assertThat(cases).hasSize(Batch5cProtocol.HELDOUT_CASES);
		assertThat(cases).allMatch(c -> Batch5cCaseImporter.AI_LABELLED.equals(c.about().authorship()));
		try (Stream<Path> listing = Files.list(HELDOUT)) {
			assertThat(listing.map(p -> p.getFileName().toString())).hasSize(Batch5cProtocol.HELDOUT_CASES + 3)
					.contains(".gitkeep", "heldout-5c.sha256", "authorship.md", "C01.md", "C24.md");
		}
	}

	static String describe(List<Problem> problems) {
		return problems.stream().map(Problem::toString).collect(Collectors.joining("\n"));
	}

}
