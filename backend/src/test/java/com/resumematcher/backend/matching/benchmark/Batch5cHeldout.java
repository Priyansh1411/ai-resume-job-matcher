package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;

/**
 * The held-out set's integrity checks (docs/batch5c-plan.md section 5.3,
 * steps 2, 5, 6 and 7). Every check runs before a held-out request, and any
 * failure refuses the phase with nothing sent. Messages name files and
 * rules, never case content.
 */
final class Batch5cHeldout {

	static final String MANIFEST = "heldout-5c.sha256";
	/** The owner's record of the sealed archive's hash (guide section 7, step 7). Committed; never revealed. */
	static final String ARCHIVE_RECORD = "heldout-5c.tar.enc.sha256";
	static final String ARCHIVE = "heldout-5c.tar.enc";
	static final String SECOND_LABELS = "second-labels.md";
	static final String SECOND_LABELS_MANIFEST = "second-labels.sha256";
	static final String AUTHORSHIP = "authorship.md";
	/** Files that may sit in the held-out folder besides the sealed ones. */
	static final Set<String> ALSO_ALLOWED = Set.of(".gitkeep", MANIFEST);
	private static final Pattern MANIFEST_LINE = Pattern.compile("([0-9a-f]{64})  ([A-Za-z0-9._-]+)");
	/** {@code shasum -a 256 -c} reads "SHA256 (name) = hash" and "hash  name"; the guide writes the second. */
	private static final Pattern ARCHIVE_LINE = Pattern.compile("[0-9a-f]{64}  " + Pattern.quote(ARCHIVE));

	/**
	 * What the held-out phases are checked against. {@link #committed} is the
	 * only freeze a live run may use; tests build others for offline dry runs.
	 *
	 * @param committedDir where the owner's manifests are committed
	 * @param heldoutDir   where the archive is revealed
	 * @param v3FrozenOn   the freeze commit's UTC date, pinned with the {@code v3} hash
	 */
	record Freeze(String v3Sha256, String manifestSha256, String archiveRecordSha256,
			String secondLabelsManifestSha256, Path committedDir, Path heldoutDir, LocalDate v3FrozenOn) {

		/** A freeze whose date is not pinned. */
		Freeze(String v3Sha256, String manifestSha256, String archiveRecordSha256, String secondLabelsManifestSha256,
				Path committedDir, Path heldoutDir) {
			this(v3Sha256, manifestSha256, archiveRecordSha256, secondLabelsManifestSha256, committedDir, heldoutDir,
					null);
		}

		static Freeze committed(Path repositoryRoot) {
			Path dir = repositoryRoot.resolve("backend/src/test/resources/analysis-5c");
			return new Freeze(Batch5cProtocol.FROZEN_V3_SHA256, Batch5cProtocol.HELDOUT_MANIFEST_SHA256,
					Batch5cProtocol.HELDOUT_ARCHIVE_RECORD_SHA256, Batch5cProtocol.SECOND_LABELS_MANIFEST_SHA256, dir,
					dir.resolve("heldout"), Batch5cProtocol.FROZEN_V3_DATE);
		}

		/** The same commitments with another {@code v3} hash: null, and no date, before the freeze. */
		Freeze withV3(String sha256) {
			return new Freeze(sha256, manifestSha256, archiveRecordSha256, secondLabelsManifestSha256, committedDir,
					heldoutDir, sha256 == null ? null : v3FrozenOn);
		}

		/** The same freeze with another pinned date. */
		Freeze frozenOn(LocalDate date) {
			return new Freeze(v3Sha256, manifestSha256, archiveRecordSha256, secondLabelsManifestSha256, committedDir,
					heldoutDir, date);
		}
	}

	/**
	 * The commitments P2 needs (plan section 5.3, steps 2 and 3): the
	 * manifest and the archive record committed, each matching its pinned
	 * SHA-256, and the manifest listing exactly the files to seal. It reads
	 * only those committed files, never the held-out folder, the cases or
	 * their labels. Empty when every commitment is in place.
	 */
	static List<String> verifyCommitment(Freeze freeze) throws IOException {
		List<String> problems = new ArrayList<>();
		if (freeze.manifestSha256() == null) {
			problems.add("the held-out manifest is not committed yet (plan section 5.3, step 2)");
		} else {
			Path manifest = freeze.committedDir().resolve(MANIFEST);
			if (!regular(manifest) || !freeze.manifestSha256().equals(sha256(Files.readAllBytes(manifest)))) {
				problems.add("the committed " + MANIFEST + " is missing or does not match its pinned SHA-256");
			} else if (!parse(Files.readString(manifest, StandardCharsets.UTF_8), problems, MANIFEST).keySet()
					.equals(sealedNames())) {
				problems.add("the manifest must list exactly C01.md to C24.md and " + AUTHORSHIP);
			}
		}
		if (freeze.archiveRecordSha256() == null) {
			problems.add("the sealed archive's hash is not committed yet (plan section 5.3, step 3)");
		} else {
			Path record = freeze.committedDir().resolve(ARCHIVE_RECORD);
			if (!regular(record) || !freeze.archiveRecordSha256().equals(sha256(Files.readAllBytes(record)))) {
				problems.add("the committed " + ARCHIVE_RECORD + " is missing or does not match its pinned SHA-256");
			} else if (!ARCHIVE_LINE.matcher(Files.readString(record, StandardCharsets.UTF_8).strip()).matches()) {
				problems.add(ARCHIVE_RECORD + " must be one line: '<sha256>  " + ARCHIVE + "'");
			}
		}
		if (freeze.secondLabelsManifestSha256() != null) {
			Path second = freeze.committedDir().resolve(SECOND_LABELS_MANIFEST);
			if (!regular(second) || !freeze.secondLabelsManifestSha256().equals(sha256(Files.readAllBytes(second)))) {
				problems.add("the committed " + SECOND_LABELS_MANIFEST + " is missing or does not match its pinned SHA-256");
			} else if (!parse(Files.readString(second, StandardCharsets.UTF_8), problems, SECOND_LABELS_MANIFEST)
					.keySet().equals(Set.of(SECOND_LABELS))) {
				problems.add(SECOND_LABELS_MANIFEST + " must list exactly " + SECOND_LABELS);
			}
		}
		return problems;
	}

	private static Set<String> sealedNames() {
		Set<String> sealed = new TreeSet<>();
		for (int n = 1; n <= Batch5cProtocol.HELDOUT_CASES; n++) {
			sealed.add(String.format("C%02d.md", n));
		}
		sealed.add(AUTHORSHIP);
		return sealed;
	}

	private Batch5cHeldout() {
	}

	/** The current {@code v3} template must be the frozen one (plan section 5.3, step 5). */
	static void requireFrozenV3(Freeze freeze) {
		if (freeze.v3Sha256() == null) {
			throw new IllegalStateException("Batch 5C refuses: the v3 prompt is not frozen yet (plan section 5.3, "
					+ "step 5); nothing was sent");
		}
		if (!freeze.v3Sha256().equals(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3))) {
			throw new IllegalStateException("Batch 5C refuses: the v3 prompt does not match its frozen SHA-256; "
					+ "nothing was sent");
		}
	}

	/** P2 tunes {@code v3}; once it is frozen, P2 has ended (plan section 5.3, step 5). */
	static void requireNotFrozen(Freeze freeze) {
		if (freeze.v3Sha256() != null) {
			throw new IllegalStateException("Batch 5C refuses: v3 is frozen, so P2 tuning has ended (plan section 5.3, "
					+ "step 5); nothing was sent");
		}
	}

	/**
	 * Checks the revealed folder against the committed manifests, then
	 * imports and validates the cases and the authorship record.
	 *
	 * @return the 24 held-out cases
	 */
	static List<Batch5cCase> verifiedCases(Freeze freeze) throws IOException {
		List<String> problems = verifyFiles(freeze);
		if (!problems.isEmpty()) {
			throw new IllegalStateException("Batch 5C refuses the held-out set; nothing was sent: "
					+ String.join("; ", problems));
		}
		Batch5cCaseImporter.Result result = new Batch5cCaseImporter().importDirectory(freeze.heldoutDir(),
				Batch5cCaseImporter.Kind.HELDOUT);
		List<String> errors = new ArrayList<>();
		result.errors().forEach(p -> errors.add(p.toString()));
		Batch5cCaseImporter.checkAuthorship(Files.readString(freeze.heldoutDir().resolve(AUTHORSHIP),
				StandardCharsets.UTF_8), result.cases()).forEach(p -> errors.add(p.toString()));
		if (!errors.isEmpty() || result.cases().size() != Batch5cProtocol.HELDOUT_CASES) {
			throw new IllegalStateException("Batch 5C refuses the held-out set (" + errors.size()
					+ " validation errors); nothing was sent: " + String.join("; ", errors));
		}
		return result.cases();
	}

	/** Every way the revealed files can differ from what was committed. Names only. */
	static List<String> verifyFiles(Freeze freeze) throws IOException {
		List<String> problems = verifyCommitment(freeze);
		if (!problems.isEmpty()) {
			return problems;
		}
		Path committed = freeze.committedDir().resolve(MANIFEST);
		Map<String, String> expected = parse(Files.readString(committed, StandardCharsets.UTF_8), problems, MANIFEST);
		Set<String> allowed = new TreeSet<>(sealedNames());
		allowed.addAll(ALSO_ALLOWED);
		Map<String, String> secondExpected = Map.of();
		if (freeze.secondLabelsManifestSha256() != null) {
			Path secondCommitted = freeze.committedDir().resolve(SECOND_LABELS_MANIFEST);
			secondExpected = parse(Files.readString(secondCommitted, StandardCharsets.UTF_8), problems,
					SECOND_LABELS_MANIFEST);
			if (!sameBytes(secondCommitted, freeze.heldoutDir().resolve(SECOND_LABELS_MANIFEST))) {
				problems.add("the revealed " + SECOND_LABELS_MANIFEST + " differs from the committed one");
			}
			allowed.add(SECOND_LABELS);
			allowed.add(SECOND_LABELS_MANIFEST);
		}
		Set<String> present = new TreeSet<>();
		try (Stream<Path> listing = Files.list(freeze.heldoutDir())) {
			for (Path file : listing.toList()) {
				String name = file.getFileName().toString();
				present.add(name);
				if (!regular(file)) {
					problems.add(name + " is not a regular file");
				}
			}
		}
		Set<String> extra = new TreeSet<>(present);
		extra.removeAll(allowed);
		if (!extra.isEmpty()) {
			problems.add("unexpected files in the held-out folder: " + extra);
		}
		if (!sameBytes(committed, freeze.heldoutDir().resolve(MANIFEST))) {
			problems.add("the revealed " + MANIFEST + " differs from the committed one");
		}
		Map<String, String> all = new LinkedHashMap<>(expected);
		all.putAll(secondExpected);
		all.forEach((name, hash) -> {
			Path file = freeze.heldoutDir().resolve(name);
			try {
				if (!regular(file)) {
					problems.add(name + " is missing");
				} else if (!hash.equals(sha256(Files.readAllBytes(file)))) {
					problems.add(name + " differs from the manifest");
				}
			} catch (IOException e) {
				problems.add(name + " could not be read");
			}
		});
		return problems;
	}

	/**
	 * Plan section 5.3, step 7: shared word sequences between the held-out
	 * cases and the {@code v3} prompt or the development cases.
	 */
	static List<Batch5cCaseImporter.LeakHit> leakCheck(List<Batch5cCase> heldout, List<Batch5cCase> development) {
		Map<String, String> held = new TreeMap<>();
		heldout.forEach(c -> held.put(c.id(), c.input().job() + "\n" + c.input().resume()));
		Map<String, String> others = new TreeMap<>();
		others.put("v3-prompt", AnalysisTestSupport.systemPromptTemplate(GroundedAnalysisGenerator.PROMPT_V3));
		development.forEach(c -> others.put(c.id(), c.input().job() + "\n" + c.input().resume()));
		return Batch5cCaseImporter.leaks(held, others, Batch5cProtocol.LEAK_WORDS);
	}

	private static Map<String, String> parse(String manifest, List<String> problems, String name) {
		Map<String, String> entries = new TreeMap<>();
		for (String line : manifest.split("\n")) {
			if (line.isBlank()) {
				continue;
			}
			Matcher matcher = MANIFEST_LINE.matcher(line.strip());
			if (!matcher.matches() || entries.put(matcher.group(2), matcher.group(1)) != null) {
				problems.add(name + " has a line that is not '<sha256>  <file name>', or a file listed twice");
			}
		}
		return entries;
	}

	private static boolean regular(Path file) {
		return Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS);
	}

	private static boolean sameBytes(Path a, Path b) throws IOException {
		return regular(a) && regular(b) && java.util.Arrays.equals(Files.readAllBytes(a), Files.readAllBytes(b));
	}

	static String sha256(byte[] bytes) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
