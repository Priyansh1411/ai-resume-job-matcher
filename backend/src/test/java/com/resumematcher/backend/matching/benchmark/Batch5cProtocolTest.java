package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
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
	void nothingIsFrozenInThisChange() {
		assertThat(Batch5cProtocol.FROZEN_V3_SHA256).isNull();
		assertThat(Batch5cProtocol.HELDOUT_MANIFEST_SHA256).isNull();
		assertThat(Batch5cProtocol.SECOND_LABELS_MANIFEST_SHA256).isNull();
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
		LiveEvaluationConfig config = config(settings);
		assertThatThrownBy(() -> Batch5cProtocol.check(config, step, false, used, view, planned))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("nothing was sent")
				.hasMessageContaining(expected);
	}

	@Test
	void theProtocolsLiveSettingsAreAccepted() throws IOException {
		Batch5cProtocol.check(config(live("gpt-6-luna")), Step.P1_LUNA, false, EMPTY, NO_ATTEMPTS, 2);
		Map<String, String> mini = live("gpt-4o-mini");
		mini.put("chat.api.instruction-role", "system");
		Batch5cProtocol.check(config(mini), Step.P1_MINI, false,
				new LedgerBudgetGuard.Totals(0, 0, 2, 1800, 20, 2, 300, 0), NO_ATTEMPTS, 2);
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
		Batch5cProtocol.check(config(reconciled), Step.P2_DEVELOPMENT, false, unsettled, NO_ATTEMPTS, 22);
		refuses(live("gpt-6-luna"), Step.P2_DEVELOPMENT, new LedgerBudgetGuard.Totals(1, 10, 3, 2700, 30, 4, 300, 0),
				NO_ATTEMPTS, 22, "not a Batch 5C ledger");
	}

	@Test
	void noStepMayUseALaterStepsRequests() throws IOException {
		LedgerBudgetGuard.Totals afterP2 = new LedgerBudgetGuard.Totals(0, 0, 70, 63000, 7000, 70, 9000, 0);
		refuses(live("gpt-6-luna"), Step.P2_DEVELOPMENT, afterP2, NO_ATTEMPTS, 1,
				"at most 70 are allowed by the end of the p2-development step");
		Batch5cProtocol.check(config(live("gpt-6-luna")), Step.P3_ARM_A, false, afterP2, NO_ATTEMPTS, 24);
		refuses(live("gpt-6-luna"), Step.P3_ARM_A, afterP2, NO_ATTEMPTS, 25, "at most 94");
		Map<String, String> spare = live("gpt-6-luna");
		spare.put(Batch5cProtocol.APPROVED_RERUNS, "1");
		Batch5cProtocol.check(config(spare), Step.P3_ARM_A, false, afterP2, NO_ATTEMPTS, 25);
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
		Batch5cProtocol.check(config(fallback), Step.P1_LUNA, false, EMPTY, NO_ATTEMPTS, 2);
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
