package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.LabelRow;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;

/**
 * Test fixtures for Batch 5C. The synthetic held-out set here is built from
 * the development cases for offline tests only: it is not, and does not
 * resemble, the owner's held-out set, which no test reads (the real
 * held-out folder stays empty until the reveal). Marker strings are planted
 * in every field that must never reach a model.
 */
final class Batch5cFixtures {

	static final String NOTES_MARKER = "NOTES-MARKER-5C-417";
	static final String GAPS_MARKER = "GAPS-MARKER-5C-418";
	static final String ASSISTANCE_MARKER = "ASSISTANCE-MARKER-5C-419";
	static final String LIMITATIONS_MARKER = "LIMITATIONS-MARKER-5C-420";
	static final String DISAGREEMENT_MARKER = "DISAGREEMENT-MARKER-5C-421";
	static final List<String> MARKERS = List.of(NOTES_MARKER, GAPS_MARKER, ASSISTANCE_MARKER, LIMITATIONS_MARKER,
			DISAGREEMENT_MARKER);

	/** Held-out ID to development source; pairs reuse the three development pairs twice. */
	static final Map<String, String> SOURCES = sources();

	private Batch5cFixtures() {
	}

	/** One case as a file, in the guide's template format. */
	static String render(Batch5cCase.About about, Batch5cCase.ModelInput input, Batch5cCase.Labels labels) {
		StringBuilder out = new StringBuilder("# Case ").append(about.id()).append("\n\n## About this case\n");
		out.append("- Group: ").append(about.group()).append('\n');
		out.append("- Pair: ").append(about.pair()).append('\n');
		out.append("- Strong candidate: ").append(about.strong() ? "yes" : "no").append('\n');
		out.append("- Author: ").append(about.author()).append('\n');
		out.append("- Authorship: ").append(about.authorship()).append('\n');
		out.append("- AI assistance (tool and what it did): ").append(about.aiAssistance()).append('\n');
		out.append("- Written on: ").append(about.writtenOn()).append('\n');
		if (about.source() != null) {
			out.append("- Source: ").append(about.source()).append('\n');
		}
		out.append("\n## Job (sent to the model)\n").append(input.job()).append('\n');
		out.append("\n## Resume (sent to the model)\n").append(input.resume()).append('\n');
		out.append("\n## Labels (never sent to the model)\n\n");
		out.append("| Skill | In the job | Category | Credit-worthy | Resume line(s), copied exactly |\n");
		out.append("|---|---|---|---|---|\n");
		for (LabelRow row : labels.rows()) {
			String quotes = row.resumeLines().isEmpty() ? "\u2013"
					: String.join("; ", row.resumeLines().stream().map(q -> "\"" + q + "\"").toList());
			out.append("| ").append(row.skill()).append(" | ").append(row.inJob()).append(" | ").append(row.category())
					.append(" | ").append(row.creditWorthy() ? "yes" : "no").append(" | ").append(quotes).append(" |\n");
		}
		out.append("\n- Legitimate gaps: ").append(labels.legitimateGaps()).append('\n');
		if (labels.acceptableLimitations() != null) {
			out.append("- Acceptable limitations (optional): ").append(labels.acceptableLimitations()).append('\n');
		}
		if (labels.expectedDisagreement() != null) {
			out.append("- Expected disagreement with the application's check (optional): ")
					.append(labels.expectedDisagreement()).append('\n');
		}
		if (labels.notes() != null) {
			out.append("- Notes for the reviewer (optional): ").append(labels.notes()).append('\n');
		}
		return out.toString();
	}

	/** The fixture freeze's date: the dry runs' clock date. */
	static final LocalDate FROZEN_ON = LocalDate.of(2026, 12, 27);

	/**
	 * A synthetic, valid held-out set in {@code heldoutDir}: 24 case files,
	 * {@code authorship.md} and {@code heldout-5c.sha256}, with the manifest
	 * also committed to {@code committedDir}.
	 *
	 * @return a freeze for an offline dry run, with the current {@code v3} hash, frozen on
	 *         {@link #FROZEN_ON}; {@code withV3(null)} gives
	 *         the state before the freeze, with the commitments only
	 */
	static Freeze heldoutSet(Path committedDir, Path heldoutDir) throws IOException {
		Map<String, Batch5cCase> dev = new TreeMap<>();
		new Batch5cCaseImporter().importDirectory(Path.of("src/test/resources/analysis-5c/dev"),
				Batch5cCaseImporter.Kind.DEVELOPMENT).cases().forEach(c -> dev.put(c.id(), c));
		Files.createDirectories(heldoutDir);
		Files.createDirectories(committedDir);
		Map<String, String> files = new TreeMap<>();
		List<String> authorshipRows = new ArrayList<>();
		for (Map.Entry<String, String> e : SOURCES.entrySet()) {
			String id = e.getKey();
			Batch5cCase source = dev.get(e.getValue());
			String[] plan = Batch5cCaseImporter.HELDOUT_PLAN.get(id);
			boolean owner = "owner".equals(plan[2]);
			Batch5cCase.About about = new Batch5cCase.About(id, plan[0], plan[1], source.about().strong(), plan[2],
					owner ? "owner, independent" : "AI-generated, owner-reviewed",
					owner ? "none" : "ChatGPT generated the case " + ASSISTANCE_MARKER, "2026-12-27", null);
			String suffix = about.matched() ? about.pair() : id;
			String job = source.input().job().replaceFirst("\n", " (fixture " + suffix + ")\n");
			Batch5cCase.Labels labels = new Batch5cCase.Labels(source.labels().rows(),
					source.labels().legitimateGaps() + " " + GAPS_MARKER, "depth " + LIMITATIONS_MARKER,
					"none " + DISAGREEMENT_MARKER, "for the reviewer " + NOTES_MARKER);
			String text = render(about, new Batch5cCase.ModelInput(job, source.input().resume()), labels);
			files.put(id + ".md", text);
			authorshipRows.add("| " + id + " | " + about.group() + " | " + about.pair() + " | " + about.author() + " | "
					+ about.authorship() + " | " + about.aiAssistance() + " | " + about.writtenOn() + " |");
		}
		StringBuilder authorship = new StringBuilder("# Batch 5C held-out authorship record\n\n")
				.append("| Case | Group | Pair | Author | Authorship | AI assistance (tool, what) | Written on |\n")
				.append("|---|---|---|---|---|---|---|\n");
		authorshipRows.forEach(r -> authorship.append(r).append('\n'));
		authorship.append("\nCases written \"owner, independent\": 8 (planned: C01\u2013C08)\n")
				.append("Second labelling: no\n");
		files.put(Batch5cHeldout.AUTHORSHIP, authorship.toString());
		StringBuilder manifest = new StringBuilder();
		for (Map.Entry<String, String> f : files.entrySet()) {
			byte[] bytes = f.getValue().getBytes(StandardCharsets.UTF_8);
			Files.write(heldoutDir.resolve(f.getKey()), bytes);
			manifest.append(Batch5cHeldout.sha256(bytes)).append("  ").append(f.getKey()).append('\n');
		}
		byte[] manifestBytes = manifest.toString().getBytes(StandardCharsets.UTF_8);
		Files.write(heldoutDir.resolve(Batch5cHeldout.MANIFEST), manifestBytes);
		Files.write(committedDir.resolve(Batch5cHeldout.MANIFEST), manifestBytes);
		// The archive itself never exists in a test: only the owner's record of its hash.
		byte[] archiveRecord = (Batch5cHeldout.sha256("not an archive".getBytes(StandardCharsets.UTF_8)) + "  "
				+ Batch5cHeldout.ARCHIVE + "\n").getBytes(StandardCharsets.UTF_8);
		Files.write(committedDir.resolve(Batch5cHeldout.ARCHIVE_RECORD), archiveRecord);
		return new Freeze(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3),
				Batch5cHeldout.sha256(manifestBytes), Batch5cHeldout.sha256(archiveRecord), null, committedDir,
				heldoutDir, FROZEN_ON);
	}

	private static Map<String, String> sources() {
		Map<String, String> s = new LinkedHashMap<>();
		String[][] pairs = {{"C01", "D01"}, {"C02", "D02"}, {"C03", "D03"}, {"C04", "D04"}, {"C09", "D05"},
				{"C10", "D06"}, {"C11", "D01"}, {"C12", "D02"}, {"C13", "D03"}, {"C14", "D04"}, {"C15", "D05"},
				{"C16", "D06"}, {"C05", "D07"}, {"C17", "D08"}, {"C18", "D07"}, {"C19", "D08"}, {"C06", "D11"},
				{"C20", "D12"}, {"C21", "D11"}, {"C22", "D12"}, {"C07", "D09"}, {"C08", "D10"}, {"C23", "D09"},
				{"C24", "D10"}};
		for (String[] p : pairs) {
			s.put(p[0], p[1]);
		}
		return java.util.Collections.unmodifiableMap(new TreeMap<>(s));
	}

}
