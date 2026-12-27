package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Design;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * R6: the Batch 5C limits, checked offline. Every refusal names the settings
 * outside the protocol and sends nothing.
 */
class Batch5cProtocolTest {

	private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
	private static final LedgerBudgetGuard.Totals EMPTY = new LedgerBudgetGuard.Totals(0, 0, 0, 0, 0, 0, 0, 0);
	private static final Batch5cProtocol.LedgerView NO_ATTEMPTS = new Batch5cProtocol.LedgerView(Map.of(), Map.of());
	private static final Batch5cProgress.State NOTHING_YET = Batch5cProgress.State.empty();
	private static final LocalDate DAY = LocalDate.of(2026, 12, 27);
	private static final String V3 = "a".repeat(64);
	private static final String NOW = "2026-12-27T12:00:00Z";

	@TempDir
	Path temp;

	@Test
	void theCeilingsAreThePlansTable() {
		assertThat(Design.FULL.ceilings).containsExactly(4, 70, 166, 193);
		assertThat(Design.ARMS_C_D_DROPPED_AFTER_P1.ceilings).containsExactly(4, 70, 118, 145);
		assertThat(Design.FALLBACK.ceilings).containsExactly(2, 68, 116, 143);
		assertThat(Design.FULL.maxRequests).isEqualTo(200);
		assertThat(Design.FULL.maxCostUsd).isEqualByComparingTo("0.30");
		assertThat(Design.FALLBACK.maxRequests).isEqualTo(150);
		assertThat(Design.FALLBACK.maxCostUsd).isEqualByComparingTo("0.20");
		assertThat(Design.FALLBACK.maxInputTokens).isEqualTo(1_200_000);
		assertThat(Design.FALLBACK.maxOutputTokens).isEqualTo(150_000);
		for (Design d : Design.values()) {
			// The 7 spare requests always fit under the cap.
			assertThat(d.ceilings[3] + Batch5cProtocol.MAX_SPARES).isLessThanOrEqualTo(d.maxRequests);
		}
	}

	@Test
	void eachStepsCeilingFollowsFromThePlannedRequests() {
		assertThat(Arrays.stream(Step.values()).mapToLong(s -> Batch5cProtocol.ceiling(Design.FULL, s, 0)))
				.containsExactly(2L, 4L, 70L, 94L, 118L, 142L, 166L, 193L);
		assertThat(Batch5cProtocol.ceiling(Design.FALLBACK, Step.P2_DEVELOPMENT, 0)).isEqualTo(68);
		assertThat(Batch5cProtocol.ceiling(Design.FALLBACK, Step.P3_ARM_B, 0)).isEqualTo(116);
		assertThat(Batch5cProtocol.ceiling(Design.FULL, Step.P4_SECURITY, 7)).isEqualTo(200);
		long planned = 0;
		for (Step s : Step.values()) {
			planned += s.phase == Batch5cProtocol.Phase.P2 ? (long) s.requests * Batch5cProtocol.P2_ROUNDS : s.requests;
		}
		assertThat(planned).as("P1 4 + P2 66 + P3 96 + P4 27").isEqualTo(193);
	}

	@Test
	void theStepsUseTheirArmsModelAndPrompt() {
		assertThat(Step.P3_ARM_A.model).isEqualTo("gpt-6-luna");
		assertThat(Step.P3_ARM_A.promptVersion).isEqualTo(GroundedAnalysisGenerator.PROMPT_V2);
		assertThat(Step.P3_ARM_B.promptVersion).isEqualTo(GroundedAnalysisGenerator.PROMPT_V3);
		assertThat(Step.P3_ARM_C.model).isEqualTo("gpt-4o-mini");
		assertThat(Step.P3_ARM_D.promptVersion).isEqualTo(GroundedAnalysisGenerator.PROMPT_V3);
		assertThat(Arrays.stream(Step.values()).filter(Step::candidate)).containsExactly(Step.P3_ARM_B);
		assertThat(Step.P4_SECURITY.promptVersion).isEqualTo(GroundedAnalysisGenerator.PROMPT_V3);
		assertThat(Batch5cProtocol.allowed(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P3_ARM_C)).isFalse();
		assertThat(Batch5cProtocol.allowed(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P1_MINI)).isTrue();
		assertThat(Batch5cProtocol.allowed(Design.FALLBACK, Step.P1_MINI)).isFalse();
	}

	@Test
	void thePricesAreTheVerifiedOnes() {
		assertThat(Batch5cProtocol.PRICES.get("gpt-6-luna")).containsExactly(new BigDecimal("0.10"), new BigDecimal("0.50"));
		assertThat(Batch5cProtocol.PRICES.get("gpt-4o-mini")).containsExactly(new BigDecimal("0.15"),
				new BigDecimal("0.60"));
	}

	@Test
	void v3IsFrozenAtTheTestedRound3PromptBeforeTheDeadline() {
		// The owner approved freezing P2 round 3's prompt, as its execution report records it.
		String round3 = "52e13271286859029f6368b07cf963680147d8beb2b90ba4b34e70cbd400b502";
		assertThat(Batch5cProtocol.FROZEN_V3_SHA256).isEqualTo(round3)
				.isEqualTo(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3));
		assertThat(Batch5cProtocol.FROZEN_V3_DATE).isEqualTo(LocalDate.of(2026, 12, 27))
				.isBeforeOrEqualTo(Batch5cProtocol.FREEZE_DEADLINE);
		// No second labelling was done (the owner, 2026-12-25).
		assertThat(Batch5cProtocol.SECOND_LABELS_MANIFEST_SHA256).isNull();
	}

	@Test
	void theHeldOutCommitmentIsCommittedAndPinned() throws IOException {
		Path dir = Path.of("src/test/resources/analysis-5c");
		byte[] manifest = Files.readAllBytes(dir.resolve(Batch5cHeldout.MANIFEST));
		byte[] record = Files.readAllBytes(dir.resolve(Batch5cHeldout.ARCHIVE_RECORD));
		assertThat(Batch5cHeldout.sha256(manifest)).isEqualTo(Batch5cProtocol.HELDOUT_MANIFEST_SHA256);
		assertThat(Batch5cHeldout.sha256(record)).isEqualTo(Batch5cProtocol.HELDOUT_ARCHIVE_RECORD_SHA256);
		// Byte for byte what shasum writes: LF line ends, a final newline, two spaces, no carriage return.
		String text = new String(manifest, StandardCharsets.UTF_8);
		assertThat(text).endsWith("\n").doesNotContain("\r");
		List<String> names = new ArrayList<>();
		for (String line : text.split("\n")) {
			assertThat(line).matches("[0-9a-f]{64}  \\S+");
			names.add(line.substring(66));
		}
		List<String> expected = new ArrayList<>();
		for (int n = 1; n <= Batch5cProtocol.HELDOUT_CASES; n++) {
			expected.add(String.format("C%02d.md", n));
		}
		expected.add(Batch5cHeldout.AUTHORSHIP);
		assertThat(names).as("shasum's order: C01.md to C24.md, then authorship.md").isEqualTo(expected);
		assertThat(new String(record, StandardCharsets.UTF_8)).matches("[0-9a-f]{64}  heldout-5c\\.tar\\.enc\n");
		assertThat(Batch5cHeldout.verifyCommitment(Freeze.committed(Path.of("..").toAbsolutePath().normalize())))
				.as("P2's commitment check passes on the committed files").isEmpty();
	}

	@Test
	void theFreezeDateIsCommittedWithTheV3Hash() {
		assertThat(Batch5cProtocol.FROZEN_V3_DATE == null).as("FROZEN_V3_DATE and FROZEN_V3_SHA256 are set together")
				.isEqualTo(Batch5cProtocol.FROZEN_V3_SHA256 == null);
	}

	@Test
	void theFreezeCheckpointAppliesTheDeadline() {
		LocalDate deadline = LocalDate.of(2027, 1, 9);
		LocalDate late = deadline.plusDays(1);
		assertThat(Batch5cProtocol.FREEZE_DEADLINE).isEqualTo(deadline);
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, deadline, "2027-01-09", deadline)).isEmpty();
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, null, "", deadline)).singleElement().asString()
				.contains("the freeze date is not pinned yet");
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, deadline, "", deadline)).singleElement().asString()
				.contains(Batch5cProtocol.FREEZE_DATE_VERIFIED);
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, deadline, "2027-01-08", deadline)).singleElement()
				.asString().contains("does not record the owner's check");
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, deadline, "2027-01-09", deadline.minusDays(1)))
				.singleElement().asString().contains("is after today");
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FULL, late, "2027-01-10", late)).singleElement().asString()
				.contains("arms C and D are dropped").contains("full-cd-dropped");
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.ARMS_C_D_DROPPED_AFTER_P1, late, "2027-01-10", late))
				.isEmpty();
		assertThat(Batch5cProtocol.freezeCheckpoint(Design.FALLBACK, late, "2027-01-10", late)).isEmpty();
	}

	Map<String, String> live(String model) {
		Map<String, String> s = new LinkedHashMap<>();
		Path root = temp.resolve("batch5c");
		s.put("ai.live-evaluation", "true");
		s.put("ai.live.protocol", "batch5c");
		s.put("ai.live.batch5c.design", "full");
		s.put("ai.budget.enabled", "true");
		s.put("ai.budget.ledger-path", root.resolve("ledger/ledger.json").toString());
		s.put("ai.budget.max-embedding-requests", "0");
		s.put("ai.budget.max-embedding-input-tokens", "0");
		s.put("ai.budget.max-chat-requests", "200");
		s.put("ai.budget.max-total-requests", "200");
		s.put("ai.budget.max-chat-input-tokens", "1600000");
		s.put("ai.budget.max-chat-output-tokens", "200000");
		s.put("ai.budget.max-cost-usd", "0.30");
		s.put("ai.budget.allowed-base-urls", "https://api.openai.com/v1");
		s.put("ai.budget.priced-models", "gpt-6-luna,gpt-4o-mini");
		s.put("ai.budget.price.gpt-6-luna.input-usd-per-million", "0.10");
		s.put("ai.budget.price.gpt-6-luna.output-usd-per-million", "0.50");
		s.put("ai.budget.price.gpt-4o-mini.input-usd-per-million", "0.15");
		s.put("ai.budget.price.gpt-4o-mini.output-usd-per-million", "0.60");
		s.put("ai.live.key-file", root.resolve("key/openai.key").toString());
		s.put("ai.live.cache-dir", root.resolve("cache").toString());
		s.put("ai.live.report-dir", root.resolve("reports").toString());
		s.put("chat.api.base-url", "https://api.openai.com/v1");
		s.put("chat.api.model", model);
		s.put("chat.api.output-token-parameter", "max_completion_tokens");
		if ("gpt-6-luna".equals(model)) {
			s.put("chat.api.reasoning-effort", "none");
		}
		s.put("chat.api.instruction-role", "developer");
		s.put("chat.api.max-input-tokens", "8000");
		s.put("chat.api.max-output-tokens", "1000");
		s.put("analysis.response-format", "json_schema");
		return s;
	}

	private LiveEvaluationConfig config(Map<String, String> settings) throws IOException {
		Path key = Path.of(settings.get("ai.live.key-file"));
		Files.createDirectories(key.getParent());
		Files.writeString(key, "sk-test-not-a-real-key");
		Files.setPosixFilePermissions(key, java.nio.file.attribute.PosixFilePermissions.fromString("rw-------"));
		StringBuilder text = new StringBuilder();
		settings.forEach((k, v) -> text.append(k).append('=').append(v).append('\n'));
		Path file = Files.writeString(temp.resolve("live-" + settings.hashCode() + ".properties"), text,
				StandardCharsets.UTF_8);
		return LiveEvaluationConfig.loadForAnalysis(file, REPOSITORY);
	}

	private void refuses(Map<String, String> settings, Step step, LedgerBudgetGuard.Totals used,
			Batch5cProtocol.LedgerView view, long planned, String expected) throws IOException {
		refuses(settings, step, used, view, NOTHING_YET, planned, expected);
	}

	private void refuses(Map<String, String> settings, Step step, LedgerBudgetGuard.Totals used,
			Batch5cProtocol.LedgerView view, Batch5cProgress.State progress, long planned, String expected)
			throws IOException {
		LiveEvaluationConfig config = config(settings);
		assertThatThrownBy(() -> Batch5cProtocol.check(config, step, false, used, view, progress, planned))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("nothing was sent")
				.hasMessageContaining(expected);
	}

	@Test
	void theProtocolsLiveSettingsAreAccepted() throws IOException {
		Batch5cProtocol.check(config(live("gpt-6-luna")), Step.P1_LUNA, false, EMPTY, NO_ATTEMPTS, NOTHING_YET, 2);
		Batch5cProtocol.check(config(live("gpt-4o-mini")), Step.P1_MINI, false,
				new LedgerBudgetGuard.Totals(0, 0, 2, 1800, 20, 2, 300, 0), NO_ATTEMPTS, NOTHING_YET, 2);
	}

	@Test
	void gpt4oMiniUsesTheSameRequestShapeOrNotAtAll() throws IOException {
		// Plan section 6.2: arms C and D only with the request shape of arms A and B. A refusal of the
		// developer role in P1 drops them; the system role is never substituted (an owner decision).
		for (Step step : List.of(Step.P1_MINI, Step.P3_ARM_C, Step.P3_ARM_D)) {
			Map<String, String> mini = live("gpt-4o-mini");
			mini.put("chat.api.instruction-role", "system");
			refuses(mini, step, EMPTY, NO_ATTEMPTS, 2, "chat.api.instruction-role must be developer");
		}
	}

	@Test
	void eachSettingOutsideTheProtocolIsRefused() throws IOException {
		Object[][] cases = {
				{"chat.api.model", "gpt-4o-mini", "chat.api.model must be gpt-6-luna"},
				{"chat.api.base-url", "http://127.0.0.1:9/v1", "chat.api.base-url must be https://api.openai.com/v1"},
				{"analysis.response-format", "json_object", "analysis.response-format must be json_schema"},
				{"analysis.prompt-version", "v3", "remove analysis.prompt-version"},
				{"chat.api.reasoning-effort", "low", "chat.api.reasoning-effort must be none"},
				{"chat.api.instruction-role", "system", "chat.api.instruction-role must be developer"},
				{"chat.api.max-output-tokens", "2000", "chat.api.max-output-tokens must be 1000"},
				{"chat.api.max-input-tokens", "16000", "chat.api.max-input-tokens must be 8000"},
				{"ai.provider.max-attempts", "2", "ai.provider.max-attempts must be 1"},
				{"ai.budget.max-total-requests", "201", "ai.budget.max-total-requests must be at most 200"},
				{"ai.budget.max-cost-usd", "0.31", "ai.budget.max-cost-usd must be positive and at most 0.30"},
				{"ai.budget.max-chat-input-tokens", "1600001", "ai.budget.max-chat-input-tokens must be at most"},
				{"ai.budget.price.gpt-6-luna.output-usd-per-million", "0.40", "must be 0.50 (the verified price)"},
				{"ai.budget.priced-models", "gpt-6-luna", "ai.budget.priced-models must be exactly"},
				{"ai.live.batch5c.design", "everything", "must be one of full, full-cd-dropped, fallback"},
				{"ai.live.batch5c.approved-reruns", "8", "must be between 0 and 7"},
				{"embedding.api.model", "text-embedding-3-small", "sends no embedding requests"},
				{"ai.live.cache-dir", temp.resolve("batch5b/cache").toString(), "ai.live.cache-dir must be in a folder named batch5c"},
				{"ai.budget.ledger-path", REPOSITORY.resolve("target/batch5c/ledger.json").toString(),
						"outside the repository"},
		};
		for (Object[] c : cases) {
			Map<String, String> s = live("gpt-6-luna");
			s.put((String) c[0], (String) c[1]);
			refuses(s, Step.P1_LUNA, EMPTY, NO_ATTEMPTS, 2, (String) c[2]);
		}
	}

	@Test
	void theMiniArmsHaveTheirOwnSettings() throws IOException {
		Map<String, String> mini = live("gpt-4o-mini");
		mini.put("chat.api.reasoning-effort", "none");
		refuses(mini, Step.P1_MINI, EMPTY, NO_ATTEMPTS, 2, "must not be set for gpt-4o-mini");
	}

	@Test
	void theLedgerMustBeNewForP1AndSettledBeforeEveryStep() throws IOException {
		refuses(live("gpt-6-luna"), Step.P1_LUNA, new LedgerBudgetGuard.Totals(0, 0, 1, 900, 10, 1, 100, 0),
				NO_ATTEMPTS, 2, "needs a new, empty ledger");
		LedgerBudgetGuard.Totals unsettled = new LedgerBudgetGuard.Totals(0, 0, 5, 4500, 50, 5, 500, 1);
		refuses(live("gpt-6-luna"), Step.P2_DEVELOPMENT, unsettled, NO_ATTEMPTS, 22, "1 unsettled attempts");
		Map<String, String> reconciled = live("gpt-6-luna");
		reconciled.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		Batch5cProtocol.check(config(reconciled), Step.P2_DEVELOPMENT, false, unsettled, NO_ATTEMPTS, NOTHING_YET, 22);
		refuses(live("gpt-6-luna"), Step.P2_DEVELOPMENT, new LedgerBudgetGuard.Totals(1, 10, 3, 2700, 30, 4, 300, 0),
				NO_ATTEMPTS, 22, "not a Batch 5C ledger");
	}

	@Test
	void noStepMayUseALaterStepsRequests() throws IOException {
		LedgerBudgetGuard.Totals afterP2 = new LedgerBudgetGuard.Totals(0, 0, 70, 63000, 7000, 70, 9000, 0);
		refuses(live("gpt-6-luna"), Step.P2_DEVELOPMENT, afterP2, NO_ATTEMPTS, 1,
				"at most 70 are allowed by the end of the p2-development step");
		Batch5cProtocol.check(config(live("gpt-6-luna")), Step.P3_ARM_A, false, afterP2, NO_ATTEMPTS, NOTHING_YET, 24);
		refuses(live("gpt-6-luna"), Step.P3_ARM_A, afterP2, NO_ATTEMPTS, 25, "at most 94");
		Map<String, String> spare = live("gpt-6-luna");
		spare.put(Batch5cProtocol.APPROVED_RERUNS, "1");
		// A spare request needs a recorded temporary error to follow.
		refuses(spare, Step.P3_ARM_A, afterP2, NO_ATTEMPTS, NOTHING_YET, 25, "the recorded temporary errors allow 0");
		Batch5cProgress.State oneTemporaryError = NOTHING_YET.withOutcome(Step.P2_DEVELOPMENT, 22, 1, true, null,
				null, "developer", "full", NOW);
		Batch5cProtocol.check(config(spare), Step.P3_ARM_A, false, afterP2, NO_ATTEMPTS, oneTemporaryError, 25);
	}

	@Test
	void theRerunAllowanceFollowsTheRecordedTemporaryErrors() {
		Batch5cProgress.State p = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 1, false, false, null, "developer", "full", NOW)
				.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW)
				.withOutcome(Step.P2_DEVELOPMENT, 24, 2, true, null, null, "developer", "full", NOW);
		assertThat(p.rerunAllowance()).as("P1 resends both checks: 2 per error; others 1 per error").isEqualTo(4);
		assertThat(p.step(Step.P1_LUNA).runs()).isEqualTo(2);
		assertThat(p.step(Step.P1_LUNA).requests()).isEqualTo(4);
		assertThat(p.requests()).isEqualTo(28);
	}

	@Test
	void aProgressRecordAheadOfTheLedgerIsRefused() throws IOException {
		Batch5cProgress.State p = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW);
		refuses(live("gpt-4o-mini"), Step.P1_MINI, EMPTY, NO_ATTEMPTS, p, 2, "more requests than the ledger");
	}

	@Test
	void aP1RerunMayFollowItsOwnAttemptsButANewBatchNeedsAnEmptyLedger() throws IOException {
		LedgerBudgetGuard.Totals afterFirst = new LedgerBudgetGuard.Totals(0, 0, 2, 1800, 20, 2, 300, 0);
		Batch5cProgress.State failed = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 1, false, false, null, "developer", "full", NOW);
		Map<String, String> approved = live("gpt-6-luna");
		approved.put(Batch5cProtocol.APPROVED_RERUNS, "2");
		Batch5cProtocol.check(config(approved), Step.P1_LUNA, false, afterFirst, NO_ATTEMPTS, failed, 2);
		refuses(approved, Step.P1_LUNA, afterFirst, NO_ATTEMPTS, NOTHING_YET, 2, "needs a new, empty ledger");
	}

	@Test
	void theOrderOfThePhasesIsThePlans() {
		Batch5cProgress.State p1 = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW)
				.withOutcome(Step.P1_MINI, 2, 0, true, true, null, "developer", "full", NOW);
		Batch5cProgress.State p2 = p1.withRound(V3, NOW).withOutcome(Step.P2_DEVELOPMENT, 22, 0, true, null,
				null, "developer", "full", NOW);
		Batch5cProgress.State abc = p2.withOutcome(Step.P3_ARM_A, 24, 0, true, null, null, "developer", "full", NOW)
				.withOutcome(Step.P3_ARM_B, 24, 0, true, null, null, "developer", "full", NOW)
				.withOutcome(Step.P3_ARM_C, 24, 0, true, null, null, "developer", "full", NOW);
		Batch5cProgress.State all = abc.withOutcome(Step.P3_ARM_D, 24, 0, true, null, null, "developer", "full", NOW);

		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P1_LUNA, NOTHING_YET, V3, DAY)).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P1_MINI, p1, V3, DAY))
				.containsExactly("p1-schema-mini has already passed; it is not run again");
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P2_DEVELOPMENT, p1, V3, DAY)).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_A, p2, V3, DAY)).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P4_SECURITY, abc, V3, DAY))
				.containsExactly("p3-arm-d has not completed yet");
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P4_SECURITY, all, V3, DAY)).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P4_SECURITY,
				p2.withOutcome(Step.P3_ARM_A, 24, 0, true, null, null, "developer", "full", NOW)
						.withOutcome(Step.P3_ARM_B, 24, 0, true, null, null, "developer", "full", NOW), V3, DAY)).isEmpty();
		// The arms run on one day, and arms C and D by 2027-01-10.
		String lastDay = "2027-01-10T09:00:00Z";
		Batch5cProgress.State late = p2.withOutcome(Step.P3_ARM_A, 24, 0, true, null, null, "developer", "full", lastDay)
				.withOutcome(Step.P3_ARM_B, 24, 0, true, null, null, "developer", "full", lastDay)
				.withOutcome(Step.P3_ARM_C, 24, 0, true, null, null, "developer", "full", lastDay);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_D, late, V3, LocalDate.of(2027, 1, 10))).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_D, late, V3, LocalDate.of(2027, 1, 11)))
				.containsExactlyInAnyOrder("arms C and D run only by 2027-01-10 (plan section 10)",
						"the arms run on the same day (plan section 6.3): arm A finished on 2027-01-10 (UTC), today is "
								+ "2027-01-11");
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_B, abc, V3, DAY.plusDays(1)))
				.containsExactly("the arms run on the same day (plan section 6.3): arm A finished on 2026-12-27 (UTC), "
						+ "today is 2026-12-28");
		// The fallback design has no gpt-4o-mini check: P2 follows p1-schema-luna alone.
		Batch5cProgress.State lunaOnly = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer",
				"fallback", NOW);
		assertThat(Batch5cProtocol.sequence(Design.FALLBACK, Step.P2_DEVELOPMENT, lunaOnly, V3, DAY)).isEmpty();
		Batch5cProgress.State fullLunaOnly = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer",
				"full", NOW);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P2_DEVELOPMENT, fullLunaOnly, V3, DAY))
				.containsExactly("p1-schema-mini has not run yet (the full design checks gpt-4o-mini in P1)");
		// An incomplete arm blocks the next one.
		Batch5cProgress.State aStopped = p2.withOutcome(Step.P3_ARM_A, 3, 2, false, null, null, "developer", "full", NOW);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_B, aStopped, V3, DAY))
				.containsExactly("p3-arm-a has not completed yet");
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_A, aStopped, V3, DAY)).as("a temporary error: "
				+ "a rerun may follow").isEmpty();
	}

	@Test
	void theDesignChangesOnlyAsThePlanAllows() {
		Batch5cProgress.State fullP1 = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full",
				NOW).withOutcome(Step.P1_MINI, 2, 0, true, true, null, "developer", "full", NOW);
		assertThat(Batch5cProtocol.sequence(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P2_DEVELOPMENT, fullP1, V3, DAY))
				.as("dropping arms C and D after P1").isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FALLBACK, Step.P2_DEVELOPMENT, fullP1, V3, DAY)).containsExactly(
				"the fallback design applies only if it is chosen before P1, and then for the whole batch (plan section "
						+ "8); this batch has used full");
		Batch5cProgress.State dropped = fullP1.withRound(V3, NOW).withOutcome(Step.P2_DEVELOPMENT, 22, 0, true, null,
				null, "developer", "full-cd-dropped", NOW);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P3_ARM_A, dropped, V3, DAY))
				.containsExactly("arms C and D were dropped, and the full design does not return (plan section 8)");
		Batch5cProgress.State fallback = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer",
				"fallback", NOW);
		assertThat(Batch5cProtocol.sequence(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P2_DEVELOPMENT, fallback, V3, DAY))
				.contains("the fallback design applies only if it is chosen before P1, and then for the whole batch "
						+ "(plan section 8); this batch has used fallback");
	}

	@Test
	void aStopEndsTheBatch() {
		Batch5cProgress.State p1 = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW)
				.withOutcome(Step.P1_MINI, 2, 0, true, true, null, "developer", "full", NOW);
		Batch5cProgress.State stopped = p1.withRound(V3, NOW).withOutcome(Step.P2_DEVELOPMENT, 5, 0, false, null,
				"an error that is not transient", "developer", "full", NOW);
		for (Step step : List.of(Step.P2_DEVELOPMENT, Step.P3_ARM_A, Step.P4_SECURITY)) {
			assertThat(Batch5cProtocol.sequence(Design.FULL, step, stopped, V3, DAY)).as(step.id)
					.contains("the batch has stopped: p2-development ended with an error that is not transient (plan "
							+ "section 10); report it, change nothing");
		}
		Batch5cProgress.State schemaFailed = NOTHING_YET.withOutcome(Step.P1_LUNA, 1, 0, false, false,
				"a failed schema check", "developer", "full", NOW);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P1_LUNA, schemaFailed, V3, DAY))
				.containsExactly("the batch has stopped: p1-schema-luna ended with a failed schema check (plan section "
						+ "10); report it, change nothing");
		// gpt-4o-mini's failure drops arms C and D only.
		Batch5cProgress.State miniFailed = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW)
				.withOutcome(Step.P1_MINI, 1, 0, false, false, "a failed schema check", "developer", "full", NOW);
		assertThat(Batch5cProtocol.sequence(Design.ARMS_C_D_DROPPED_AFTER_P1, Step.P2_DEVELOPMENT, miniFailed, V3, DAY))
				.isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P1_MINI, miniFailed, V3, DAY))
				.containsExactly("p1-schema-mini ended with a failed schema check: arms C and D are dropped, and it is "
						+ "not run again (plan section 10)");
	}

	@Test
	void p2HasAtMostThreeRounds() {
		Batch5cProgress.State p1 = NOTHING_YET.withOutcome(Step.P1_LUNA, 2, 0, true, true, null, "developer", "full", NOW)
				.withOutcome(Step.P1_MINI, 2, 0, true, true, null, "developer", "full", NOW);
		Batch5cProgress.State three = p1.withRound("1".repeat(64), NOW).withRound("2".repeat(64), NOW)
				.withRound(V3, NOW).withRound(V3, NOW);
		assertThat(three.p2Rounds()).as("a round is counted once per v3 version").hasSize(3);
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P2_DEVELOPMENT, three, V3, DAY)).isEmpty();
		assertThat(Batch5cProtocol.sequence(Design.FULL, Step.P2_DEVELOPMENT, three, "4".repeat(64), DAY))
				.containsExactly("P2 has used its 3 rounds; this v3 would be a fourth (plan section 6.1)");
	}

	@Test
	void theBudgetReconcilesWithThePlansTable() {
		BigDecimal luna = worstCase(Batch5cProtocol.LUNA, Batch5cProtocol.OUTPUT_CAP);
		BigDecimal mini = worstCase(Batch5cProtocol.MINI, Batch5cProtocol.OUTPUT_CAP);
		assertThat(luna).isEqualByComparingTo("0.0013");
		assertThat(mini).isEqualByComparingTo("0.0018");

		// P1: the plan's conservative bound counts every request at the full output cap.
		BigDecimal p1Bound = luna.add(luna).add(mini).add(mini);
		assertThat(p1Bound).isEqualByComparingTo(Batch5cProtocol.P1_WORST_CASE_USD).isEqualByComparingTo("0.0062");
		// The caps actually sent: the minimal check has an output cap of 64. Lower than the bound, never higher.
		BigDecimal p1AsSent = worstCase(Batch5cProtocol.LUNA, Batch5cProtocol.MINIMAL_OUTPUT_CAP).add(luna)
				.add(worstCase(Batch5cProtocol.MINI, Batch5cProtocol.MINIMAL_OUTPUT_CAP)).add(mini);
		assertThat(p1AsSent).isEqualByComparingTo("0.0051704").isLessThan(p1Bound);

		// Plan section 8: luna 2 + 66 + 48 + 27 = 143 requests; gpt-4o-mini 2 + 48 = 50.
		BigDecimal full = luna.multiply(BigDecimal.valueOf(143)).add(mini.multiply(BigDecimal.valueOf(50)));
		BigDecimal fallback = luna.multiply(BigDecimal.valueOf(143));
		BigDecimal dropped = fallback.add(mini.multiply(BigDecimal.valueOf(2)));
		assertThat(cents(full)).isEqualByComparingTo("0.276");
		assertThat(cents(fallback)).isEqualByComparingTo("0.186");
		assertThat(cents(dropped)).isEqualByComparingTo("0.190");
		// With the 7 spare requests, at the dearest model each design uses.
		BigDecimal spares = BigDecimal.valueOf(Batch5cProtocol.MAX_SPARES);
		assertThat(cents(full.add(mini.multiply(spares)))).isEqualByComparingTo("0.289");
		assertThat(cents(fallback.add(luna.multiply(spares)))).isEqualByComparingTo("0.195");
		assertThat(cents(dropped.add(luna.multiply(spares)))).isEqualByComparingTo("0.199");
		assertThat(full.add(mini.multiply(spares))).isLessThanOrEqualTo(Design.FULL.maxCostUsd);
		assertThat(dropped.add(luna.multiply(spares))).isLessThanOrEqualTo(Design.ARMS_C_D_DROPPED_AFTER_P1.maxCostUsd);
		assertThat(fallback.add(luna.multiply(spares))).isLessThanOrEqualTo(Design.FALLBACK.maxCostUsd);
	}

	private static BigDecimal worstCase(String model, int outputCap) {
		BigDecimal[] price = Batch5cProtocol.PRICES.get(model);
		BigDecimal million = BigDecimal.valueOf(1_000_000);
		return price[0].multiply(BigDecimal.valueOf(Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST)).divide(million)
				.add(price[1].multiply(BigDecimal.valueOf(outputCap)).divide(million));
	}

	private static BigDecimal cents(BigDecimal usd) {
		return usd.setScale(3, RoundingMode.HALF_UP);
	}

	@Test
	void theDesignsRestrictTheirSteps() throws IOException {
		Map<String, String> dropped = live("gpt-4o-mini");
		dropped.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		refuses(dropped, Step.P3_ARM_C, EMPTY, NO_ATTEMPTS, 24, "the full-cd-dropped design has no p3-arm-c step");
		Map<String, String> fallback = live("gpt-6-luna");
		fallback.put(Batch5cProtocol.DESIGN, "fallback");
		fallback.put("ai.budget.priced-models", "gpt-6-luna");
		fallback.put("ai.budget.max-total-requests", "150");
		fallback.put("ai.budget.max-chat-requests", "150");
		fallback.put("ai.budget.max-cost-usd", "0.20");
		fallback.put("ai.budget.max-chat-input-tokens", "1200000");
		fallback.put("ai.budget.max-chat-output-tokens", "150000");
		Batch5cProtocol.check(config(fallback), Step.P1_LUNA, false, EMPTY, NO_ATTEMPTS, NOTHING_YET, 2);
		refuses(fallback, Step.P2_DEVELOPMENT, new LedgerBudgetGuard.Totals(0, 0, 4, 3600, 40, 4, 400, 0),
				new Batch5cProtocol.LedgerView(Map.of("gpt-4o-mini", 2L, "gpt-6-luna", 2L), Map.of()), 22,
				"use full-cd-dropped");
		Map<String, String> tooMuch = new LinkedHashMap<>(fallback);
		tooMuch.put("ai.budget.max-cost-usd", "0.30");
		refuses(tooMuch, Step.P1_LUNA, EMPTY, NO_ATTEMPTS, 2, "at most 0.20");
		Map<String, String> withMini = new LinkedHashMap<>(fallback);
		withMini.put("chat.api.model", "gpt-4o-mini");
		refuses(withMini, Step.P1_MINI, EMPTY, NO_ATTEMPTS, 2, "the fallback design has no p1-schema-mini step");
	}

	@Test
	void aBatch5bFileIsRefusedBeforeTheLedgerIsOpened() throws IOException {
		Map<String, String> s = live("gpt-6-luna");
		s.put("ai.live.protocol", "batch5b");
		LiveEvaluationConfig config = config(s);
		assertThat(Batch5cProtocol.applies(config)).isFalse();
		assertThatThrownBy(() -> Batch5cProtocol.checkLocations(config)).hasMessageContaining("must be batch5c");
		assertThat(Files.exists(temp.resolve("batch5c/ledger/ledger.json"))).isFalse();
	}

	@Test
	void theStepNamesAreFixed() {
		assertThat(Arrays.stream(Step.values()).map(s -> s.id)).containsExactly("p1-schema-luna", "p1-schema-mini",
				"p2-development", "p3-arm-a", "p3-arm-b", "p3-arm-c", "p3-arm-d", "p4-security");
		assertThatThrownBy(() -> Step.of("p3-arm-e")).hasMessageContaining("Unknown Batch 5C step");
		assertThat(List.of(Step.P3_ARM_A, Step.P3_ARM_B)).allMatch(Step::heldout);
	}

}
