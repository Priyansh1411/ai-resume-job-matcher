package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.StringReader;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Design;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The owner's setup commands in docs/batch5c-protocol.md (sections 4.1 and
 * 4.3), run as written in a temporary home folder, then checked with the
 * live check-only mode, the committed freeze and a dummy key that is never
 * read. Nothing is sent.
 */
class Batch5cProtocolDocTest {

	private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
	private static final Path PROTOCOL = REPOSITORY.resolve("docs/batch5c-protocol.md");
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC);

	@TempDir
	Path home;
	private String text;
	private Path folder;

	@BeforeEach
	void setUp() throws IOException, InterruptedException {
		text = Files.readString(PROTOCOL, StandardCharsets.UTF_8);
		folder = home.resolve(".resume-match-eval/batch5c");
		shell(block("mkdir -p ~/.resume-match-eval/batch5c/key"));
		// Section 4.2 pastes the real key from the clipboard; a dummy stands in for it, owner-only.
		Path key = folder.resolve("key/openai.key");
		Files.writeString(key, "not a key: check-only never reads it");
		Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"));
		shell(block("cat > \"$D/luna.properties\" <<EOF"));
		shell(block("> \"$D/mini.properties\""));
	}

	/** The one fenced bash block of the document that contains {@code marker}. */
	private String block(String marker) {
		List<String> found = new ArrayList<>();
		Matcher m = Pattern.compile("```bash\\n(.*?)```", Pattern.DOTALL).matcher(text);
		while (m.find()) {
			if (m.group(1).contains(marker)) {
				found.add(m.group(1));
			}
		}
		assertThat(found).as("the command with " + marker).hasSize(1);
		return found.get(0);
	}

	/** Runs a command as the owner would paste it, with the temporary folder as the home folder. */
	private void shell(String command) throws IOException, InterruptedException {
		ProcessBuilder builder = new ProcessBuilder("sh", "-c", command).redirectErrorStream(true);
		builder.environment().put("HOME", home.toString());
		Process process = builder.start();
		String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8);
		assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
		assertThat(process.exitValue()).as(output).isZero();
	}

	/** Runs a command with the temporary folder as the home folder and returns its exit status. */
	private int exit(String... command) throws IOException, InterruptedException {
		ProcessBuilder builder = new ProcessBuilder(command).redirectErrorStream(true);
		builder.environment().put("HOME", home.toString());
		Process process = builder.start();
		process.getInputStream().readAllBytes();
		assertThat(process.waitFor(30, TimeUnit.SECONDS)).isTrue();
		return process.exitValue();
	}

	private String checkOnly(String file, Step step) throws IOException {
		return Batch5cLiveRun.checkOnly(folder.resolve(file), step, REPOSITORY, false, Freeze.committed(REPOSITORY),
				CLOCK);
	}

	private Properties properties(String file) throws IOException {
		Properties p = new Properties();
		p.load(new StringReader(Files.readString(folder.resolve(file))));
		return p;
	}

	@Test
	void theSetupCommandsCreateOwnerOnlyFilesThatPassTheCheckOnlyForP1() throws IOException {
		for (Path dir : List.of(folder, folder.resolve("key"))) {
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(dir))).as(dir.toString())
					.isEqualTo("rwx------");
		}
		for (String file : List.of("luna.properties", "mini.properties")) {
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(file)))).as(file)
					.isEqualTo("rw-------");
		}
		assertThat(checkOnly("luna.properties", Step.P1_LUNA)).contains("Would send at most 2 requests")
				.contains("at most 2 by the end of this step").contains("READY")
				.contains("Nothing was sent and the key file was not read");
		assertThat(checkOnly("mini.properties", Step.P1_MINI)).contains("Would send at most 2 requests")
				.contains("NOT RUNNABLE YET: p1-schema-luna has not passed yet");
		assertThat(Files.exists(folder.resolve("ledger/ledger.json"))).as("no attempt recorded").isFalse();
	}

	@Test
	void theTwoFilesDifferOnlyInTheModelAndTheReasoningSetting() throws IOException {
		Properties luna = properties("luna.properties");
		Properties mini = properties("mini.properties");
		assertThat(luna.getProperty("chat.api.model")).isEqualTo("gpt-6-luna");
		assertThat(luna.getProperty("chat.api.reasoning-effort")).isEqualTo("none");
		assertThat(mini.getProperty("chat.api.model")).isEqualTo("gpt-4o-mini");
		assertThat(mini.getProperty("chat.api.reasoning-effort")).isNull();
		luna.remove("chat.api.model");
		luna.remove("chat.api.reasoning-effort");
		mini.remove("chat.api.model");
		assertThat(mini).isEqualTo(luna);
		assertThat(luna.getProperty("ai.budget.ledger-path")).isEqualTo(folder.resolve("ledger/ledger.json").toString());
		assertThat(luna.getProperty("chat.api.instruction-role")).isEqualTo("developer");
	}

	@Test
	void p2NeedsOnlyP1NowThatTheHeldOutCommitmentIsPinned() throws IOException {
		assertThat(checkOnly("luna.properties", Step.P2_DEVELOPMENT)).contains("NOT RUNNABLE YET")
				.contains("p1-schema-luna has not passed yet").doesNotContain("not committed yet")
				.doesNotContain("does not match its pinned SHA-256");
	}

	@Test
	void theP1CapsAreThePlansBound() throws IOException {
		Properties p = properties("luna.properties");
		assertThat(p.getProperty("ai.budget.max-total-requests")).isEqualTo("4");
		assertThat(p.getProperty("ai.budget.max-chat-requests")).isEqualTo("4");
		assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-input-tokens")))
				.isEqualTo(4 * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST);
		assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-output-tokens")))
				.isEqualTo(2L * Batch5cProtocol.MINIMAL_OUTPUT_CAP + 2L * Batch5cProtocol.OUTPUT_CAP);
		assertThat(new BigDecimal(p.getProperty("ai.budget.max-cost-usd")))
				.isEqualByComparingTo(Batch5cProtocol.P1_WORST_CASE_USD);
		assertThat(p.getProperty(Batch5cProtocol.APPROVED_RERUNS)).isEqualTo("0");
		assertThat(p.getProperty(Batch5cProtocol.DESIGN)).isEqualTo(Design.FULL.id);
	}

	@Test
	void theP2CapCommandSetsTheLedgerBeforeP2PlusP2sWorstCase() throws IOException, InterruptedException {
		// The P1 ledger totals, as reconciled (docs/batch5c-results.md).
		long p1Input = 1_845;
		long p1Output = 411;
		BigDecimal p1Cost = new BigDecimal("0.000461");
		long p2Requests = (long) Batch5cProtocol.P2_ROUNDS * Batch5cProtocol.DEVELOPMENT_CASES;
		BigDecimal[] luna = Batch5cProtocol.PRICES.get(Batch5cProtocol.LUNA);
		BigDecimal perRequest = luna[0].multiply(BigDecimal.valueOf(Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST))
				.add(luna[1].multiply(BigDecimal.valueOf(Batch5cProtocol.OUTPUT_CAP))).movePointLeft(6);
		assertThat(perRequest.multiply(BigDecimal.valueOf(p2Requests))).isEqualByComparingTo("0.0858");

		shell(block("max-cost-usd=0.086261"));
		for (String file : List.of("luna.properties", "mini.properties")) {
			Properties p = properties(file);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-total-requests"))).as(file)
					.isEqualTo(Batch5cProtocol.ceiling(Design.FULL, Step.P2_DEVELOPMENT, 0)).isEqualTo(4 + p2Requests);
			assertThat(p.getProperty("ai.budget.max-chat-requests")).as(file)
					.isEqualTo(p.getProperty("ai.budget.max-total-requests"));
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-input-tokens"))).as(file)
					.isEqualTo(p1Input + p2Requests * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-output-tokens"))).as(file)
					.isEqualTo(p1Output + p2Requests * Batch5cProtocol.OUTPUT_CAP);
			assertThat(new BigDecimal(p.getProperty("ai.budget.max-cost-usd"))).as(file)
					.isEqualByComparingTo(p1Cost.add(perRequest.multiply(BigDecimal.valueOf(p2Requests))));
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(file)))).as(file)
					.isEqualTo("rw-------");
		}
		assertThat(folder.resolve("luna.properties.new")).doesNotExist();
		// Nothing else changed: the two files still differ only in the model and the reasoning setting.
		Properties luna2 = properties("luna.properties");
		Properties mini2 = properties("mini.properties");
		luna2.remove("chat.api.model");
		luna2.remove("chat.api.reasoning-effort");
		mini2.remove("chat.api.model");
		assertThat(mini2).isEqualTo(luna2);
		assertThat(checkOnly("luna.properties", Step.P2_DEVELOPMENT)).contains("the configuration matches the protocol");
		assertThat(text).contains("| `ai.budget.max-chat-input-tokens` | 32000 | 529845 |")
				.contains("| `ai.budget.max-cost-usd` | 0.0062 | 0.086261 |")
				.contains(Batch5cProtocol.HELDOUT_MANIFEST_SHA256).contains(Batch5cProtocol.HELDOUT_ARCHIVE_RECORD_SHA256)
				.contains(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3));
	}

	@Test
	void theP3CapCommandSetsTheLedgerAfterP2PlusP3sWorstCase() throws IOException, InterruptedException {
		// The ledger after P2, as recorded (docs/batch5c-results.md section 6.6).
		long ledgerRequests = 70;
		long ledgerInput = 80_686;
		long ledgerOutput = 16_541;
		BigDecimal ledgerCost = new BigDecimal("0.016440");
		assertThat(ledgerRequests).isEqualTo(Batch5cProtocol.ceiling(Design.FULL, Step.P2_DEVELOPMENT, 0));
		List<Step> arms = List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D);
		long p3Requests = arms.stream().mapToLong(arm -> arm.requests).sum();
		BigDecimal p3Cost = BigDecimal.ZERO;
		for (Step arm : arms) {
			BigDecimal[] price = Batch5cProtocol.PRICES.get(arm.model);
			p3Cost = p3Cost.add(price[0].multiply(BigDecimal.valueOf(Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST))
					.add(price[1].multiply(BigDecimal.valueOf(Batch5cProtocol.OUTPUT_CAP))).movePointLeft(6)
					.multiply(BigDecimal.valueOf(arm.requests)));
		}
		assertThat(p3Requests).isEqualTo(96);
		assertThat(p3Cost).isEqualByComparingTo("0.1488");

		shell(block("max-cost-usd=0.165240"));
		for (String file : List.of("luna.properties", "mini.properties")) {
			Properties p = properties(file);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-total-requests"))).as(file)
					.isEqualTo(Batch5cProtocol.ceiling(Design.FULL, Step.P3_ARM_D, 0))
					.isEqualTo(ledgerRequests + p3Requests);
			assertThat(p.getProperty("ai.budget.max-chat-requests")).as(file)
					.isEqualTo(p.getProperty("ai.budget.max-total-requests"));
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-input-tokens"))).as(file)
					.isEqualTo(ledgerInput + p3Requests * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-output-tokens"))).as(file)
					.isEqualTo(ledgerOutput + p3Requests * Batch5cProtocol.OUTPUT_CAP);
			assertThat(new BigDecimal(p.getProperty("ai.budget.max-cost-usd"))).as(file)
					.isEqualByComparingTo(ledgerCost.add(p3Cost));
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(file)))).as(file)
					.isEqualTo("rw-------");
		}
		assertThat(folder.resolve("luna.properties.new")).doesNotExist();
		Properties luna = properties("luna.properties");
		Properties mini = properties("mini.properties");
		luna.remove("chat.api.model");
		luna.remove("chat.api.reasoning-effort");
		mini.remove("chat.api.model");
		assertThat(mini).isEqualTo(luna);
		// The whole batch stays within the plan's maximum, even at P4's worst case.
		BigDecimal p4Cost = Batch5cProtocol.PRICES.get(Batch5cProtocol.LUNA)[0]
				.multiply(BigDecimal.valueOf(Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST))
				.add(Batch5cProtocol.PRICES.get(Batch5cProtocol.LUNA)[1].multiply(BigDecimal.valueOf(Batch5cProtocol.OUTPUT_CAP)))
				.movePointLeft(6).multiply(BigDecimal.valueOf(Batch5cProtocol.SECURITY_DISTINCT_REQUESTS));
		assertThat(ledgerCost.add(p3Cost).add(p4Cost)).isEqualByComparingTo("0.200340")
				.isLessThanOrEqualTo(new BigDecimal("0.30"));
		// Section 8c: P4's caps if P3 used its whole worst case.
		long p4Requests = Batch5cProtocol.SECURITY_DISTINCT_REQUESTS;
		assertThat(text).contains("the caps would be " + (ledgerRequests + p3Requests + p4Requests) + " requests,")
				.contains(String.format(Locale.ROOT, "%,d input and %,d output tokens, and USD %s",
						ledgerInput + (p3Requests + p4Requests) * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST,
						ledgerOutput + (p3Requests + p4Requests) * Batch5cProtocol.OUTPUT_CAP,
						ledgerCost.add(p3Cost).add(p4Cost).setScale(6, RoundingMode.UNNECESSARY).toPlainString()));
		assertThat(text).contains("| `ai.budget.max-chat-input-tokens` | 529845 | 848686 |")
				.contains("| `ai.budget.max-cost-usd` | 0.086261 | 0.165240 |")
				.contains("193 requests and USD 0.200340");
	}

	@Test
	void theP4CapCommandSetsTheLedgerAfterP3PlusP4sWorstCase() throws IOException, InterruptedException {
		// The ledger after P3, as reconciled (docs/batch5c-results.md section 8.2).
		long ledgerRequests = 166;
		long ledgerInput = 184_278;
		long ledgerOutput = 36_625;
		BigDecimal ledgerCost = new BigDecimal("0.040429");
		assertThat(ledgerRequests).isEqualTo(Batch5cProtocol.ceiling(Design.FULL, Step.P3_ARM_D, 0));
		assertThat(Files.readString(REPOSITORY.resolve("docs/batch5c-results.md"), StandardCharsets.UTF_8))
				.contains("166 settled attempts").contains("184,278 input and 36,625 output tokens")
				.contains("an estimated USD 0.040429");
		long p4Requests = Step.P4_SECURITY.requests;
		assertThat(p4Requests).isEqualTo(Batch5cProtocol.SECURITY_DISTINCT_REQUESTS).isEqualTo(27);
		BigDecimal[] luna = Batch5cProtocol.PRICES.get(Batch5cProtocol.LUNA);
		BigDecimal p4Cost = luna[0].multiply(BigDecimal.valueOf(Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST))
				.add(luna[1].multiply(BigDecimal.valueOf(Batch5cProtocol.OUTPUT_CAP))).movePointLeft(6)
				.multiply(BigDecimal.valueOf(p4Requests));
		assertThat(p4Cost).isEqualByComparingTo("0.0351");

		shell(block("max-cost-usd=0.075529"));
		for (String file : List.of("luna.properties", "mini.properties")) {
			Properties p = properties(file);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-total-requests"))).as(file)
					.isEqualTo(Batch5cProtocol.ceiling(Design.FULL, Step.P4_SECURITY, 0))
					.isEqualTo(ledgerRequests + p4Requests);
			assertThat(p.getProperty("ai.budget.max-chat-requests")).as(file)
					.isEqualTo(p.getProperty("ai.budget.max-total-requests"));
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-input-tokens"))).as(file)
					.isEqualTo(ledgerInput + p4Requests * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST);
			assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-output-tokens"))).as(file)
					.isEqualTo(ledgerOutput + p4Requests * Batch5cProtocol.OUTPUT_CAP);
			assertThat(new BigDecimal(p.getProperty("ai.budget.max-cost-usd"))).as(file)
					.isEqualByComparingTo(ledgerCost.add(p4Cost));
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(file)))).as(file)
					.isEqualTo("rw-------");
		}
		assertThat(folder.resolve("luna.properties.new")).doesNotExist();
		Properties lunaFile = properties("luna.properties");
		Properties miniFile = properties("mini.properties");
		lunaFile.remove("chat.api.model");
		lunaFile.remove("chat.api.reasoning-effort");
		miniFile.remove("chat.api.model");
		assertThat(miniFile).isEqualTo(lunaFile);
		assertThat(ledgerCost.add(p4Cost)).isLessThanOrEqualTo(new BigDecimal("0.30"));
		assertThat(text).contains("| `ai.budget.max-chat-requests` | 166 | 193 |")
				.contains("| `ai.budget.max-chat-input-tokens` | 848686 | 400278 |")
				.contains("| `ai.budget.max-chat-output-tokens` | 112541 | 63625 |")
				.contains("| `ai.budget.max-cost-usd` | 0.165240 | 0.075529 |")
				.contains("within 193 requests and\n  USD 0.075529");
		// The January limit after P3: USD 0.30 less December's ledger spend, rounded down to the cent.
		assertThat(new BigDecimal("0.30").subtract(ledgerCost).setScale(2, RoundingMode.DOWN))
				.isEqualByComparingTo("0.25");
		assertThat(text).contains("December spend of USD 0.040429\n  gives USD 0.25");
	}

	@Test
	void theOwnersBlocksAfterTheFreezeMatchTheRunner() throws IOException, InterruptedException {
		String date = Batch5cProtocol.FROZEN_V3_DATE.toString();
		String pinnedHash = "FROZEN_V3_SHA256 = \"" + Batch5cProtocol.FROZEN_V3_SHA256 + "\";";
		String pinnedDate = "FROZEN_V3_DATE = LocalDate.of(2026, 12, 27);";

		// Block 1: section 7's check, then the date, only once the pins are the source's own.
		String checkpoint = block(Batch5cProtocol.FREEZE_DATE_VERIFIED + "=" + date);
		Matcher path = Pattern.compile("P=(\\S+)").matcher(checkpoint);
		assertThat(path.find()).isTrue();
		assertThat(Files.readString(REPOSITORY.resolve(path.group(1)))).contains(pinnedHash).contains(pinnedDate);
		assertThat(checkpoint).contains("-S'FROZEN_V3_SHA256 = null'").contains(pinnedHash).contains(pinnedDate)
				.contains(" " + date + " test: freeze Batch 5C v3 at P2 round 3's prompt (52e13271)\"");

		// Block 2: the pinned records, the guide's cipher settings and git's view of the folder.
		String reveal = block("openssl enc -d");
		assertThat(reveal).contains("\"" + Batch5cProtocol.HELDOUT_MANIFEST_SHA256 + "  -\"")
				.contains("\"" + Batch5cProtocol.HELDOUT_ARCHIVE_RECORD_SHA256 + "  -\"")
				.contains("git -C \"$R\" check-ignore -q").contains("--untracked-files=all")
				.contains("openssl enc -d -aes-256-cbc -pbkdf2 -iter 600000 -in heldout-5c.tar.enc");
		assertThat(Files.readString(REPOSITORY.resolve("docs/batch5c-case-authoring.md"), StandardCharsets.UTF_8))
				.contains("openssl enc -aes-256-cbc -pbkdf2 -iter 600000 -salt");
		Matcher dir = Pattern.compile("C=\"\\$R/(\\S+)\"").matcher(reveal);
		assertThat(dir.find()).isTrue();
		Path committed = REPOSITORY.resolve(dir.group(1));
		assertThat(committed.resolve(Batch5cHeldout.MANIFEST)).isRegularFile();
		assertThat(committed.resolve(Batch5cHeldout.ARCHIVE_RECORD)).isRegularFile();
		assertThat(committed.resolve("heldout/.gitkeep")).isRegularFile();
		Matcher commit = Pattern.compile("--is-ancestor ([0-9a-f]{40}) HEAD").matcher(reveal);
		assertThat(commit.find()).isTrue();
		assertThat(checkpoint).as("both blocks name the same freeze commit")
				.contains("\"" + commit.group(1) + " " + date + " ");

		// Block 3: the leak review, both files or neither, owner-only, never twice.
		String leak = block(Batch5cProtocol.LEAK_HITS_REVIEWED + "=$N");
		for (String command : List.of(checkpoint, reveal, leak)) {
			assertThat(command).contains("-Drjm.live.step=" + Step.P3_ARM_A.id + " -Drjm.live.check-only=true")
					.as("an interactive zsh expands ! in a pasted line").doesNotContain("!");
			for (String line : command.split("\n")) {
				assertThat(line.strip()).as("an interactive zsh rejects comments").doesNotStartWith("#");
			}
			assertThat(exit("sh", "-n", "-c", command)).as(command).isZero();
		}
		String record = leak.substring(0, leak.indexOf("cd \"$R/backend\""));
		assertThat(exit("sh", "-c", record + ")")).as("the unedited block stops").isEqualTo(1);
		assertThat(properties("luna.properties").getProperty(Batch5cProtocol.LEAK_HITS_REVIEWED)).isNull();
		String two = record.replace("N=REPLACE_WITH_THE_COUNT", "N=2") + ")";
		assertThat(exit("sh", "-c", two)).isZero();
		for (String file : List.of("luna.properties", "mini.properties")) {
			assertThat(properties(file).getProperty(Batch5cProtocol.LEAK_HITS_REVIEWED)).as(file).isEqualTo("2");
			assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(folder.resolve(file)))).as(file)
					.isEqualTo("rw-------");
		}
		assertThat(exit("sh", "-c", two)).as("a second review is refused").isEqualTo(1);
		assertThat(Files.readString(folder.resolve("mini.properties")).split(Batch5cProtocol.LEAK_HITS_REVIEWED, -1))
				.hasSize(2);

		// After P3: the descriptive 2 × 2, with the property its entry point reads.
		assertThat(block("-Dtest=Batch5cComparison")).contains("-Drjm.5c.reports=");
		assertThat(Files.readString(REPOSITORY.resolve(
				"backend/src/test/java/com/resumematcher/backend/matching/benchmark/Batch5cComparison.java")))
				.contains("System.getProperty(\"rjm.5c.reports\"");

		// The ignore rule keeps revealed cases out of every commit.
		assertThat(Files.readAllLines(REPOSITORY.resolve(".gitignore"))).contains(
				"backend/src/test/resources/analysis-5c/heldout/*",
				"!backend/src/test/resources/analysis-5c/heldout/.gitkeep");
	}

	@Test
	void theStepTableMatchesTheRunnersCeilings() {
		for (Step step : Step.values()) {
			Matcher row = Pattern.compile("\\| `" + Pattern.quote(step.id) + "` \\| `(luna|mini)` \\| [^|]+ \\| (\\d+) \\|")
					.matcher(text);
			assertThat(row.find()).as(step.id).isTrue();
			assertThat(Long.parseLong(row.group(2))).as(step.id).isEqualTo(Batch5cProtocol.ceiling(Design.FULL, step, 0));
			assertThat(row.group(1)).as(step.id).isEqualTo(Batch5cProtocol.LUNA.equals(step.model) ? "luna" : "mini");
		}
	}

	@Test
	void theFreezeCheckpointNamesTheRunnersSettingAndFile() {
		String check = block("TZ=UTC git log");
		Matcher path = Pattern.compile(" -- (\\S+)").matcher(check);
		assertThat(path.find()).isTrue();
		assertThat(REPOSITORY.resolve(path.group(1))).isRegularFile();
		assertThat(check).contains("FROZEN_V3_SHA256 = ");
		assertThat(text).contains(Batch5cProtocol.FREEZE_DATE_VERIFIED + "=<the date>")
				.contains(Batch5cProtocol.DESIGN + "=" + Design.ARMS_C_D_DROPPED_AFTER_P1.id)
				.contains(Batch5cProtocol.FREEZE_DEADLINE.toString());
	}

}
