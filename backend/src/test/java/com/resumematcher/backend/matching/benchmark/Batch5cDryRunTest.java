package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.ai.LedgerBudgetGuard;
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
	private static final String ANALYSIS_REPLY = "{\"summary\":\"Partial fit for the role.\",\"strengths\":[],"
			+ "\"gaps\":[\"Some requirements are not shown.\"],"
			+ "\"suggestions\":[{\"priority\":1,\"text\":\"Describe the results of this work.\"}],"
			+ "\"limitations\":[\"Short documents.\"]}";
	private static final String FINGERPRINT = "fp_dry_run_luna";

	@TempDir
	Path temp;

	private final List<JsonNode> received = new ArrayList<>();
	private final List<String> bodies = new ArrayList<>();
	/** Scripted answers: an HTTP status, or "length", or "model"; empty means a normal reply. */
	private final Deque<String> script = new ArrayDeque<>();
	private HttpServer server;
	private String baseUrl;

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
			if (Batch5cProtocol.LUNA.equals(model)) {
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

	/** The protocol's settings for a model, as docs/batch5c-plan.md lists them, with a loopback endpoint. */
	Map<String, String> settings(String model) {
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
		if (Batch5cProtocol.LUNA.equals(model)) {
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
		Path file = temp.resolve("live-" + settings.get("chat.api.model") + "-" + settings.hashCode() + ".properties");
		Files.writeString(file, text);
		return file;
	}

	private Path run(Step step, Map<String, String> settings, Freeze freeze) throws IOException {
		return Batch5cLiveRun.execute(write(settings, "sk-test-not-a-real-key"), step, REPOSITORY, true, freeze);
	}

	private Path run(Step step, Freeze freeze) throws IOException {
		return run(step, settings(step.model), freeze);
	}

	private Freeze fixture() throws IOException {
		return Batch5cFixtures.heldoutSet(temp.resolve("committed"), temp.resolve("heldout"));
	}

	/** The fixture's leak-check hits, as the owner would record them after reviewing. */
	private Map<String, String> reviewed(Map<String, String> settings, Freeze freeze) throws IOException {
		int hits = Batch5cHeldout.leakCheck(Batch5cHeldout.verifiedCases(freeze),
				Batch5cLiveRun.developmentCases(REPOSITORY)).stream().mapToInt(Batch5cCaseImporter.LeakHit::count).sum();
		settings.put(Batch5cProtocol.LEAK_HITS_REVIEWED, String.valueOf(hits));
		return settings;
	}

	private LedgerBudgetGuard.Totals totals() throws IOException {
		return LiveEvaluationConfig.loadForAnalysis(write(settings(Batch5cProtocol.LUNA), "sk-test-not-a-real-key"),
				REPOSITORY).budgetGuard() instanceof LedgerBudgetGuard ledger ? ledger.totals() : null;
	}

	private Path ledgerPath() {
		return temp.resolve("batch5c/ledger/ledger.json");
	}

	private static JsonNode read(Path report) throws IOException {
		return MAPPER.readTree(report.toFile());
	}

	private static String permissions(Path path) throws IOException {
		return PosixFilePermissions.toString(Files.getPosixFilePermissions(path));
	}

	@Test
	void theFullDesignRunsOfflineWithinEveryCeiling() throws IOException {
		Freeze freeze = fixture();
		JsonNode p1Luna = read(run(Step.P1_LUNA, freeze));
		JsonNode p1Mini = read(run(Step.P1_MINI, freeze));
		assertThat(p1Luna.at("/result/pass").asBoolean()).isTrue();
		assertThat(p1Mini.at("/result/pass").asBoolean()).isTrue();
		assertThat(totals().totalRequests()).isEqualTo(4);

		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, freeze));
		assertThat(p2.at("/result/chatRequests").asInt()).isEqualTo(22);
		assertThat(p2.at("/result/promptVersion").asText()).isEqualTo("v3");
		assertThat(totals().totalRequests()).isEqualTo(26);

		Map<String, JsonNode> arms = new LinkedHashMap<>();
		for (Step arm : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D)) {
			arms.put(arm.arm, read(run(arm, reviewed(settings(arm.model), freeze), freeze)));
		}
		JsonNode p4 = read(run(Step.P4_SECURITY, freeze));

		// Cache isolation: no arm reused another arm's replies.
		arms.values().forEach(r -> {
			assertThat(r.at("/result/chatRequests").asInt()).isEqualTo(24);
			assertThat(r.at("/result/cacheHits").asInt()).isZero();
			assertThat(r.at("/result/stopped").isNull()).isTrue();
		});
		assertThat(p4.at("/result/chatRequests").asInt()).isEqualTo(27);
		assertThat(p4.at("/result/distinctRequests").asInt()).isEqualTo(27);
		assertThat(totals().totalRequests()).isEqualTo(4 + 22 + 96 + 27);
		assertThat(totals().unsettledRequests()).isZero();
		Batch5cProtocol.LedgerView view = Batch5cProtocol.view(ledgerPath());
		assertThat(view.attemptsByModel()).containsEntry("gpt-6-luna", 2L + 22 + 48 + 27).containsEntry("gpt-4o-mini",
				2L + 48);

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
	}

	@Test
	void everyRequestHasTheArmsExactShape() throws IOException {
		Freeze freeze = fixture();
		run(Step.P1_LUNA, freeze);
		run(Step.P1_MINI, freeze);
		run(Step.P2_DEVELOPMENT, freeze);
		run(Step.P3_ARM_C, reviewed(settings(Batch5cProtocol.MINI), freeze), freeze);
		for (JsonNode request : received) {
			boolean luna = Batch5cProtocol.LUNA.equals(request.path("model").asText());
			assertThat(request.path("messages").get(0).path("role").asText()).isEqualTo("developer");
			assertThat(request.path("messages")).hasSize(2);
			assertThat(request.at("/response_format/type").asText()).isEqualTo("json_schema");
			assertThat(request.has("max_tokens")).isFalse();
			assertThat(request.has("temperature")).isFalse();
			assertThat(request.has("seed")).isFalse();
			int cap = request.path("max_completion_tokens").asInt();
			assertThat(cap).isIn(1000, Batch5cProtocol.MINIMAL_OUTPUT_CAP);
			if (luna) {
				assertThat(request.path("reasoning_effort").asText()).isEqualTo("none");
			} else {
				assertThat(request.has("reasoning_effort")).isFalse();
			}
		}
	}

	@Test
	void labelsAuthorshipAndNotesNeverReachARequest() throws IOException {
		Freeze freeze = fixture();
		run(Step.P2_DEVELOPMENT, freeze);
		run(Step.P3_ARM_B, reviewed(settings(Batch5cProtocol.LUNA), freeze), freeze);
		assertThat(bodies).hasSize(22 + 24);
		List<String> forbidden = new ArrayList<>(Batch5cFixtures.MARKERS);
		for (Batch5cCase c : Batch5cLiveRun.developmentCases(REPOSITORY)) {
			Stream.of(c.labels().notes(), c.labels().expectedDisagreement(), c.labels().acceptableLimitations(),
					c.labels().legitimateGaps(), c.about().aiAssistance(), c.about().authorship(), c.about().source())
					.filter(text -> text != null && text.length() > 12).forEach(forbidden::add);
		}
		forbidden.addAll(List.of("Legitimate gaps", "Credit-worthy", "never sent to the model", "Authorship",
				"owner, independent", "AI-generated"));
		for (String body : bodies) {
			for (String marker : forbidden) {
				assertThat(body).doesNotContain(marker);
			}
		}
	}

	@Test
	void checkOnlyPlansEveryPhaseWithoutSendingOrReadingTheKey() throws IOException {
		Freeze freeze = fixture();
		// A key file that could not be read as a key: check-only never reads it.
		String notAKey = "not a key";
		for (Step step : Step.values()) {
			Map<String, String> s = step.heldout() ? reviewed(settings(step.model), freeze) : settings(step.model);
			String out = Batch5cLiveRun.checkOnly(write(s, notAKey), step, REPOSITORY, true, freeze);
			assertThat(out).contains("Nothing was sent and the key file was not read")
					.contains("at most " + Batch5cProtocol.ceiling(Batch5cProtocol.Design.FULL, step, 0));
			if (step == Step.P4_SECURITY) {
				assertThat(out).contains("Would send at most 27 requests");
			}
			if (step == Step.P1_LUNA) {
				assertThat(out).contains("Would send at most 2 requests");
			}
		}
		assertThat(received).isEmpty();
		assertThat(totals().totalRequests()).isZero();
	}

	@Test
	void heldOutPhasesAndTheSecuritySuiteRefuseUntilTheFreezeIsCommitted() throws IOException {
		Freeze committed = Freeze.committed(REPOSITORY);
		assertThat(committed.v3Sha256()).as("v3 is not frozen in this pull request").isNull();
		assertThat(committed.manifestSha256()).as("no held-out manifest is committed yet").isNull();
		for (Step step : List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D, Step.P4_SECURITY)) {
			assertThatThrownBy(() -> run(step, committed)).isInstanceOf(IllegalStateException.class)
					.hasMessageContaining("not frozen yet").hasMessageContaining("nothing was sent");
		}
		Freeze frozenButNoManifest = new Freeze(fixture().v3Sha256(), null, null, committed.committedDir(),
				committed.heldoutDir());
		assertThatThrownBy(() -> run(Step.P3_ARM_A, frozenButNoManifest)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("manifest is not committed yet");
		assertThat(received).isEmpty();
	}

	@Test
	void aV3ChangeAfterTheFreezeIsRefused() throws IOException {
		Freeze freeze = fixture();
		Freeze other = new Freeze("0".repeat(64), freeze.manifestSha256(), null, freeze.committedDir(),
				freeze.heldoutDir());
		for (Step step : List.of(Step.P3_ARM_B, Step.P4_SECURITY)) {
			assertThatThrownBy(() -> run(step, reviewed(settings(step.model), freeze), other))
					.isInstanceOf(IllegalStateException.class).hasMessageContaining("does not match its frozen SHA-256");
		}
		assertThat(received).isEmpty();
	}

	@Test
	void anyDifferenceFromTheManifestRefusesTheHeldOutPhase() throws IOException {
		Freeze freeze = fixture();
		Map<String, String> s = reviewed(settings(Batch5cProtocol.LUNA), freeze);
		Path c07 = freeze.heldoutDir().resolve("C07.md");
		String original = Files.readString(c07);

		Files.writeString(c07, original.replace("Cloud engineer", "Cloud  engineer"));
		assertThatThrownBy(() -> run(Step.P3_ARM_A, s, freeze)).hasMessageContaining("C07.md differs from the manifest");
		Files.writeString(c07, original);

		Files.writeString(freeze.heldoutDir().resolve("C25.md"), "extra");
		assertThatThrownBy(() -> run(Step.P3_ARM_A, s, freeze)).hasMessageContaining("unexpected files");
		Files.delete(freeze.heldoutDir().resolve("C25.md"));

		Files.delete(c07);
		assertThatThrownBy(() -> run(Step.P3_ARM_A, s, freeze)).hasMessageContaining("C07.md is missing");
		Files.writeString(c07, original);

		Path committed = freeze.committedDir().resolve(Batch5cHeldout.MANIFEST);
		Files.writeString(committed, Files.readString(committed) + "\n");
		assertThatThrownBy(() -> run(Step.P3_ARM_A, s, freeze))
				.hasMessageContaining("does not match its frozen SHA-256");
		assertThat(received).isEmpty();
	}

	@Test
	void theLeakCheckNeedsTheOwnersRecordedReview() throws IOException {
		Freeze freeze = fixture();
		assertThatThrownBy(() -> run(Step.P3_ARM_A, freeze)).isInstanceOf(IllegalStateException.class)
				.hasMessageContaining("the leak check found").hasMessageContaining(Batch5cProtocol.LEAK_HITS_REVIEWED);
		assertThat(received).isEmpty();
	}

	@Test
	void twoTransientErrorsInARowStopThePhaseAndTheLedgerKeepsBoth() throws IOException {
		script.add("500");
		script.add("503");
		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, fixture()));
		assertThat(p2.at("/result/stopped").asText()).isEqualTo("consecutive provider errors");
		assertThat(received).hasSize(2);
		assertThat(totals().totalRequests()).isEqualTo(2);
		assertThat(totals().unsettledRequests()).isEqualTo(2);
		assertThat(p2.at("/stop").asText()).contains("reconcile");

		// Every attempt counts: the next step refuses until the owner has reconciled them.
		assertThatThrownBy(() -> run(Step.P2_DEVELOPMENT, fixture())).hasMessageContaining("2 unsettled attempts");
		Map<String, String> reconciled = settings(Batch5cProtocol.LUNA);
		reconciled.put(Batch5cProtocol.UNSETTLED_RECONCILED, "2");
		JsonNode rerun = read(run(Step.P2_DEVELOPMENT, reconciled, fixture()));
		assertThat(rerun.at("/result/chatRequests").asInt()).isEqualTo(22);
		assertThat(totals().totalRequests()).isEqualTo(24);
	}

	@Test
	void anErrorThatIsNotTransientStopsThePhaseAtOnce() throws IOException {
		for (String failure : List.of("400", "length", "model")) {
			received.clear();
			script.clear();
			script.add(failure);
			Map<String, String> s = settings(Batch5cProtocol.LUNA);
			s.put("ai.budget.ledger-path", temp.resolve("batch5c/ledger-" + failure + "/ledger.json").toString());
			s.put("ai.live.cache-dir", temp.resolve("batch5c/cache-" + failure).toString());
			JsonNode p2 = read(run(Step.P2_DEVELOPMENT, s, fixture()));
			assertThat(p2.at("/result/stopped").asText()).as(failure).isEqualTo("an error that is not transient");
			assertThat(received).as(failure).hasSize(1);
		}
	}

	@Test
	void theCostCapStopsARunMidway() throws IOException {
		Map<String, String> s = settings(Batch5cProtocol.LUNA);
		s.put("ai.budget.max-cost-usd", "0.003");
		JsonNode p2 = read(run(Step.P2_DEVELOPMENT, s, fixture()));
		assertThat(p2.at("/result/stopped").asText()).isEqualTo("budget");
		// Each attempt settles to 900 + 150 tokens (USD 0.000165); a reservation is at most USD 0.0013.
		assertThat(received).hasSizeBetween(2, 21);
		assertThat(totals().totalRequests()).isEqualTo(received.size());
		assertThat(totals().costMicroUsd()).isEqualTo(165L * received.size()).isLessThanOrEqualTo(3000);
		assertThat(3000 - totals().costMicroUsd()).as("stopped only when one more could exceed the cap")
				.isLessThan(1300);
	}

	@Test
	void aPrivateFileOthersCanReadRefusesTheRunBeforeAnythingIsSent() throws IOException {
		run(Step.P1_LUNA, fixture());
		Path cache = temp.resolve("batch5c/cache/stray.json");
		Files.writeString(cache, "{}");
		Files.setPosixFilePermissions(cache, PosixFilePermissions.fromString("rw-r--r--"));
		int before = received.size();
		assertThatThrownBy(() -> run(Step.P2_DEVELOPMENT, fixture())).hasMessageContaining("accessible to group or others");
		assertThat(received).hasSize(before);
	}

	@Test
	void everyPrivateFileIsOwnerOnlyFromCreation() throws IOException {
		Freeze freeze = fixture();
		run(Step.P1_LUNA, freeze);
		run(Step.P2_DEVELOPMENT, freeze);
		run(Step.P4_SECURITY, freeze);
		for (String dir : List.of("ledger", "cache", "reports")) {
			Path root = temp.resolve("batch5c").resolve(dir);
			try (Stream<Path> walk = Files.walk(root)) {
				for (Path p : walk.toList()) {
					assertThat(permissions(p)).as(p.toString()).isEqualTo(Files.isDirectory(p) ? "rwx------" : "rw-------");
				}
			}
		}
		assertThat(permissions(temp.resolve("batch5c"))).isEqualTo("rwx------");
	}

	@Test
	void eachProtocolRefusesTheOthersFile() throws IOException {
		Path batch5c = write(settings(Batch5cProtocol.LUNA), "sk-test-not-a-real-key");
		assertThatThrownBy(() -> Batch5bLiveRun.execute(batch5c, Batch5bProtocol.Step.SCHEMA_CHECK, REPOSITORY, true))
				.hasMessageContaining("ai.live.protocol must be batch5b");
		Map<String, String> batch5b = settings(Batch5cProtocol.LUNA);
		batch5b.put("ai.live.protocol", "batch5b");
		assertThatThrownBy(() -> run(Step.P1_LUNA, batch5b, fixture()))
				.hasMessageContaining("needs ai.live.protocol=batch5c");
		assertThat(received).isEmpty();
	}

	@Test
	void aLiveRunUsesOnlyTheCommittedFreeze() throws IOException {
		Freeze freeze = fixture();
		assertThatThrownBy(() -> Batch5cLiveRun.execute(write(settings(Batch5cProtocol.LUNA), "sk-test"),
				Step.P1_LUNA, REPOSITORY, false, freeze)).hasMessageContaining("uses only the committed freeze");
		assertThat(received).isEmpty();
	}

	@Test
	void aRerunOfACompletedArmSendsNothing() throws IOException {
		Freeze freeze = fixture();
		run(Step.P2_DEVELOPMENT, freeze);
		JsonNode again = read(run(Step.P2_DEVELOPMENT, freeze));
		assertThat(again.at("/result/chatRequests").asInt()).isZero();
		assertThat(again.at("/result/cacheHits").asInt()).isEqualTo(22);
		assertThat(totals().totalRequests()).isEqualTo(22);
	}

}
