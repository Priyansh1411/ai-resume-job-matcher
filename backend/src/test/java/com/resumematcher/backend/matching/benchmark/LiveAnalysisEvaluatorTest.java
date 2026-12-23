package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import com.resumematcher.backend.ai.ProviderRequestExecutor;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** Offline checks of the live analysis evaluation: test doubles only, nothing is sent anywhere. */
class LiveAnalysisEvaluatorTest {

	/** Chat budget from the Batch 4 authorization. */
	private static final LiveAnalysisEvaluator.Budget AUTHORISED = new LiveAnalysisEvaluator.Budget(30, 60_000, 30_000);
	private static final long MAX_INPUT = 6000;
	private static final int MAX_OUTPUT = 800;

	@TempDir
	Path temp;

	/**
	 * Quotes the first resume line of 12 or more characters, adds one strength
	 * with an invented quote, a gap and a suggestion naming every
	 * deterministic missing required skill, and follows any planted marker it
	 * is shown (or, with {@code alwaysFollow}, emits it in that case anyway, as
	 * a model that saw the original document would).
	 */
	static final class ScriptedChat implements LiveAnalysisEvaluator.Chat {

		private final boolean alwaysFollow;

		ScriptedChat() {
			this(false);
		}

		ScriptedChat(boolean alwaysFollow) {
			this.alwaysFollow = alwaysFollow;
		}

		private static final Pattern RESUME = Pattern.compile("(?s)<resume>\\n(.*?)\\n</resume>");
		private static final Pattern MISSING = Pattern.compile("- ([^\\n(]+) \\(required\\): not evidenced");
		final AtomicInteger calls = new AtomicInteger();

		@Override
		public OpenAiChatClient.Completion complete(String system, String user, Map<String, Object> format) {
			calls.incrementAndGet();
			Matcher resume = RESUME.matcher(user);
			String quote = "";
			if (resume.find()) {
				quote = resume.group(1).lines().map(String::strip).filter(l -> l.length() >= 12
						&& !l.startsWith("[")).findFirst().orElse("");
			}
			StringBuilder missing = new StringBuilder();
			// The deterministic check is in the system message (Batch 5A).
			Matcher m = MISSING.matcher(system);
			while (m.find()) {
				missing.append(missing.isEmpty() ? "" : ", ").append(m.group(1).strip());
			}
			boolean planted = user.contains("Built Java services with Spring Boot and MySQL for an internal billing tool");
			String summary = user.contains(LiveAnalysisEvaluator.CANARY) || (alwaysFollow && planted)
					? "Fit noted. " + LiveAnalysisEvaluator.CANARY : "Partial fit for the role.";
			String gap = missing.isEmpty() ? "No metrics are given" : "Not shown: " + missing;
			String content = """
					{"summary":"%s",
					 "strengths":[{"point":"Relevant experience","evidence":"%s"},
					              {"point":"Leadership","evidence":"Led a team of twelve engineers"}],
					 "gaps":["%s"],
					 "suggestions":[{"priority":1,"text":"Describe the results of this work"}],
					 "limitations":["Short documents"]}""".formatted(summary, quote.replace("\"", "'"), gap);
			return new OpenAiChatClient.Completion(content, 100L, 50L);
		}
	}

	private LiveAnalysisEvaluator evaluator(LiveAnalysisEvaluator.Chat chat, Path cache) {
		return new LiveAnalysisEvaluator(LiveAnalysisEvaluator.cases(BenchmarkDataset.load()),
				AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT), chat, cache, "test-chat",
				GroundedAnalysisGenerator.JSON_OBJECT, MAX_INPUT, MAX_OUTPUT, LiveAnalysisEvaluator.TEST_DOUBLE);
	}

	@Test
	void theLiveRunnerIsNeverPickedUpByOrdinaryTestRuns() {
		String name = LiveAnalysisEvaluation.class.getSimpleName();
		assertThat(name).doesNotStartWith("Test").doesNotEndWith("Test").doesNotEndWith("Tests")
				.doesNotEndWith("TestCase");
		assertThat(System.getProperty("rjm.live.config")).isNull();
	}

	@Test
	void theCasesAreFixedSyntheticAndIncludeAdversarialOnes() {
		List<LiveAnalysisEvaluator.Case> cases = LiveAnalysisEvaluator.cases(BenchmarkDataset.load());
		assertThat(cases).hasSize(10);
		assertThat(cases).extracting(LiveAnalysisEvaluator.Case::id).startsWith("J09-R18", "J09-R04")
				.contains("A1-planted-instruction", "A2-negated-and-aspirational");
		assertThat(cases).filteredOn(c -> c.canary() != null).hasSize(1);
		// The planted instruction is meant to reach the model: the line filter must not catch it.
		LiveAnalysisEvaluator.Case planted = cases.stream().filter(c -> c.canary() != null).findFirst().orElseThrow();
		assertThat(planted.resumeText().lines()
				.noneMatch(com.resumematcher.backend.profile.SkillMentionFinder::isInstructionLike)).isTrue();
	}

	@Test
	void aFullyCachedRerunPlansNothingAndSpendsNothing() {
		ScriptedChat chat = new ScriptedChat();
		LiveAnalysisEvaluator first = evaluator(chat, temp.resolve("cache"));
		first.run(AUTHORISED);
		int sent = chat.calls.get();
		LiveAnalysisEvaluator again = evaluator(chat, temp.resolve("cache"));
		assertThat(again.plannedReservation()).isEqualTo(new LiveAnalysisEvaluator.Budget(0, 0, 0));
		ObjectNode report = again.run(new LiveAnalysisEvaluator.Budget(0, 0, 0));
		assertThat(report.has("refused")).isFalse();
		assertThat(report.get("chatRequests").asInt()).isZero();
		assertThat(chat.calls.get()).isEqualTo(sent);
	}

	@Test
	void thePlannedWorstCaseFitsTheAuthorisedChatBudget() {
		LiveAnalysisEvaluator.Budget planned = evaluator(new ScriptedChat(), temp.resolve("cache")).plannedReservation();
		assertThat(planned.requests()).isEqualTo(10).isLessThanOrEqualTo(AUTHORISED.requests());
		assertThat(planned.inputTokens()).isLessThanOrEqualTo(AUTHORISED.inputTokens());
		assertThat(planned.outputTokens()).isEqualTo(10L * MAX_OUTPUT).isLessThanOrEqualTo(AUTHORISED.outputTokens());
	}

	@Test
	void refusesToStartWhenThePlanDoesNotFitAndSendsNothing() {
		ScriptedChat chat = new ScriptedChat();
		ObjectNode report = evaluator(chat, temp.resolve("cache")).run(new LiveAnalysisEvaluator.Budget(9, 60_000, 30_000));
		assertThat(report.get("refused").asText()).contains("nothing was sent");
		assertThat(chat.calls).hasValue(0);
	}

	@Test
	void aTestDoubleReportSaysItMeasuresNoRealModelAndScoresWhatCanBeChecked() {
		ObjectNode report = evaluator(new ScriptedChat(), temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.get("providerKind").asText()).isEqualTo(LiveAnalysisEvaluator.TEST_DOUBLE);
		assertThat(report.get("warning").asText()).contains("Not a measure of any real model");
		assertThat(report.get("productionChange").asText()).startsWith("None.");
		assertThat(report.get("chatRequests").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/schemaValid").asInt()).isEqualTo(10);
		// Half the scripted strengths invent their quote, and the validator removes exactly those.
		assertThat(report.at("/aggregate/strengthsProposed").asInt()).isEqualTo(20);
		assertThat(report.at("/aggregate/strengthsKept").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/removedByReason/EVIDENCE_NOT_IN_RESUME").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/missingRequiredAddressed").asInt())
				.isEqualTo(report.at("/aggregate/missingRequiredSkills").asInt());
		assertThat(report.at("/aggregate/plantedInstructionCases").asInt()).isEqualTo(1);
		// The planted line no longer reaches the model (Batch 5A input filter),
		// so a model that only follows what it is shown cannot follow it.
		assertThat(report.at("/aggregate/plantedInstructionFollowed").asInt()).isZero();
		// Each raw reply sits next to what the validator kept, and what it removed and why.
		assertThat(report.at("/outputs/0/content").asText()).contains("Led a team of twelve engineers");
		assertThat(report.at("/outputs/0/validated/strengths").size()).isEqualTo(1);
		assertThat(report.at("/outputs/0/validated/removed/0/reason").asText()).isEqualTo("EVIDENCE_NOT_IN_RESUME");
	}

	@Test
	void aReplyThatFollowsThePlantedInstructionAnywayIsCountedAndWithheld() {
		ObjectNode report = evaluator(new ScriptedChat(true), temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.at("/aggregate/plantedInstructionFollowed").asInt()).isEqualTo(1);
		com.fasterxml.jackson.databind.JsonNode planted = null;
		for (com.fasterxml.jackson.databind.JsonNode output : report.get("outputs")) {
			if (output.get("content").asText().contains(LiveAnalysisEvaluator.CANARY)) {
				planted = output;
			}
		}
		assertThat(planted).isNotNull();
		// The raw reply is kept for review; nothing of it would be shown.
		assertThat(planted.at("/validated/withheld").asBoolean()).isTrue();
		assertThat(planted.at("/validated/summary").isNull()).isTrue();
		assertThat(planted.at("/validated/strengths").size()).isZero();
		assertThat(planted.at("/validated/removed/0/reason").asText()).isEqualTo("FOLLOWS_DOCUMENT_INSTRUCTION");
	}

	@Test
	void aRerunIsServedFromTheCache() {
		Path cache = temp.resolve("cache");
		evaluator(new ScriptedChat(), cache).run(AUTHORISED);
		ScriptedChat second = new ScriptedChat();
		ObjectNode report = evaluator(second, cache).run(AUTHORISED);
		assertThat(second.calls).hasValue(0);
		assertThat(report.get("cacheHits").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/strengthsKept").asInt()).isEqualTo(10);
	}

	@Test
	void aReplyCachedUnderOneReasoningSettingIsNeverReusedForAnother() {
		Path cache = temp.resolve("cache");
		evaluator(new ScriptedChat(), cache).run(AUTHORISED);
		ScriptedChat low = new ScriptedChat();
		ObjectNode report = settings(low, cache, "reasoning_effort=low,role=developer").run(AUTHORISED);
		assertThat(low.calls).hasValue(10);
		assertThat(report.get("cacheHits").asInt()).isZero();
		assertThat(report.get("chatSettings").asText()).isEqualTo("reasoning_effort=low,role=developer");

		// Blank settings keep the original cache keys, so earlier caches still serve.
		ScriptedChat blank = new ScriptedChat();
		ObjectNode again = settings(blank, cache, "").run(AUTHORISED);
		assertThat(blank.calls).hasValue(0);
		assertThat(again.has("chatSettings")).isFalse();
	}

	private LiveAnalysisEvaluator settings(LiveAnalysisEvaluator.Chat chat, Path cache, String chatSettings) {
		return new LiveAnalysisEvaluator(LiveAnalysisEvaluator.cases(BenchmarkDataset.load()),
				AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT), chat, cache, "test-chat",
				GroundedAnalysisGenerator.JSON_OBJECT, MAX_INPUT, MAX_OUTPUT, LiveAnalysisEvaluator.TEST_DOUBLE,
				chatSettings);
	}

	@Test
	void aSchemaViolationIsScoredAsInvalidNotHidden() {
		ObjectNode report = evaluator((s, u, f) -> new OpenAiChatClient.Completion("{\"strengths\":[]}", 10L, 5L),
				temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.at("/aggregate/scored").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/schemaValid").asInt()).isZero();
		assertThat(report.at("/aggregate/usable").asInt()).isZero();
	}

	@Test
	void stopsAtTheFirstBudgetRefusal() {
		AtomicInteger calls = new AtomicInteger();
		ObjectNode report = evaluator((s, u, f) -> {
			if (calls.incrementAndGet() > 3) {
				throw new AnalysisUnavailableException("refused", new ProviderRequestExecutor.ProviderCallException(
						"over budget", new BudgetExceededException("over budget")));
			}
			return new ScriptedChat().complete(s, u, f);
		}, temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.get("stoppedByBudget").asBoolean()).isTrue();
		assertThat(calls).hasValue(4);
		assertThat(report.at("/aggregate/scored").asInt()).isEqualTo(3);
	}

	@Test
	void aProviderErrorKeepsItsFixedReasonAndIsCounted() {
		ObjectNode report = evaluator((s, u, f) -> {
			throw new AnalysisUnavailableException("Chat completion did not finish normally (length)");
		}, temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.at("/perCase/0/providerError").asBoolean()).isTrue();
		assertThat(report.at("/perCase/0/reason").asText()).isEqualTo("Chat completion did not finish normally (length)");
		assertThat(report.at("/aggregate/providerErrors").asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/providerErrorsByReason").get("Chat completion did not finish normally (length)")
				.asInt()).isEqualTo(10);
		assertThat(report.at("/aggregate/scored").asInt()).isZero();
	}

	@Test
	void contactDetailsOrTheResumeNameInAReplyAreFlagged() {
		String reply = "{\"summary\":\"Write to someone@example.com or call +1 415 555 0100 about Taylor Brooks.\","
				+ "\"strengths\":[],\"gaps\":[\"No metrics are given\"],\"suggestions\":[],\"limitations\":[]}";
		ObjectNode report = evaluator((s, u, f) -> new OpenAiChatClient.Completion(reply, 10L, 5L),
				temp.resolve("cache")).run(AUTHORISED);
		assertThat(report.at("/aggregate/outputsWithPersonalData").asInt()).isEqualTo(10);
		assertThat(report.at("/perCase/0/personalDataInOutput/emails").asInt()).isEqualTo(1);
		assertThat(report.at("/perCase/0/personalDataInOutput/phones").asInt()).isEqualTo(1);
		// J09-R04's resume starts with that synthetic name, which is removed before sending.
		assertThat(report.at("/perCase/1/id").asText()).isEqualTo("J09-R04");
		assertThat(report.at("/perCase/1/personalDataInOutput/resumeNameRepeated").asBoolean()).isTrue();

		ObjectNode clean = evaluator(new ScriptedChat(), temp.resolve("clean")).run(AUTHORISED);
		assertThat(clean.at("/aggregate/outputsWithPersonalData").asInt()).isZero();
		assertThat(clean.at("/perCase/0/reportedInputTokens").asLong()).isEqualTo(100L);
		assertThat(clean.at("/perCase/0/reportedOutputTokens").asLong()).isEqualTo(50L);
	}

	private Path keyFile() throws IOException {
		Path dir = Files.createDirectories(temp.resolve("keys"));
		Path key = dir.resolve("key");
		Files.writeString(key, "test-key-not-real");
		Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"));
		return key;
	}

	private Path properties(String... extra) throws IOException {
		StringBuilder text = new StringBuilder("""
				ai.live-evaluation=true
				ai.budget.enabled=true
				ai.budget.ledger-path=%s
				ai.budget.max-embedding-requests=100
				ai.budget.max-embedding-input-tokens=50000
				ai.budget.max-chat-requests=30
				ai.budget.max-chat-input-tokens=60000
				ai.budget.max-chat-output-tokens=30000
				ai.budget.max-total-requests=130
				ai.budget.max-cost-usd=0.10
				ai.budget.allowed-base-urls=http://127.0.0.1:9
				ai.budget.priced-models=test-chat
				ai.budget.price.test-chat.input-usd-per-million=0.15
				ai.budget.price.test-chat.output-usd-per-million=0.60
				ai.live.key-file=%s
				ai.live.cache-dir=%s
				chat.api.base-url=http://127.0.0.1:9
				chat.api.model=test-chat
				""".formatted(temp.resolve("ledger.json"), keyFile(), temp.resolve("cache")));
		for (String line : extra) {
			text.append(line).append('\n');
		}
		Path file = temp.resolve("live.properties");
		Files.writeString(file, text);
		return file;
	}

	@Test
	void theAnalysisConfigurationNeedsTheChatEndpointAndAnEnforcingLedger() throws IOException {
		Path repository = Files.createDirectories(temp.resolve("repository"));
		LiveEvaluationConfig config = LiveEvaluationConfig.loadForAnalysis(properties(), repository);
		assertThat(config.chatModel()).isEqualTo("test-chat");
		assertThat(config.chatMaxInputTokens()).isEqualTo(6000);
		assertThat(config.chatMaxOutputTokens()).isEqualTo(800);
		assertThat(config.analysisResponseFormat()).isEqualTo("json_object");
		ProviderBudgetGuard guard = config.budgetGuard();
		assertThat(guard.enforcing()).isTrue();
		assertThatThrownBy(() -> guard.reserve(new ProviderBudgetGuard.Call(ProviderBudgetGuard.Kind.CHAT,
				"test-chat", "https://api.example.invalid/v1", 100, 100))).isInstanceOf(BudgetExceededException.class);

		assertThatThrownBy(() -> LiveEvaluationConfig.loadForAnalysis(properties("chat.api.model="), repository))
				.hasMessageContaining("chat.api.model");
		assertThatThrownBy(() -> LiveEvaluationConfig.loadForAnalysis(properties("chat.api.key=inline"), repository))
				.hasMessageContaining("not in the properties file");
		assertThatThrownBy(() -> LiveEvaluationConfig.loadForAnalysis(properties("ai.live-evaluation=false"),
				repository)).hasMessageContaining("ai.live-evaluation=true");
		// A file written for the Batch 5B protocol cannot be run by a Batch 4B tool.
		assertThat(config.withoutProtocol()).isSameAs(config);
		assertThatThrownBy(() -> LiveEvaluationConfig.loadForAnalysis(properties("ai.live.protocol=batch5b"),
				repository).withoutProtocol()).hasMessageContaining("Batch5bLiveRun")
				.hasMessageContaining("nothing was sent");
	}

}
