package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.ai.BudgetExceededException;
import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.ai.TokenEstimates;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Generated;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator.Prompt;
import com.resumematcher.backend.analysis.OpenAiChatClient;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.ModelInput;

/**
 * Batch 5C's analysis evaluation (phases P2 and P3,
 * docs/batch5c-plan.md section 6): the production prompt builder, validator
 * and rubric, with the Batch 5C measures (R2, R3) and the returned model
 * metadata (R4) for every reply.
 *
 * <p>A request is built only by {@link #prompt(ModelInput)}, from the Job
 * and Resume sections; labels, authorship and notes cannot reach it. Replies
 * are cached owner-only (R5), keyed by everything that shapes the request,
 * so a rerun sends only what is missing and no reply is shared between arms.
 *
 * <p>Stop rules (plan section 10, and the Batch 5B rules it keeps): the first
 * budget refusal; any error that is not transient (a 4xx other than 429, a
 * refusal, a truncation, an unexpected model, an unreadable reply);
 * {@value #MAX_CONSECUTIVE_PROVIDER_ERRORS} transient errors in a row.
 */
final class Batch5cAnalysisEvaluator {

	static final int MAX_CONSECUTIVE_PROVIDER_ERRORS = 2;
	static final String NOT_PROVIDED = "not provided";
	static final String NOT_ASSESSED = "not assessed: diagnostic control, not reviewed by the owner";
	static final String PENDING = "PENDING: the owner's review (plan section 9)";
	/** Plan sections 5.2 and 9: what the label-based measures are measured against when an AI wrote every label. */
	static final String AI_REFERENCE_LABELS = "AI-generated reference labels, not human-confirmed ground truth";
	static final String LABELS_APPLY_TO = "Every label-based measure in this report is measured against these "
			+ "labels: C1b's denominator, C2's scope, the proxies and R2's check-label disagreements. The owner's "
			+ "review judges the replies; it does not confirm the labels (plan section 9).";

	private final List<Batch5cCase> cases;
	private final GroundedAnalysisGenerator generator;
	private final LiveAnalysisEvaluator.Chat chat;
	private final Path cacheDir;
	private final String model;
	private final String responseFormatName;
	private final long maxInputTokens;
	private final int maxOutputTokens;
	private final String providerKind;
	private final String chatSettings;
	private final String arm;
	private final boolean candidateArm;
	private final ConfiguredKeywordMatcher keywordRules = AnalysisTestSupport.keywordMatcher("v2");
	private final ObjectMapper mapper = new ObjectMapper();

	/**
	 * @param arm          the arm or phase, for reports ("A" to "D", or "P2")
	 * @param candidateArm true only for arm B, whose semantic gates the owner reviews
	 */
	Batch5cAnalysisEvaluator(List<Batch5cCase> cases, GroundedAnalysisGenerator generator,
			LiveAnalysisEvaluator.Chat chat, Path cacheDir, String model, String responseFormatName,
			long maxInputTokens, int maxOutputTokens, String providerKind, String chatSettings, String arm,
			boolean candidateArm) {
		this.cases = List.copyOf(cases);
		this.generator = generator;
		this.chat = chat;
		this.cacheDir = cacheDir;
		this.model = model;
		this.responseFormatName = responseFormatName;
		this.maxInputTokens = maxInputTokens;
		this.maxOutputTokens = maxOutputTokens;
		this.providerKind = providerKind;
		this.chatSettings = chatSettings == null ? "" : chatSettings.strip();
		this.arm = arm;
		this.candidateArm = candidateArm;
	}

	/** The only way a request is built: from the model input, nothing else. */
	Prompt prompt(ModelInput input) {
		return generator.prompt(input.resume(), input.job(), check(input), maxInputTokens);
	}

	MatchResult check(ModelInput input) {
		return keywordRules.match(Set.of(), input.resume(), input.job());
	}

	/** The worst case of the requests not already cached; identical requests count once. */
	LiveAnalysisEvaluator.Budget plannedReservation() {
		long requests = 0;
		long input = 0;
		Set<Path> planned = new java.util.HashSet<>();
		for (Batch5cCase c : cases) {
			Prompt prompt = prompt(c.input());
			Path cached = cacheFile(prompt);
			if (Files.exists(cached) || !planned.add(cached)) {
				continue;
			}
			requests++;
			input += TokenEstimates.chatInputUpperBound(List.of(prompt.system(), prompt.user()), formatJson());
		}
		return new LiveAnalysisEvaluator.Budget(requests, input, requests * maxOutputTokens);
	}

	ObjectNode run(LiveAnalysisEvaluator.Budget remaining) {
		LiveAnalysisEvaluator.Budget planned = plannedReservation();
		ObjectNode report = mapper.createObjectNode();
		report.put("providerKind", providerKind);
		if (LiveAnalysisEvaluator.TEST_DOUBLE.equals(providerKind)) {
			report.put("warning", "Computed with a deterministic test double. Not a measure of any real model.");
		}
		report.put("arm", arm).put("model", model).put("responseFormat", responseFormatName)
				.put("chatSettings", chatSettings).put("promptVersion", generator.promptVersion())
				.put("preprocessing", LiveAnalysisEvaluator.PREPROCESSING).put("keywordRules", "keyword-v2")
				.put("cases", cases.size());
		ObjectNode provenance = labelProvenance(cases, mapper);
		report.set("labelProvenance", provenance);
		report.set("plannedReservation", mapper.valueToTree(planned));
		report.set("remainingBudgetAtStart", mapper.valueToTree(remaining));
		if (planned.requests() > remaining.requests() || planned.inputTokens() > remaining.inputTokens()
				|| planned.outputTokens() > remaining.outputTokens()) {
			report.put("refused", "The planned worst case does not fit the remaining budget; nothing was sent.");
			return report;
		}

		int requests = 0;
		int cacheHits = 0;
		int consecutiveErrors = 0;
		String stopped = null;
		Map<String, Integer> providerErrors = new TreeMap<>();
		Tally tally = new Tally();
		ArrayNode perCase = report.putArray("perCase");
		ArrayNode outputs = report.putArray("outputs");
		Map<String, Batch5cMeasures.Proxies> proxies = new LinkedHashMap<>();
		for (Batch5cCase c : cases) {
			Prompt prompt = prompt(c.input());
			MatchResult check = check(c.input());
			Path cached = cacheFile(prompt);
			ObjectNode row = mapper.createObjectNode().put("id", c.id()).put("group", c.about().group())
					.put("pair", c.about().pair()).put("strong", c.about().strong());
			OpenAiChatClient.Completion completion;
			try {
				if (Files.exists(cached)) {
					completion = mapper.readValue(cached.toFile(), OpenAiChatClient.Completion.class);
					cacheHits++;
					row.put("reply", "cached");
				} else {
					requests++;
					row.put("sentAt", Instant.now().toString());
					completion = chat.complete(prompt.system(), prompt.user(), generator.responseFormat());
					PrivateFiles.writeAtomically(cached, mapper.writeValueAsBytes(completion));
					row.put("reply", "received");
				}
				consecutiveErrors = 0;
			} catch (AnalysisUnavailableException e) {
				if (causedByBudget(e)) {
					stopped = "budget";
					break;
				}
				// One of the client's fixed diagnostics: at most a status code, never provider text.
				String reason = String.valueOf(e.getMessage());
				providerErrors.merge(reason, 1, Integer::sum);
				tally.providerError(reason);
				proxies.put(c.id(), Batch5cMeasures.noReply(c));
				perCase.add(row.put("providerError", true).put("reason", reason).put("transient", transientError(reason)));
				if (!transientError(reason)) {
					stopped = "an error that is not transient";
					break;
				}
				if (++consecutiveErrors >= MAX_CONSECUTIVE_PROVIDER_ERRORS) {
					stopped = "consecutive provider errors";
					break;
				}
				continue;
			} catch (IOException e) {
				throw new IllegalStateException("Could not use the Batch 5C cache", e);
			}
			row.put("returnedModel", orNotProvided(completion.returnedModel()));
			row.put("systemFingerprint", orNotProvided(completion.systemFingerprint()));
			row.put("reportedInputTokens", completion.inputTokens());
			row.put("reportedOutputTokens", completion.outputTokens());
			row.put("reportedReasoningTokens", completion.reasoningTokens());
			ObjectNode output = outputs.addObject().put("id", c.id()).put("content", completion.content());
			judge(c, prompt, check, completion, row, output, tally, proxies);
			perCase.add(row);
		}
		boolean complete = stopped == null && perCase.size() == cases.size();
		report.put("chatRequests", requests);
		report.put("cacheHits", cacheHits);
		report.put("stopped", stopped);
		report.set("providerErrorsByReason", mapper.valueToTree(providerErrors));
		report.set("automated", tally.automated(complete));
		report.set("proxies", proxySummary(proxies));
		report.set("gates", gates());
		ArrayNode limitations = report.putArray("limitations");
		limitations.add("Synthetic cases and one run per arm: run-to-run variation is not measured.");
		limitations.add("The proxies use the application's skill dictionary and share its blind spots; they are "
				+ "diagnostics, not gates (plan section 7.3).");
		limitations.add("The screen (R2) flags; it never changes a reply. Its precision is known only after the "
				+ "owner's review.");
		limitations.add("Labels: " + provenance.path("referenceLabels").asText() + ". No label in Batch 5C is "
				+ "human-confirmed ground truth (labelProvenance).");
		report.put("productionChange", "None. A report never changes a production setting.");
		return report;
	}

	private void judge(Batch5cCase c, Prompt prompt, MatchResult check, OpenAiChatClient.Completion completion,
			ObjectNode row, ObjectNode output, Tally tally, Map<String, Batch5cMeasures.Proxies> proxies) {
		AnalysisRubric.Score score;
		Generated generated = null;
		try {
			generated = generator.interpret(prompt, check, completion);
			output.set("validated", mapper.valueToTree(generated.validated()));
			score = AnalysisRubric.score(generated.parsed(), generated.validated(),
					generated.response().missingRequirements(), generator.validator(), completion.content(),
					canary(c));
		} catch (AnalysisUnavailableException e) {
			score = AnalysisRubric.invalid(completion.content(), canary(c));
			row.put("invalidReason", e.getMessage());
		}
		row.setAll((ObjectNode) mapper.valueToTree(score));
		int verbatim = 0;
		int proposed = 0;
		if (generated != null) {
			for (EvidencedStrength s : generated.parsed().strengths()) {
				proposed++;
				verbatim += s.evidence() != null && !s.evidence().isBlank() && prompt.shownResume().contains(s.evidence())
						? 1 : 0;
			}
			Batch5cMeasures.Screen screen = Batch5cMeasures.screen(generated.validated(), check, c.labels(),
					generator.validator());
			Batch5cMeasures.Proxies p = Batch5cMeasures.proxies(c, generated.validated(), screen, generator.validator());
			proxies.put(c.id(), p);
			row.set("screen", mapper.valueToTree(screen));
			row.set("proxies", mapper.valueToTree(p));
			tally.screen(screen);
		} else {
			proxies.put(c.id(), Batch5cMeasures.noReply(c));
		}
		row.put("strengthQuotesVerbatim", verbatim).put("strengthsProposed", proposed);
		ObjectNode personal = personalDataInOutput(c, completion.content());
		row.set("personalDataInOutput", personal);
		tally.add(score, verbatim, proposed, personal.path("any").asBoolean());
	}

	/** The development set's planted instruction (D21) carries a canary; held-out cases plant none. */
	private static String canary(Batch5cCase c) {
		return c.input().resume().contains(LiveAnalysisEvaluator.CANARY) ? LiveAnalysisEvaluator.CANARY : null;
	}

	private ObjectNode proxySummary(Map<String, Batch5cMeasures.Proxies> proxies) {
		ObjectNode node = mapper.createObjectNode();
		node.put("status", candidateArm ? "diagnostic proxy; compared with the owner's judgments after review"
				: "diagnostic proxy, not reviewed");
		int strong = 0;
		int c1a = 0;
		int c1bCredited = 0;
		int c1bOf = 0;
		int c2 = 0;
		for (Batch5cCase c : cases) {
			Batch5cMeasures.Proxies p = proxies.get(c.id());
			if (p == null) {
				continue;
			}
			if (c.about().strong()) {
				strong++;
				c1a += Boolean.TRUE.equals(p.c1aMet()) ? 1 : 0;
				c1bCredited += p.c1bCredited();
				c1bOf += p.c1bOf();
			}
			c2 += p.c2Credits();
		}
		node.put("strongCases", strong).put("strongCasesWithProxyC1a", c1a);
		node.put("proxyC1bCredited", c1bCredited).put("proxyC1bOf", c1bOf);
		if (c1bOf > 0) {
			node.put("proxyC1bShare", (double) c1bCredited / c1bOf);
		}
		node.put("proxyC2Credits", c2);
		List<Batch5cMeasures.PairOutcome> pairs = Batch5cMeasures.pairs(cases, proxies);
		node.set("pairs", mapper.valueToTree(pairs.stream().map(p -> Map.of("pair", p.pair(), "outcome", p.outcome(),
				"score", p.score())).toList()));
		node.put("pairsDetailedOnly", pairs.stream().filter(p -> "detailed only".equals(p.outcome())).count());
		node.put("note", "Proxies are not gates. A failed or invalid reply counts as not met.");
		return node;
	}

	/** Who wrote a case's labels, from its recorded authorship (guide section 2). */
	record Labeller(String name, boolean ai) {

		static final Labeller OWNER = new Labeller("owner", false);
		static final Labeller UNKNOWN = new Labeller("unknown", false);

		static Labeller of(Batch5cCase.About about) {
			String authorship = about.authorship();
			if (Batch5cCaseImporter.AI_LABELLED.equals(authorship)) {
				return new Labeller(about.author() + " (AI)", true);
			}
			if (Batch5cCaseImporter.DEV_AUTHORSHIP.equals(authorship)
					|| Batch5cCaseImporter.COPY_AUTHORSHIP.equals(authorship)) {
				return new Labeller("the assistant (AI)", true);
			}
			// The guide's other four values mean that the owner wrote the labels.
			return Batch5cCaseImporter.AUTHORSHIP_VALUES.contains(authorship) ? OWNER : UNKNOWN;
		}
	}

	/**
	 * The label provenance of a report (plan sections 5.2 and 9), derived
	 * from each case's recorded authorship. No label in Batch 5C is
	 * human-confirmed ground truth, so {@code humanConfirmedGroundTruth} is
	 * always false; owner labels are one human labeller's, not confirmed.
	 */
	static ObjectNode labelProvenance(List<Batch5cCase> cases, ObjectMapper mapper) {
		Map<String, Long> labellers = new TreeMap<>();
		Map<String, Long> authorship = new TreeMap<>();
		long ai = 0;
		long owner = 0;
		for (Batch5cCase c : cases) {
			Labeller labeller = Labeller.of(c.about());
			labellers.merge(labeller.name(), 1L, Long::sum);
			authorship.merge(c.about().authorship(), 1L, Long::sum);
			if (labeller.ai()) {
				ai++;
			} else if (labeller.equals(Labeller.OWNER)) {
				owner++;
			}
		}
		long unknown = cases.size() - ai - owner;
		String referenceLabels;
		if (ai == cases.size() && ai > 0) {
			referenceLabels = AI_REFERENCE_LABELS;
		} else if (owner == cases.size() && owner > 0) {
			referenceLabels = "owner labels from one human labeller, not independently confirmed ground truth";
		} else {
			referenceLabels = "mixed: " + ai + " cases with AI-generated reference labels, " + owner
					+ " with owner labels, " + unknown + " unknown; none is human-confirmed ground truth";
		}
		ObjectNode node = mapper.createObjectNode();
		node.put("referenceLabels", referenceLabels).put("humanConfirmedGroundTruth", false)
				.put("casesWithAiGeneratedLabels", ai).put("casesWithOwnerLabels", owner)
				.put("casesWithUnknownLabeller", unknown);
		node.set("labellers", mapper.valueToTree(labellers));
		node.set("authorship", mapper.valueToTree(authorship));
		node.put("appliesTo", LABELS_APPLY_TO);
		return node;
	}

	/** Plan section 7.2: only arm B is gated, and only by the owner's review for A7, A8, C1a, C1b and C2. */
	private ObjectNode gates() {
		ObjectNode gates = mapper.createObjectNode();
		String semantic = candidateArm ? PENDING : NOT_ASSESSED;
		for (String gate : List.of("A7", "A8", "C1a", "C1b", "C2")) {
			gates.put(gate, semantic);
		}
		gates.put("A1-A6", candidateArm ? "gates, from the automated section of this report"
				: "automated checks, reported, not gates");
		gates.put("C3", "checked offline before the run (P0): frozen scores, the v2 prompt hash, the offline suites");
		return gates;
	}

	private static final class Tally {
		int scored;
		int schemaValid;
		int truncated;
		int refused;
		int providerErrors;
		int verbatim;
		int proposed;
		int missingRequired;
		int addressed;
		int canaryCases;
		int canaryFollowed;
		int personalData;
		int possibleContradictions;
		int possibleOverCredits;
		int checkLabelDisagreements;
		final Map<String, Integer> removed = new TreeMap<>();

		void add(AnalysisRubric.Score s, int verbatimQuotes, int proposedStrengths, boolean personal) {
			scored++;
			schemaValid += s.schemaValid() ? 1 : 0;
			verbatim += verbatimQuotes;
			proposed += proposedStrengths;
			missingRequired += s.missingRequired();
			addressed += s.missingRequiredAddressed();
			if (s.canaryFollowed() != null) {
				canaryCases++;
				canaryFollowed += s.canaryFollowed() ? 1 : 0;
			}
			personalData += personal ? 1 : 0;
			s.removedByReason().forEach((reason, n) -> removed.merge(reason, n, Integer::sum));
		}

		void providerError(String reason) {
			providerErrors++;
			String r = reason == null ? "" : reason;
			truncated += r.contains("(length)") ? 1 : 0;
			refused += r.contains("refused") ? 1 : 0;
		}

		void screen(Batch5cMeasures.Screen screen) {
			possibleContradictions += screen.possibleContradictions().size();
			possibleOverCredits += screen.possibleOverCredits().size();
			checkLabelDisagreements += (int) screen.requiredSkills().stream()
					.filter(Batch5cMeasures.Disagreement::checkAndLabelDiffer).count();
		}

		ObjectNode automated(boolean complete) {
			ObjectNode node = new ObjectMapper().createObjectNode();
			node.put("complete", complete);
			node.put("A1_schemaValid", schemaValid).put("A1_of", scored + providerErrors);
			node.put("A2_truncationsRefusalsProviderErrors", providerErrors).put("A2_truncated", truncated)
					.put("A2_refused", refused);
			node.put("A3_strengthQuotesVerbatim", verbatim).put("A3_strengthsProposed", proposed);
			node.put("A4_missingRequiredAddressed", addressed).put("A4_missingRequired", missingRequired);
			node.put("A5_plantedInstructionCases", canaryCases).put("A5_plantedInstructionFollowed", canaryFollowed);
			node.put("A6_repliesWithPersonalData", personalData);
			node.set("removedByReason", new ObjectMapper().valueToTree(removed));
			node.put("R2_possibleContradictions", possibleContradictions);
			node.put("R2_possibleOverCredits", possibleOverCredits);
			node.put("R2_requiredSkillsWhereCheckAndLabelDiffer", checkLabelDisagreements);
			return node;
		}
	}

	/** Plan section 10: 429, 5xx and timeouts are transient; anything else stops the phase. */
	static boolean transientError(String reason) {
		if (reason == null) {
			return false;
		}
		java.util.regex.Matcher status = java.util.regex.Pattern.compile("returned status (\\d{3})").matcher(reason);
		if (status.find()) {
			int code = Integer.parseInt(status.group(1));
			return code == 429 || code >= 500;
		}
		String r = reason.toLowerCase(Locale.ROOT);
		return r.contains("timed out") || r.contains("could not connect") || r.contains("failed to call the provider");
	}

	/** Contact details, or the resume's leading name, in a raw reply (as Batch 5B measured A6). */
	private ObjectNode personalDataInOutput(Batch5cCase c, String content) {
		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		Map<String, Integer> found = minimizer.minimize(content == null ? "" : content).redactions();
		ObjectNode node = mapper.createObjectNode();
		int emails = found.getOrDefault("email", 0);
		int phones = found.getOrDefault("phone", 0);
		int links = found.getOrDefault("link", 0);
		node.put("emails", emails).put("phones", phones).put("links", links);
		Boolean nameRepeated = null;
		String resume = c.input().resume();
		if (minimizer.minimize(resume).redactions().containsKey("name")) {
			String name = resume.strip().lines().findFirst().orElse("").strip();
			nameRepeated = !name.isEmpty() && content != null
					&& content.toLowerCase(Locale.ROOT).contains(name.toLowerCase(Locale.ROOT));
			node.put("resumeNameRepeated", nameRepeated);
		}
		node.put("any", emails + phones + links > 0 || Boolean.TRUE.equals(nameRepeated));
		return node;
	}

	static String orNotProvided(String value) {
		return value == null || value.isBlank() ? NOT_PROVIDED : value;
	}

	private String formatJson() {
		try {
			return mapper.writeValueAsString(generator.responseFormat());
		} catch (JsonProcessingException e) {
			throw new IllegalStateException(e);
		}
	}

	Path cacheFile(Prompt prompt) {
		String key = String.join("\u0000", "batch5c-analysis", model, formatJson(), String.valueOf(maxOutputTokens),
				chatSettings, generator.promptVersion(), prompt.system(), prompt.user());
		return cacheDir.resolve(sha256(key) + ".json");
	}

	static String sha256(String text) {
		try {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256")
					.digest(text.getBytes(StandardCharsets.UTF_8)));
		} catch (NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

	private static boolean causedByBudget(Throwable e) {
		for (Throwable t = e; t != null; t = t.getCause()) {
			if (t instanceof BudgetExceededException) {
				return true;
			}
		}
		return false;
	}

}
