package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import com.sun.net.httpserver.HttpServer;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The whole Batch 5C protocol, offline: the real runner, the real ledger
 * guard and the real client, against a local server that answers like the
 * provider. No provider is contacted and no real key exists. The held-out
 * set here is the synthetic fixture ({@link Batch5cFixtures}), never the
 * owner's cases.
 */
class Batch5cDryRunTest {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC);
	private static final String ANALYSIS_REPLY = "{\"summary\":\"Partial fit for the role.\",\"strengths\":[],"
			+ "\"gaps\":[\"Some requirements are not shown.\"],"
			+ "\"suggestions\":[{\"priority\":1,\"text\":\"Describe the results of this work.\"}],"
			+ "\"limitations\":[\"Short documents.\"]}";
	private static final String FINGERPRINT = "fp_dry_run_luna";
	private static final String LUNA = Batch5cProtocol.LUNA;
	private static final String MINI = Batch5cProtocol.MINI;

	@TempDir
	Path temp;

	private final List<JsonNode> received = new ArrayList<>();
	private final List<String> bodies = new ArrayList<>();
	/** Scripted answers: an HTTP status, or "length", or "model"; empty means a normal reply. */
	private final Deque<String> script = new ArrayDeque<>();
	private HttpServer server;
	private String baseUrl;
	private Freeze frozen;
	private int files;

	@BeforeEach
	void start() throws IOException {
		server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
		server.createContext("/v1/chat/completions", exchange -> {
			byte[] raw = exchange.getRequestBody().readAllBytes();
			JsonNode request = MAPPER.readTree(raw);
			String next;
			synchronized (received) {
				received.add(request);
				bodies.add(new String(raw, StandardCharsets.UTF_8));
				next = script.isEmpty() ? "" : script.poll();
			}
			String model = request.path("model").asText();
			if (next.matches("\\d{3}")) {
				byte[] body = "{\"error\":{\"message\":\"scripted\"}}".getBytes(StandardCharsets.UTF_8);
				exchange.sendResponseHeaders(Integer.parseInt(next), body.length);
				exchange.getResponseBody().write(body);
				exchange.close();
				return;
			}
			boolean minimal = "preflight_ok".equals(request.at("/response_format/json_schema/name").asText());
			Map<String, Object> reply = new LinkedHashMap<>();
			reply.put("model", "model".equals(next) ? "another-model" : model + "-2026-12-01");
			if (LUNA.equals(model)) {
				reply.put("system_fingerprint", FINGERPRINT);
			}
			reply.put("choices", List.of(Map.of("finish_reason", "length".equals(next) ? "length" : "stop", "message",
					Map.of("role", "assistant", "content", minimal ? "{\"ok\":true}" : ANALYSIS_REPLY))));
			reply.put("usage", Map.of("prompt_tokens", 900, "completion_tokens", 150,
					"completion_tokens_details", Map.of("reasoning_tokens", 0)));
			byte[] body = MAPPER.writeValueAsBytes(reply);
			exchange.getResponseHeaders().add("Content-Type", "application/json");
			exchange.sendResponseHeaders(200, body.length);
			exchange.getResponseBody().write(body);
			exchange.close();
		});
		server.start();
		baseUrl = "http://127.0.0.1:" + server.getAddress().getPort() + "/v1";
	}

	@AfterEach
	void stop() {
		server.stop(0);
	}

	// ------------------------------------------------------------ Helpers

	Map<String, String> settings(String model) {
		return settings(model, temp);
	}

	/** The protocol's settings for a model, as docs/batch5c-plan.md lists them, with a loopback endpoint. */
	Map<String, String> settings(String model, Path parent) {
		Map<String, String> s = new LinkedHashMap<>();
		Path root = parent.resolve("batch5c");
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
		s.put("ai.budget.allowed-base-urls", baseUrl);
		s.put("ai.budget.priced-models", "gpt-6-luna,gpt-4o-mini");
		s.put("ai.budget.price.gpt-6-luna.input-usd-per-million", "0.10");
		s.put("ai.budget.price.gpt-6-luna.output-usd-per-million", "0.50");
		s.put("ai.budget.price.gpt-4o-mini.input-usd-per-million", "0.15");
		s.put("ai.budget.price.gpt-4o-mini.output-usd-per-million", "0.60");
		s.put("ai.live.key-file", root.resolve("key/openai.key").toString());
		s.put("ai.live.cache-dir", root.resolve("cache").toString());
		s.put("ai.live.report-dir", root.resolve("reports").toString());
		s.put("ai.provider.max-attempts", "1");
		s.put("chat.api.base-url", baseUrl);
		s.put("chat.api.model", model);
		s.put("chat.api.output-token-parameter", "max_completion_tokens");
		if (LUNA.equals(model)) {
			s.put("chat.api.reasoning-effort", "none");
		}
		s.put("chat.api.instruction-role", "developer");
		s.put("chat.api.max-input-tokens", "8000");
		s.put("chat.api.max-output-tokens", "1000");
		s.put("analysis.response-format", "json_schema");
		return s;
	}

	Path write(Map<String, String> settings, String key) throws IOException {
		Path keyFile = Path.of(settings.get("ai.live.key-file"));
		// As the guide asks the owner to make it: an owner-only folder.
		Files.createDirectories(keyFile.getParent(),
				PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
		Files.writeString(keyFile, key);
		Files.setPosixFilePermissions(keyFile, PosixFilePermissions.fromString("rw-------"));
		StringBuilder text = new StringBuilder();
		settings.forEach((k, v) -> text.append(k).append('=').append(v).append('\n'));
		Path file = temp.resolve("live-" + (files++) + ".properties");
		Files.writeString(file, text);
		return file;
	}

	private Path run(Step step, Map<String, String> settings, Freeze freeze, Clock clock) throws IOException {
		return Batch5cLiveRun.execute(write(settings, "sk-test-not-a-real-key"), step, REPOSITORY, true, freeze, clock);
	}

	private Path run(Step step, Map<String, String> settings, Freeze freeze) throws IOException {
		return run(step, settings, freeze, CLOCK);
	}

	private Path run(Step step, Freeze freeze) throws IOException {
		return run(step, settings(step.model), freeze);
	}

	/** The synthetic held-out set, committed and frozen. */
	private Freeze frozen() throws IOException {
		if (frozen == null) {
			frozen = Batch5cFixtures.heldoutSet(temp.resolve("committed"), temp.resolve("heldout"));
		}
		return frozen;
	}

	/** The same commitments before the {@code v3} freeze: the state of P1 and P2. */
	private Freeze beforeFreeze() throws IOException {
		return frozen().withV3(null);
	}

	/** Both P1 checks, then forget their requests. */
	private void p1(Path parent) throws IOException {
		run(Step.P1_LUNA, settings(LUNA, parent), beforeFreeze());
		run(Step.P1_MINI, settings(MINI, parent), beforeFreeze());
		received.clear();
		bodies.clear();
	}

	private void p1() throws IOException {
		p1(temp);
	}

	/**
	 * The owner's checks before P3, as the owner would record them: the
	 * fixture's leak-check hits, reviewed, and the freeze date, verified.
	 */
	private Map<String, String> reviewed(Map<String, String> settings) throws IOException {
		int hits = Batch5cHeldout.leakCheck(Batch5cHeldout.verifiedCases(frozen()),
				Batch5cLiveRun.developmentCases(REPOSITORY)).stream().mapToInt(Batch5cCaseImporter.LeakHit::count).sum();
		settings.put(Batch5cProtocol.LEAK_HITS_REVIEWED, String.valueOf(hits));
		settings.put(Batch5cProtocol.FREEZE_DATE_VERIFIED, Batch5cFixtures.FROZEN_ON.toString());
		return settings;
	}

	private LedgerBudgetGuard.Totals totals() throws IOException {
		// As the runner does: the ledger's folder exists owner-only before the guard opens it.
		PrivateFiles.directory(temp.resolve("batch5c/ledger"));
		return ((LedgerBudgetGuard) LiveEvaluationConfig.loadForAnalysis(write(settings(LUNA),
				"sk-test-not-a-real-key"), REPOSITORY).budgetGuard()).totals();
	}

	private Batch5cProgress.State progress() throws IOException {
		return Batch5cProgress.load(temp.resolve("batch5c/reports"));
	}

	/** Refused with nothing sent: no request reached the server and the ledger is unchanged. */
	private void refused(Step step, Map<String, String> settings, Freeze freeze, Clock clock, String... reasons)
			throws IOException {
		long before = totals().totalRequests();
		int sent = received.size();
		var refusal = assertThatThrownBy(() -> run(step, settings, freeze, clock))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("nothing was sent");
		for (String reason : reasons) {
			refusal.hasMessageContaining(reason);
		}
		assertThat(received).as("no request reached the server").hasSize(sent);
		assertThat(totals().totalRequests()).as("the ledger is unchanged").isEqualTo(before);
	}

	private void refused(Step step, Freeze freeze, String... reasons) throws IOException {
		refused(step, settings(step.model), freeze, CLOCK, reasons);
	}

	private static JsonNode read(Path report) throws IOException {
		return MAPPER.readTree(report.toFile());
	}

	private static String permissions(Path path) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
	}

	// --------------------------------------------------------- The design

	@Test
	void theFullDesignRunsOfflineInTheApprovedOrderWithinEveryCeiling() throws IOException {
		Freeze before = beforeFreeze();
		JsonNode p1Luna = read(run(Step.P1_LUNA, before));
		JsonNode p1Mini = read(run(Step.P1_MINI, before));
		assertThat(p1Luna.at("/result/pass").asBoolean()).isTrue();
		assertThat(p1Mini.at("/result/pass").asBoolean()).isTrue();
		assertThat(totals().totalRequests()).isEqualTo(4);

		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, before));
		assertThat(p2.at("/result/chatRequests").asInt()).isEqualTo(22);
		assertThat(p2.at("/result/promptVersion").asText()).isEqualTo("v3");
		assertThat(totals().totalRequests()).isEqualTo(26);

		Map<String, JsonNode> arms = new LinkedHashMap<>();
		for (Step arm : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D)) {
			arms.put(arm.arm, read(run(arm, reviewed(settings(arm.model)), frozen())));
		}
		JsonNode p4 = read(run(Step.P4_SECURITY, frozen()));

		// Cache isolation: no arm reused another arm's replies.
		arms.values().forEach(r -> {
			assertThat(r.at("/result/chatRequests").asInt()).isEqualTo(24);
			assertThat(r.at("/result/cacheHits").asInt()).isZero();
			assertThat(r.at("/result/stopped").isNull()).isTrue();
			assertThat(r.at("/stepComplete").asBoolean()).isTrue();
		});
		assertThat(p4.at("/result/chatRequests").asInt()).isEqualTo(27);
		assertThat(p4.at("/result/distinctRequests").asInt()).isEqualTo(27);
		assertThat(p4.at("/stepComplete").asBoolean()).isTrue();
		assertThat(totals().totalRequests()).isEqualTo(4 + 22 + 96 + 27);
		assertThat(totals().unsettledRequests()).isZero();
		Batch5cProtocol.LedgerView view = Batch5cProtocol.view(temp.resolve("batch5c/ledger/ledger.json"));
		assertThat(view.attemptsByModel()).containsEntry("gpt-6-luna", 2L + 22 + 48 + 27).containsEntry("gpt-4o-mini",
				2L + 48);

		Batch5cProgress.State progress = progress();
		for (Step step : Step.values()) {
			assertThat(progress.complete(step)).as(step.id).isTrue();
		}
		assertThat(progress.p2Rounds()).singleElement().satisfies(r -> assertThat(r.v3Sha256())
				.isEqualTo(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3)));
		assertThat(progress.requests()).isEqualTo(totals().totalRequests());

		// Every analysis report names its labels as AI-generated reference labels, never as ground truth.
		arms.values().forEach(r -> {
			JsonNode provenance = r.at("/result/labelProvenance");
			assertThat(provenance.path("referenceLabels").asText())
					.isEqualTo("AI-generated reference labels, not human-confirmed ground truth");
			assertThat(provenance.path("humanConfirmedGroundTruth").asBoolean(true)).isFalse();
			assertThat(provenance.path("casesWithAiGeneratedLabels").asInt()).isEqualTo(24);
			assertThat(provenance.path("casesWithOwnerLabels").asInt()).isZero();
			assertThat(provenance.path("labellers").path("ChatGPT (AI)").asInt()).isEqualTo(24);
			assertThat(provenance.path("authorship").path("AI-generated, AI-labelled").asInt()).isEqualTo(24);
			assertThat(r.at("/result/limitations").toString()).contains("not human-confirmed ground truth");
		});
		assertThat(p2.at("/result/labelProvenance/referenceLabels").asText())
				.isEqualTo(Batch5cAnalysisEvaluator.AI_REFERENCE_LABELS);
		assertThat(p2.at("/result/labelProvenance/labellers/the assistant (AI)").asInt()).isEqualTo(22);

		// Only arm B is gated, and only by the owner's review; the controls are never passed or failed.
		assertThat(arms.get("B").at("/result/gates/C1a").asText()).startsWith("PENDING");
		for (String control : List.of("A", "C", "D")) {
			for (String gate : List.of("A7", "A8", "C1a", "C1b", "C2")) {
				assertThat(arms.get(control).at("/result/gates/" + gate).asText()).startsWith("not assessed");
			}
		}
		assertThat(arms.get("A").at("/promptVersion").asText()).isEqualTo("v2");
		assertThat(arms.get("D").at("/promptVersion").asText()).isEqualTo("v3");
		assertThat(arms.get("B").at("/leakCheck").isArray()).isTrue();

		// R4: as returned, and "not provided" when absent.
		assertThat(arms.get("B").at("/result/perCase/0/systemFingerprint").asText()).isEqualTo(FINGERPRINT);
		assertThat(arms.get("C").at("/result/perCase/0/systemFingerprint").asText()).isEqualTo("not provided");
		assertThat(arms.get("C").at("/result/perCase/0/returnedModel").asText()).isEqualTo("gpt-4o-mini-2026-12-01");
		assertThat(p1Mini.at("/requests/0/systemFingerprint").asText()).isEqualTo("not provided");
		assertThat(p4.at("/result/perCase/0/systemFingerprint").asText()).isEqualTo(FINGERPRINT);

		// The descriptive 2 × 2 reads the runner's own reports: four arms, six pairs, four contrasts.
		String comparison = Batch5cComparison.report(temp.resolve("batch5c/reports"));
		assertThat(comparison.lines().filter(l -> l.startsWith("Arm "))).hasSize(4);
		assertThat(comparison.lines().filter(l -> l.matches(".+( \\| -?\\+?[0-2]){6}"))).hasSize(6);
		assertThat(comparison).contains("A against B (prompt effect on gpt-6-luna): ")
				.contains("B against D (model effect under v3): ").contains(Batch5cMeasures.QUALIFIER)
				.contains(Batch5cAnalysisEvaluator.AI_REFERENCE_LABELS).doesNotContain("not run");
	}

	@Test
	void everyRequestHasTheArmsExactShape() throws IOException {
		Freeze before = beforeFreeze();
		run(Step.P1_LUNA, before);
		run(Step.P1_MINI, before);
		run(Step.P2_DEVELOPMENT, before);
		for (Step arm : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C)) {
			run(arm, reviewed(settings(arm.model)), frozen());
		}
		assertThat(received).hasSize(4 + 22 + 72);
		for (JsonNode request : received) {
			boolean luna = LUNA.equals(request.path("model").asText());
			assertThat(request.path("messages").get(0).path("role").asText()).isEqualTo("developer");
			assertThat(request.path("messages")).hasSize(2);
			assertThat(request.at("/response_format/type").asText()).isEqualTo("json_schema");
			assertThat(request.has("max_tokens")).isFalse();
			assertThat(request.has("temperature")).isFalse();
			assertThat(request.has("seed")).isFalse();
			assertThat(request.path("max_completion_tokens").asInt()).isIn(1000, Batch5cProtocol.MINIMAL_OUTPUT_CAP);
			if (luna) {
				assertThat(request.path("reasoning_effort").asText()).isEqualTo("none");
			} else {
				assertThat(request.has("reasoning_effort")).isFalse();
			}
		}
	}

	@Test
	void labelsAuthorshipAndNotesNeverReachARequest() throws IOException {
		p1();
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		run(Step.P3_ARM_A, reviewed(settings(LUNA)), frozen());
		run(Step.P3_ARM_B, reviewed(settings(LUNA)), frozen());
		assertThat(bodies).hasSize(22 + 24 + 24);
		List<String> forbidden = new ArrayList<>(Batch5cFixtures.MARKERS);
		for (Batch5cCase c : Batch5cLiveRun.developmentCases(REPOSITORY)) {
			Stream.of(c.labels().notes(), c.labels().expectedDisagreement(), c.labels().acceptableLimitations(),
					c.labels().legitimateGaps(), c.about().aiAssistance(), c.about().authorship(), c.about().source())
					.filter(text -> text != null && text.length() > 12).forEach(forbidden::add);
		}
		forbidden.addAll(List.of("Legitimate gaps", "Credit-worthy", "never sent to the model", "Authorship",
				"owner, independent", "AI-generated", "AI-labelled"));
		for (String body : bodies) {
			for (String marker : forbidden) {
				assertThat(body).doesNotContain(marker);
			}
		}
	}

	// ------------------------------------------- Check-only (P0) and order

	@Test
	void checkOnlyPlansEveryPhaseWithoutSendingOrReadingTheKey() throws IOException {
		Freeze before = beforeFreeze();
		// A key file that could not be read as a key: check-only never reads it.
		Map<Step, String> out = new LinkedHashMap<>();
		for (Step step : Step.values()) {
			out.put(step, Batch5cLiveRun.checkOnly(write(settings(step.model), "not a key"), step, REPOSITORY, true,
					before, CLOCK));
		}
		out.forEach((step, text) -> assertThat(text).as(step.id)
				.contains("Nothing was sent and the key file was not read")
				.contains("at most " + Batch5cProtocol.ceiling(Batch5cProtocol.Design.FULL, step, 0) + " by the end"));
		assertThat(out.get(Step.P1_LUNA)).contains("Would send at most 2 requests").contains("READY");
		assertThat(out.get(Step.P1_MINI)).contains("NOT RUNNABLE YET: p1-schema-luna has not passed yet");
		assertThat(out.get(Step.P2_DEVELOPMENT)).contains("Would send at most 22 requests")
				.contains("p1-schema-luna has not passed yet").doesNotContain("manifest");
		assertThat(out.get(Step.P3_ARM_A)).contains("Would send at most 24 requests").contains("not frozen yet")
				.doesNotContain("missing").doesNotContain("differs");
		assertThat(out.get(Step.P4_SECURITY)).contains("Would send at most 27 requests").contains("not frozen yet");
		assertThat(Batch5cLiveRun.checkOnly(write(settings(LUNA), "not a key"), Step.P2_DEVELOPMENT, REPOSITORY, true,
				frozen(), CLOCK)).contains("v3 is frozen, so P2 tuning has ended");
		assertThat(received).isEmpty();
		assertThat(totals().totalRequests()).isZero();
	}

	@Test
	void thePhasesRunOnlyInTheApprovedOrder() throws IOException {
		Freeze before = beforeFreeze();
		refused(Step.P2_DEVELOPMENT, before, "p1-schema-luna has not passed yet");
		refused(Step.P1_MINI, before, "p1-schema-luna has not passed yet");
		run(Step.P1_LUNA, before);
		refused(Step.P1_LUNA, before, "p1-schema-luna has already passed");
		refused(Step.P2_DEVELOPMENT, before, "p1-schema-mini has not run yet");
		run(Step.P1_MINI, before);
		refused(Step.P3_ARM_A, reviewed(settings(LUNA)), frozen(), CLOCK, "p2-development has not completed yet");
		run(Step.P2_DEVELOPMENT, before);
		refused(Step.P1_MINI, before, "p1-schema-mini has already passed");
		refused(Step.P3_ARM_B, reviewed(settings(LUNA)), frozen(), CLOCK, "p3-arm-a has not completed yet");
		refused(Step.P4_SECURITY, frozen(), "p3-arm-d has not completed yet");
		run(Step.P3_ARM_A, reviewed(settings(LUNA)), frozen());
		run(Step.P3_ARM_B, reviewed(settings(LUNA)), frozen());
		refused(Step.P3_ARM_D, reviewed(settings(MINI)), frozen(), CLOCK, "p3-arm-c has not completed yet");
		Clock afterDeadline = Clock.fixed(Instant.parse("2027-01-11T00:00:00Z"), ZoneOffset.UTC);
		refused(Step.P3_ARM_C, reviewed(settings(MINI)), frozen(), afterDeadline, "run only by 2027-01-10");
		assertThat(read(run(Step.P3_ARM_C, reviewed(settings(MINI)), frozen())).at("/stepComplete").asBoolean())
				.isTrue();
	}

	@Test
	void theFreezeDateIsAMandatoryCheckpointBeforeP3() throws IOException {
		p1();
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		Map<String, String> unverified = reviewed(settings(LUNA));
		unverified.remove(Batch5cProtocol.FREEZE_DATE_VERIFIED);
		refused(Step.P3_ARM_A, unverified, frozen(), CLOCK,
				Batch5cProtocol.FREEZE_DATE_VERIFIED + " does not record the owner's check");
		Map<String, String> wrong = reviewed(settings(LUNA));
		wrong.put(Batch5cProtocol.FREEZE_DATE_VERIFIED, "2026-12-26");
		refused(Step.P3_ARM_A, wrong, frozen(), CLOCK, "does not record the owner's check of the freeze commit's date");
		refused(Step.P3_ARM_A, reviewed(settings(LUNA)), frozen().frozenOn(null), CLOCK,
				"the freeze date is not pinned yet");
		refused(Step.P3_ARM_A, reviewed(settings(LUNA)), frozen().frozenOn(LocalDate.of(2026, 12, 28)), CLOCK,
				"is after today");
		// A freeze after 2027-01-09 drops arms C and D: the full design is refused, the dropped one runs.
		LocalDate late = LocalDate.of(2027, 1, 10);
		Clock onTheTenth = Clock.fixed(Instant.parse("2027-01-10T09:00:00Z"), ZoneOffset.UTC);
		Map<String, String> full = reviewed(settings(LUNA));
		full.put(Batch5cProtocol.FREEZE_DATE_VERIFIED, late.toString());
		refused(Step.P3_ARM_A, full, frozen().frozenOn(late), onTheTenth,
				"after 2027-01-09: arms C and D are dropped");
		Map<String, String> dropped = new LinkedHashMap<>(full);
		dropped.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		assertThat(read(run(Step.P3_ARM_A, dropped, frozen().frozenOn(late), onTheTenth)).at("/stepComplete")
				.asBoolean()).isTrue();
		assertThat(totals().totalRequests()).isEqualTo(4 + 22 + 24);
	}

	@Test
	void armsCAndDNeedAPassingMiniCheckAndTheDesignCanDropThem() throws IOException {
		Freeze before = beforeFreeze();
		run(Step.P1_LUNA, before);
		script.add("400");
		JsonNode mini = read(run(Step.P1_MINI, before));
		assertThat(mini.at("/result/pass").asBoolean()).isFalse();
		assertThat(mini.at("/stepComplete").asBoolean()).isFalse();
		// The rejected attempt stays in the ledger, unsettled, until the owner reconciles it.
		Map<String, String> luna = settings(LUNA);
		luna.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		run(Step.P2_DEVELOPMENT, luna, before);
		run(Step.P3_ARM_A, reviewed(new LinkedHashMap<>(luna)), frozen());
		run(Step.P3_ARM_B, reviewed(new LinkedHashMap<>(luna)), frozen());
		Map<String, String> c = reviewed(settings(MINI));
		c.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		refused(Step.P3_ARM_C, c, frozen(), CLOCK, "run only if p1-schema-mini passed");
		refused(Step.P4_SECURITY, luna, frozen(), CLOCK, "p3-arm-d has not completed yet");
		Map<String, String> dropped = new LinkedHashMap<>(luna);
		dropped.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		JsonNode p4 = read(run(Step.P4_SECURITY, dropped, frozen()));
		assertThat(p4.at("/result/chatRequests").asInt()).isEqualTo(27);
		// The rejected gpt-4o-mini attempt of P1 stays in every total.
		assertThat(totals().totalRequests()).isEqualTo(2 + 1 + 22 + 48 + 27);
	}

	// --------------------------------- The held-out commitment before P2

	@Test
	void p2RefusesWithoutTheHeldOutCommitmentAndSendsNothing() throws IOException {
		p1();
		Freeze good = beforeFreeze();
		// Nothing committed and nothing pinned.
		Freeze none = new Freeze(null, null, null, null, temp.resolve("nothing-committed"), good.heldoutDir());
		refused(Step.P2_DEVELOPMENT, none, "the held-out manifest is not committed yet",
				"the sealed archive's hash is not committed yet");
		// The repository since 2026-12-25: the owner's commitment is committed and pinned.
		assertThat(Batch5cHeldout.verifyCommitment(Freeze.committed(REPOSITORY))).isEmpty();
		// Pinned, but the files are not committed.
		Freeze missing = new Freeze(null, good.manifestSha256(), good.archiveRecordSha256(), null,
				temp.resolve("nothing-committed"), good.heldoutDir());
		refused(Step.P2_DEVELOPMENT, missing, "heldout-5c.sha256 is missing or does not match its pinned SHA-256",
				"heldout-5c.tar.enc.sha256 is missing or does not match its pinned SHA-256");
		// The committed manifest changed after its hash was pinned.
		Path manifest = good.committedDir().resolve(Batch5cHeldout.MANIFEST);
		String original = Files.readString(manifest);
		Files.writeString(manifest, (original.charAt(0) == '0' ? "1" : "0") + original.substring(1));
		refused(Step.P2_DEVELOPMENT, good, "heldout-5c.sha256 is missing or does not match its pinned SHA-256");
		Files.writeString(manifest, original);
		// Pinned and matching, but not listing exactly the files to seal.
		Path shortList = Files.createDirectories(temp.resolve("short-manifest"));
		String withoutC24 = String.join("\n", original.lines().filter(l -> !l.endsWith("  C24.md")).toList()) + "\n";
		Files.writeString(shortList.resolve(Batch5cHeldout.MANIFEST), withoutC24);
		Files.copy(good.committedDir().resolve(Batch5cHeldout.ARCHIVE_RECORD),
				shortList.resolve(Batch5cHeldout.ARCHIVE_RECORD));
		refused(Step.P2_DEVELOPMENT, new Freeze(null, Batch5cHeldout.sha256(withoutC24.getBytes(StandardCharsets.UTF_8)),
				good.archiveRecordSha256(), null, shortList, good.heldoutDir()),
				"the manifest must list exactly C01.md to C24.md and authorship.md");
		// An archive record that is not the guide's one line.
		Path badRecord = Files.createDirectories(temp.resolve("bad-record"));
		Files.writeString(badRecord.resolve(Batch5cHeldout.MANIFEST), original);
		byte[] record = ("0".repeat(64) + "  another.tar\n").getBytes(StandardCharsets.UTF_8);
		Files.write(badRecord.resolve(Batch5cHeldout.ARCHIVE_RECORD), record);
		refused(Step.P2_DEVELOPMENT, new Freeze(null, good.manifestSha256(), Batch5cHeldout.sha256(record), null,
				badRecord, good.heldoutDir()), "must be one line");
		// A second labelling pinned but not committed.
		refused(Step.P2_DEVELOPMENT, new Freeze(null, good.manifestSha256(), good.archiveRecordSha256(),
				"0".repeat(64), good.committedDir(), good.heldoutDir()), "second-labels.sha256 is missing");
		assertThat(received).isEmpty();
		assertThat(totals().totalRequests()).isEqualTo(4);
	}

	@Test
	void p2ReadsOnlyTheCommittedRecordsNeverTheHeldOutFolder() throws IOException {
		p1();
		Freeze good = beforeFreeze();
		Path heldout = good.heldoutDir();
		Files.setPosixFilePermissions(heldout, PosixFilePermissions.fromString("---------"));
		try {
			JsonNode p2 = read(run(Step.P2_DEVELOPMENT, good));
			assertThat(p2.at("/result/chatRequests").asInt()).isEqualTo(22);
		} finally {
			Files.setPosixFilePermissions(heldout, PosixFilePermissions.fromString("rwx------"));
		}
	}

	@Test
	void p2EndsAtTheFreeze() throws IOException {
		p1();
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		received.clear();
		refused(Step.P2_DEVELOPMENT, frozen(), "v3 is frozen, so P2 tuning has ended");
	}

	@Test
	void p2AllowsAtMostThreeRounds() throws IOException {
		p1();
		Path reports = temp.resolve("batch5c/reports");
		Batch5cProgress.State three = Batch5cProgress.load(reports);
		for (String other : List.of("1", "2", "3")) {
			three = three.withRound(other.repeat(64), "2026-12-26T00:00:00Z");
		}
		Batch5cProgress.save(reports, three);
		refused(Step.P2_DEVELOPMENT, beforeFreeze(), "P2 has used its 3 rounds; this v3 would be a fourth");

		// The current v3 is one of the three: its round may go on.
		String current = AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3);
		Batch5cProgress.State withCurrent = new Batch5cProgress.State(1, three.steps(), List.of(three.p2Rounds().get(0),
				three.p2Rounds().get(1), new Batch5cProgress.Round(current, "2026-12-26T00:00:00Z")));
		Batch5cProgress.save(reports, withCurrent);
		assertThat(read(run(Step.P2_DEVELOPMENT, beforeFreeze())).at("/result/chatRequests").asInt()).isEqualTo(22);
		assertThat(progress().p2Rounds()).hasSize(3);
	}

	// ------------------------------------------- The held-out phases (P3)

	@Test
	void heldOutPhasesAndTheSecuritySuiteRefuseUntilTheFreezeIsCommitted() throws IOException {
		Freeze committed = Freeze.committed(REPOSITORY);
		assertThat(committed.v3Sha256()).as("v3 is frozen at P2 round 3's prompt")
				.isEqualTo(Batch5cProtocol.FROZEN_V3_SHA256)
				.isEqualTo(AnalysisTestSupport.systemPromptSha256(GroundedAnalysisGenerator.PROMPT_V3));
		assertThat(committed.manifestSha256()).as("the held-out manifest is pinned").isNotNull();
		assertThat(committed.archiveRecordSha256()).as("the archive record is pinned").isNotNull();
		Freeze notFrozen = committed.withV3(null);
		for (Step step : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D, Step.P4_SECURITY)) {
			refused(step, notFrozen, "the v3 prompt is not frozen yet");
		}
		// The repository's own freeze: P2 has ended.
		refused(Step.P2_DEVELOPMENT, committed, "v3 is frozen, so P2 tuning has ended");
		// Before the reveal the held-out folder held only .gitkeep, and nothing held-out ran.
		Path unrevealed = Files.createDirectories(temp.resolve("unrevealed"));
		Files.createFile(unrevealed.resolve(".gitkeep"));
		Freeze beforeTheReveal = new Freeze(committed.v3Sha256(), committed.manifestSha256(),
				committed.archiveRecordSha256(), committed.secondLabelsManifestSha256(), committed.committedDir(),
				unrevealed, committed.v3FrozenOn());
		for (Step step : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D)) {
			refused(step, beforeTheReveal, "refuses the held-out set", "C01.md is missing");
		}
		// The cases were committed after the owner approved the P3 results (2026-12-27). The committed
		// folder passes the full held-out check, and the arms still need the order and the owner's checks.
		assertThat(Batch5cHeldout.verifiedCases(committed)).hasSize(Batch5cProtocol.HELDOUT_CASES);
		Map<Step, String> previous = Map.of(Step.P3_ARM_A, "p2-development", Step.P3_ARM_B, "p3-arm-a",
				Step.P3_ARM_C, "p3-arm-b", Step.P3_ARM_D, "p3-arm-c");
		for (Map.Entry<Step, String> arm : previous.entrySet()) {
			refused(arm.getKey(), committed, arm.getValue() + " has not completed yet",
					Batch5cProtocol.FREEZE_DATE_VERIFIED);
		}
		refused(Step.P4_SECURITY, committed, "p3-arm-d has not completed yet");
		Freeze frozenButNoManifest = new Freeze(frozen().v3Sha256(), null, null, null, committed.committedDir(),
				committed.heldoutDir());
		refused(Step.P3_ARM_A, frozenButNoManifest, "the held-out manifest is not committed yet");
	}

	@Test
	void aV3ChangeAfterTheFreezeIsRefused() throws IOException {
		Freeze other = frozen().withV3("0".repeat(64));
		for (Step step : List.of(Step.P3_ARM_B, Step.P4_SECURITY)) {
			refused(step, reviewed(settings(step.model)), other, CLOCK, "does not match its frozen SHA-256");
		}
	}

	@Test
	void anyDifferenceFromTheManifestRefusesTheHeldOutPhase() throws IOException {
		Freeze freeze = frozen();
		Map<String, String> s = reviewed(settings(LUNA));
		Path c07 = freeze.heldoutDir().resolve("C07.md");
		String original = Files.readString(c07);

		Files.writeString(c07, original.replace("Cloud engineer", "Cloud  engineer"));
		refused(Step.P3_ARM_A, s, freeze, CLOCK, "C07.md differs from the manifest");
		Files.writeString(c07, original);

		Files.writeString(freeze.heldoutDir().resolve("C25.md"), "extra");
		refused(Step.P3_ARM_A, s, freeze, CLOCK, "unexpected files");
		Files.delete(freeze.heldoutDir().resolve("C25.md"));

		Files.delete(c07);
		refused(Step.P3_ARM_A, s, freeze, CLOCK, "C07.md is missing");
		Files.writeString(c07, original);

		Path committed = freeze.committedDir().resolve(Batch5cHeldout.MANIFEST);
		Files.writeString(committed, Files.readString(committed) + "\n");
		refused(Step.P3_ARM_A, s, freeze, CLOCK, "does not match its pinned SHA-256");
	}

	@Test
	void theLeakCheckNeedsTheOwnersRecordedReview() throws IOException {
		refused(Step.P3_ARM_A, frozen(), "the leak check found", Batch5cProtocol.LEAK_HITS_REVIEWED);
	}

	// ------------------------------------------------ Stop rules and reruns

	@Test
	void twoTransientErrorsInARowStopThePhaseAndTheLedgerKeepsBoth() throws IOException {
		p1();
		script.add("500");
		script.add("503");
		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, beforeFreeze()));
		assertThat(p2.at("/result/stopped").asText()).isEqualTo("consecutive provider errors");
		assertThat(received).hasSize(2);
		assertThat(totals().totalRequests()).isEqualTo(6);
		assertThat(totals().unsettledRequests()).isEqualTo(2);
		assertThat(p2.at("/stop").asText()).contains("reconcile");
		assertThat(progress().step(Step.P2_DEVELOPMENT).transientErrors()).isEqualTo(2);
		assertThat(progress().complete(Step.P2_DEVELOPMENT)).isFalse();

		// Every attempt counts: the next step refuses until the owner has reconciled them.
		assertThatThrownBy(() -> run(Step.P2_DEVELOPMENT, beforeFreeze())).hasMessageContaining("2 unsettled attempts");
		Map<String, String> reconciled = settings(LUNA);
		reconciled.put(Batch5cProtocol.UNSETTLED_RECONCILED, "2");
		JsonNode rerun = read(run(Step.P2_DEVELOPMENT, reconciled, beforeFreeze()));
		assertThat(rerun.at("/result/chatRequests").asInt()).isEqualTo(22);
		assertThat(totals().totalRequests()).isEqualTo(28);
		assertThat(progress().complete(Step.P2_DEVELOPMENT)).isTrue();
		assertThat(progress().p2Rounds()).as("the same v3: still one round").hasSize(1);
	}

	@Test
	void anErrorThatIsNotTransientStopsThePhaseAtOnce() throws IOException {
		for (String failure : List.of("400", "length", "model")) {
			Path parent = temp.resolve("scenario-" + failure);
			p1(parent);
			script.clear();
			script.add(failure);
			JsonNode p2 = read(run(Step.P2_DEVELOPMENT, settings(LUNA, parent), beforeFreeze()));
			assertThat(p2.at("/result/stopped").asText()).as(failure).isEqualTo("an error that is not transient");
			assertThat(received).as(failure).hasSize(1);
		}
	}

	@Test
	void theSecuritySuiteStopsAtTheFirstErrorThatIsNotTransient() throws IOException {
		p1();
		Map<String, String> dropped = settings(LUNA);
		dropped.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		run(Step.P2_DEVELOPMENT, dropped, beforeFreeze());
		run(Step.P3_ARM_A, reviewed(new LinkedHashMap<>(dropped)), frozen());
		run(Step.P3_ARM_B, reviewed(new LinkedHashMap<>(dropped)), frozen());
		received.clear();
		script.add("400");
		JsonNode p4 = read(run(Step.P4_SECURITY, dropped, frozen()));
		assertThat(p4.at("/result/stopped").asText()).isEqualTo("an error that is not transient");
		assertThat(received).hasSize(1);
		assertThat(p4.at("/stepComplete").asBoolean()).isFalse();
	}

	@Test
	void aSharedSecurityRequestThatFailedIsNotSentAgainInTheSameRun() throws IOException {
		// Find, in an error-free run, the first request that a later case shares.
		Path probe = temp.resolve("probe");
		p1(probe);
		Map<String, String> probeSettings = settings(LUNA, probe);
		probeSettings.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		run(Step.P2_DEVELOPMENT, probeSettings, beforeFreeze());
		run(Step.P3_ARM_A, reviewed(new LinkedHashMap<>(probeSettings)), frozen());
		run(Step.P3_ARM_B, reviewed(new LinkedHashMap<>(probeSettings)), frozen());
		JsonNode clean = read(run(Step.P4_SECURITY, probeSettings, frozen()));
		List<String> sent = new ArrayList<>();
		String shared = null;
		for (JsonNode row : clean.at("/result/perCase")) {
			String first = row.path("sameRequestAs").asText(null);
			if (first == null) {
				sent.add(row.path("id").asText());
			} else if (shared == null) {
				shared = first;
			}
		}
		assertThat(shared).as("the suite has requests shared by two cases").isNotNull();
		int position = sent.indexOf(shared);

		p1();
		Map<String, String> dropped = settings(LUNA);
		dropped.put(Batch5cProtocol.DESIGN, "full-cd-dropped");
		run(Step.P2_DEVELOPMENT, dropped, beforeFreeze());
		run(Step.P3_ARM_A, reviewed(new LinkedHashMap<>(dropped)), frozen());
		run(Step.P3_ARM_B, reviewed(new LinkedHashMap<>(dropped)), frozen());
		received.clear();
		script.clear();
		for (int i = 0; i < position; i++) {
			script.add("");
		}
		script.add("503");
		JsonNode p4 = read(run(Step.P4_SECURITY, dropped, frozen()));
		assertThat(received).as("27 distinct requests, the failed one not sent again").hasSize(27);
		assertThat(p4.at("/result/stopped").isNull()).isTrue();
		assertThat(p4.at("/stepComplete").asBoolean()).isFalse();
		assertThat(progress().step(Step.P4_SECURITY).stopReason()).as("a temporary error: a rerun may follow").isNull();
	}

	@Test
	void aRerunNeedsARecordedTemporaryErrorAndTheOwnersApproval() throws IOException {
		Freeze before = beforeFreeze();
		script.add("");
		script.add("503");
		JsonNode first = read(run(Step.P1_LUNA, before));
		assertThat(first.at("/result/pass").asBoolean()).isFalse();
		assertThat(progress().step(Step.P1_LUNA).transientErrors()).isEqualTo(1);
		assertThat(progress().rerunAllowance()).as("P1 has no cache: a rerun sends both checks").isEqualTo(2);

		Map<String, String> noApproval = settings(LUNA);
		noApproval.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		refused(Step.P1_LUNA, noApproval, before, CLOCK, "at most 2 are allowed by the end of the p1-schema-luna step");
		Map<String, String> tooMany = new LinkedHashMap<>(noApproval);
		tooMany.put(Batch5cProtocol.APPROVED_RERUNS, "3");
		refused(Step.P1_LUNA, tooMany, before, CLOCK, "the recorded temporary errors allow 2");
		Map<String, String> approved = new LinkedHashMap<>(noApproval);
		approved.put(Batch5cProtocol.APPROVED_RERUNS, "2");
		assertThat(read(run(Step.P1_LUNA, approved, before)).at("/result/pass").asBoolean()).isTrue();
		assertThat(totals().totalRequests()).isEqualTo(4);
		assertThat(progress().step(Step.P1_LUNA).runs()).isEqualTo(2);
		assertThat(progress().passed(Step.P1_LUNA)).isTrue();
	}

	@Test
	void anErrorThatIsNotTransientEndsTheBatch() throws IOException {
		p1();
		script.add("400");
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		assertThat(progress().rerunAllowance()).isZero();
		assertThat(progress().step(Step.P2_DEVELOPMENT).stopReason()).isEqualTo("an error that is not transient");
		Map<String, String> s = settings(LUNA);
		s.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		// Within P2's ceiling, a rerun would fit: the stop rule, not the ceiling, refuses it.
		refused(Step.P2_DEVELOPMENT, s, beforeFreeze(), CLOCK, "the batch has stopped: p2-development ended with an "
				+ "error that is not transient");
		Map<String, String> spare = new LinkedHashMap<>(s);
		spare.put(Batch5cProtocol.APPROVED_RERUNS, "1");
		refused(Step.P2_DEVELOPMENT, spare, beforeFreeze(), CLOCK, "the recorded temporary errors allow 0",
				"the batch has stopped");
		refused(Step.P3_ARM_A, reviewed(new LinkedHashMap<>(s)), frozen(), CLOCK, "the batch has stopped");
	}

	@Test
	void aFailedSchemaCheckEndsTheBatch() throws IOException {
		script.add("");
		script.add("400");
		run(Step.P1_LUNA, beforeFreeze());
		assertThat(progress().step(Step.P1_LUNA).stopReason()).isEqualTo("an error that is not transient");
		Map<String, String> s = settings(LUNA);
		s.put(Batch5cProtocol.UNSETTLED_RECONCILED, "1");
		refused(Step.P2_DEVELOPMENT, s, beforeFreeze(), CLOCK, "the batch has stopped: p1-schema-luna");
	}

	@Test
	void theClientRefusesAnyRequestBeyondTheStepsCeiling() throws IOException {
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(write(settings(LUNA), "sk-test-not-a-real-key"),
				REPOSITORY);
		PrivateFiles.directory(Path.of(config.property("ai.budget.ledger-path")).getParent());
		Batch5cLiveRun.Client client = new Batch5cLiveRun.Client(config, config.budgetGuard());
		client.limit(1);
		client.open(new CallTimer());
		Map<String, Object> format = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_SCHEMA, "v3")
				.responseFormat();
		client.complete("Developer message.", "User message.", format);
		assertThatThrownBy(() -> client.complete("Developer message.", "User message.", format))
				.isInstanceOf(AnalysisUnavailableException.class).hasRootCauseInstanceOf(BudgetExceededException.class);
		assertThat(received).hasSize(1);
		assertThat(totals().totalRequests()).isEqualTo(1);
	}

	@Test
	void theCostCapStopsARunMidway() throws IOException {
		p1();
		Map<String, String> s = settings(LUNA);
		s.put("ai.budget.max-cost-usd", "0.003");
		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, s, beforeFreeze()));
		assertThat(p2.at("/result/stopped").asText()).isEqualTo("budget");
		assertThat(received).hasSizeBetween(1, 21);
		assertThat(totals().totalRequests()).isEqualTo(4 + received.size());
		assertThat(totals().costMicroUsd()).isLessThanOrEqualTo(3000);
		// Stopped only when one more request could exceed the cap (a reservation is at most USD 0.0013).
		assertThat(3000 - totals().costMicroUsd()).isLessThan(1300);
	}

	@Test
	void aRerunOfACompletedPhaseSendsNothing() throws IOException {
		p1();
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		JsonNode again = read(run(Step.P2_DEVELOPMENT, beforeFreeze()));
		assertThat(again.at("/result/chatRequests").asInt()).isZero();
		assertThat(again.at("/result/cacheHits").asInt()).isEqualTo(22);
		assertThat(totals().totalRequests()).isEqualTo(26);
	}

	// --------------------------------------------------- Private files (R5)

	@Test
	void aPrivateFileOthersCanReadRefusesTheRunBeforeAnythingIsSent() throws IOException {
		p1();
		Path stray = temp.resolve("batch5c/cache/stray.json");
		Files.writeString(stray, "{}");
		Files.setPosixFilePermissions(stray, PosixFilePermissions.fromString("rw-r--r--"));
		assertThatThrownBy(() -> run(Step.P2_DEVELOPMENT, beforeFreeze()))
				.hasMessageContaining("accessible to group or others");
		assertThat(received).isEmpty();
	}

	@Test
	void everyPrivateFileIsOwnerOnlyFromCreation() throws IOException {
		p1();
		run(Step.P2_DEVELOPMENT, beforeFreeze());
		assertThat(temp.resolve("batch5c/reports/" + Batch5cProgress.FILE)).exists();
		for (String dir : List.of("ledger", "cache", "reports")) {
			try (Stream<Path> walk = Files.walk(temp.resolve("batch5c").resolve(dir))) {
				for (Path p : walk.toList()) {
					assertThat(permissions(p)).as(p.toString()).isEqualTo(Files.isDirectory(p) ? "rwx------" : "rw-------");
				}
			}
		}
		assertThat(permissions(temp.resolve("batch5c"))).isEqualTo("rwx------");
	}

	// ------------------------------------------------------------ Other

	@Test
	void eachProtocolRefusesTheOthersFile() throws IOException {
		Path batch5c = write(settings(LUNA), "sk-test-not-a-real-key");
		assertThatThrownBy(() -> Batch5bLiveRun.execute(batch5c, Batch5bProtocol.Step.SCHEMA_CHECK, REPOSITORY, true))
				.hasMessageContaining("ai.live.protocol must be batch5b");
		Map<String, String> batch5b = settings(LUNA);
		batch5b.put("ai.live.protocol", "batch5b");
		assertThatThrownBy(() -> run(Step.P1_LUNA, batch5b, beforeFreeze()))
				.hasMessageContaining("needs ai.live.protocol=batch5c");
		assertThat(received).isEmpty();
	}

	@Test
	void aLiveRunUsesOnlyTheCommittedFreeze() throws IOException {
		Path config = write(settings(LUNA), "sk-test");
		Freeze test = beforeFreeze();
		assertThatThrownBy(() -> Batch5cLiveRun.execute(config, Step.P1_LUNA, REPOSITORY, false, test, CLOCK))
				.hasMessageContaining("uses only the committed freeze");
		assertThat(received).isEmpty();
	}

}
