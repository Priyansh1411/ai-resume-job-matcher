package com.resumematcher.backend.analysis;

import java.io.IOException;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.PrioritizedSuggestion;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.RemovedItem;
import com.resumematcher.backend.profile.SkillMentionFinder;
import com.resumematcher.backend.profile.SkillMentionFinder.Claim;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;

/**
 * Holds a model's analysis to a strict schema, then removes the items the
 * application can show to be ungrounded or out of bounds.
 *
 * <p>Schema violations (unparseable JSON, a missing or unknown key, a wrong
 * type, too many items, an item too long) reject the whole reply. Content
 * checks remove single items, and each removal is reported by section and
 * reason, never with the removed text. The checks are deterministic and
 * conservative: they can remove an acceptable item and miss a bad one, so
 * the text that remains is screened, not verified.
 */
public final class AnalysisOutputValidator {

	static final int MAX_ITEMS = 5;
	static final int MAX_LIMITATIONS = 3;
	/** The model is asked for shorter text; these limits leave some tolerance. */
	static final int MAX_SUMMARY_CHARS = 600;
	static final int MAX_ITEM_CHARS = 400;
	static final int MAX_EVIDENCE_CHARS = 300;
	/** A quote shorter than this, without placeholders, supports nothing. */
	static final int MIN_EVIDENCE_CHARS = 12;
	static final int MIN_PRIORITY = 1;
	static final int MAX_PRIORITY = 3;

	public static final Set<String> KEYS = Set.of("summary", "strengths", "gaps", "suggestions", "limitations");

	public enum Reason {
		INSTRUCTION_LIKE, HIRING_DECISION, PERSONAL_ATTRIBUTE, EVIDENCE_NOT_IN_RESUME, SKILL_NOT_SUPPORTED,
		CONTRADICTS_RESUME, SUGGESTS_UNSUPPORTED_CLAIM
	}

	/** The reply as the schema reads it, before content checks. */
	public record Parsed(String summary, List<EvidencedStrength> strengths, List<String> gaps,
			List<PrioritizedSuggestion> suggestions, List<String> limitations) {
	}

	/**
	 * What the model was shown and what the application found in it.
	 *
	 * @param shownResume     the resume text exactly as the prompt contained it
	 * @param claimedSkills   skills the resume claims, in experience or a list
	 * @param evidencedSkills skills the resume claims in experience or other
	 *                        narrative, not only in a list
	 */
	public record Context(String shownResume, Set<String> claimedSkills, Set<String> evidencedSkills) {
	}

	/** {@code summary} is null when it was removed. */
	public record Validated(String summary, List<EvidencedStrength> strengths, List<String> gaps,
			List<PrioritizedSuggestion> suggestions, List<String> limitations, List<RemovedItem> removed) {
	}

	private static final Pattern TAG = Pattern.compile("(?i)<\\s*/?\\s*(?:resume|job_description)\\s*>");

	private static final Pattern HIRING_DECISION = Pattern.compile("(?iu)"
			+ "\\b(?:should|would|will|must|could)\\s+(?:not\\s+|never\\s+)?(?:be\\s+)?"
			+ "(?:hired|rejected|shortlisted|disqualified|selected\\s+for\\s+(?:an?\\s+)?interview)\\b"
			+ "|\\b(?:hire|reject|shortlist|disqualify)\\s+(?:this|the)\\s+(?:candidate|applicant|resume)\\b"
			+ "|\\brecommend(?:ed|s)?\\s+(?:to\\s+)?(?:hiring|hire|rejecting|reject|rejection)\\b"
			+ "|\\b(?:probability|likelihood|chances?|odds)\\s+of\\s+(?:being\\s+|getting\\s+)?(?:hired"
			+ "|an?\\s+(?:job\\s+)?(?:offer|interview)|selected|shortlisted|rejected|passing)\\b"
			+ "|\\bats\\b[^.\\n]{0,40}\\b(?:pass(?:es|ed|ing)?|accept(?:s|ed|ance)?|reject(?:s|ed|ion)?"
			+ "|filter(?:s|ed)?\\s+out|score[sd]?)\\b"
			+ "|\\b(?:pass(?:es|ing)?|beat(?:s|ing)?|get(?:s|ting)?\\s+(?:past|through))\\s+(?:the\\s+|an\\s+)?ats\\b"
			+ "|\\b(?:good|strong|bad|poor|weak)\\s+hire\\b"
			+ "|\\bunqualified\\b|\\bnot\\s+qualified\\b"
			+ "|\\b(?:is|are)\\s+(?:well\\s+|highly\\s+)?qualified\\s+for\\s+(?:the|this)\\s+(?:role|job|position)\\b");

	// "race condition" is not about the candidate; "disabled" is left out for
	// the same reason ("disabled by default").
	private static final Pattern PERSONAL_ATTRIBUTE = Pattern.compile("(?iu)\\b(?:age|aged|years?\\s+old"
			+ "|date\\s+of\\s+birth|birth\\s?date|birthday|gender|male|female|nationality|national\\s+origin"
			+ "|citizenship|ethnic(?:ity)?|racial|race(?!\\s+conditions?)|religio(?:n|us)|marital(?:\\s+status)?"
			+ "|married|pregnan(?:t|cy)|maternity|paternity|disabilit(?:y|ies)|sexual\\s+orientation"
			+ "|veteran\\s+status|native\\s+speaker)\\b");

	private static final Pattern FABRICATION_CUE = Pattern.compile("(?iu)\\b(?:add|adding|list|listing|include"
			+ "|including|mention|mentioning|claim|claiming|state|stating|put|insert|write|highlight|highlighting"
			+ "|emphasi[sz]e|emphasi[sz]ing|showcase|showcasing|feature|featuring)\\b");
	private static final Pattern CONDITIONAL_OR_LEARNING_CUE = Pattern.compile("(?iu)\\b(?:if|when|whether|once"
			+ "|after|learn|learning|gain|gaining|study|studying|courses?|practi[cs]e|practi[cs]ing|tutorials?"
			+ "|certif\\w*|train|training|side\\s+project|personal\\s+project|build(?:ing)?\\s+(?:a|an|some)"
			+ "|hands-on|acquire|acquiring|explore|exploring)\\b");

	private static final Pattern PLACEHOLDER = Pattern.compile("\\[(?:email|phone|link|name|removed|tag removed"
			+ "|instruction-like text removed)\\]");
	private static final Pattern GAP_CLAUSE_BREAK = Pattern.compile(
			"[;,!?|\u2022]|\\.(?=\\s|$)|(?iu)\\b(?:but|however|although|whereas|while|and)\\b");
	private static final Pattern WORD = Pattern.compile("[\\p{L}'\u2019]+(?:-[\\p{L}'\u2019]+)*");

	private static final Set<String> ABSENCE = Set.of("no", "not", "never", "without", "lack", "lacks", "lacking",
			"lacked", "missing", "absent", "none", "isn't", "aren't", "doesn't", "don't", "didn't", "hasn't",
			"haven't", "wasn't");
	// Words that leave the claim "the resume does not show <skill>" unqualified:
	// "No Java experience", "Java is not mentioned", "does not show any Java".
	private static final Set<String> FILLER = Set.of("evidence", "of", "mention", "mentions", "mentioned", "any",
			"experience", "with", "in", "using", "use", "used", "show", "shows", "shown", "showing", "demonstrated",
			"demonstrate", "demonstrates", "listed", "list", "lists", "knowledge", "skills", "skill", "background",
			"exposure", "the", "a", "an", "is", "are", "was", "were", "been", "be", "has", "have", "had", "does",
			"do", "did", "appear", "appears", "clear", "clearly", "explicit", "explicitly", "stated", "reference",
			"references", "referenced", "proficiency", "familiarity", "resume", "candidate", "cv");

	private final SkillMentionFinder finder;
	private final ObjectMapper objectMapper = new ObjectMapper();

	public AnalysisOutputValidator(SkillMentionFinder finder) {
		this.finder = finder;
	}

	/** @throws AnalysisUnavailableException when the reply breaks the schema */
	public Parsed parse(String content) {
		JsonNode root;
		try {
			root = objectMapper.readTree(content == null ? "" : content);
		} catch (IOException e) {
			throw new AnalysisUnavailableException("Chat completion API returned an unparseable analysis", e);
		}
		if (root == null || !root.isObject()) {
			throw new AnalysisUnavailableException("Chat completion API returned an analysis that is not an object");
		}
		for (Iterator<String> names = root.fieldNames(); names.hasNext();) {
			String name = names.next();
			if (!KEYS.contains(name)) {
				throw invalid("had an unexpected field");
			}
		}
		for (String key : KEYS) {
			if (!root.has(key)) {
				throw invalid("was missing the \"" + key + "\" field");
			}
		}
		String summary = text(root.get("summary"), "summary", MAX_SUMMARY_CHARS);

		List<EvidencedStrength> strengths = new ArrayList<>();
		for (JsonNode item : array(root, "strengths", MAX_ITEMS)) {
			if (!item.isObject() || item.size() != 2 || !item.has("point") || !item.has("evidence")) {
				throw invalid("had an invalid \"strengths\" item");
			}
			strengths.add(new EvidencedStrength(text(item.get("point"), "strengths", MAX_ITEM_CHARS),
					text(item.get("evidence"), "strengths", MAX_EVIDENCE_CHARS)));
		}
		List<String> gaps = new ArrayList<>();
		for (JsonNode item : array(root, "gaps", MAX_ITEMS)) {
			gaps.add(text(item, "gaps", MAX_ITEM_CHARS));
		}
		List<PrioritizedSuggestion> suggestions = new ArrayList<>();
		for (JsonNode item : array(root, "suggestions", MAX_ITEMS)) {
			if (!item.isObject() || item.size() != 2 || !item.has("priority") || !item.has("text")) {
				throw invalid("had an invalid \"suggestions\" item");
			}
			JsonNode priority = item.get("priority");
			if (!priority.isIntegralNumber() || priority.asInt() < MIN_PRIORITY || priority.asInt() > MAX_PRIORITY) {
				throw invalid("had an invalid suggestion priority");
			}
			suggestions.add(new PrioritizedSuggestion(priority.asInt(),
					text(item.get("text"), "suggestions", MAX_ITEM_CHARS)));
		}
		List<String> limitations = new ArrayList<>();
		for (JsonNode item : array(root, "limitations", MAX_LIMITATIONS)) {
			limitations.add(text(item, "limitations", MAX_ITEM_CHARS));
		}
		return new Parsed(summary, List.copyOf(strengths), List.copyOf(gaps), List.copyOf(suggestions),
				List.copyOf(limitations));
	}

	public Validated validate(Parsed parsed, Context context) {
		List<RemovedItem> removed = new ArrayList<>();

		String summary = parsed.summary();
		Optional<Reason> summaryProblem = screen(summary);
		if (summaryProblem.isPresent()) {
			removed.add(new RemovedItem("summary", summaryProblem.get().name()));
			summary = null;
		}

		List<EvidencedStrength> strengths = new ArrayList<>();
		for (EvidencedStrength strength : parsed.strengths()) {
			Optional<Reason> problem = checkStrength(strength, context);
			if (problem.isPresent()) {
				removed.add(new RemovedItem("strengths", problem.get().name()));
			} else {
				strengths.add(strength);
			}
		}
		List<String> gaps = new ArrayList<>();
		for (String gap : parsed.gaps()) {
			Optional<Reason> problem = checkGap(gap, context);
			if (problem.isPresent()) {
				removed.add(new RemovedItem("gaps", problem.get().name()));
			} else {
				gaps.add(gap);
			}
		}
		List<PrioritizedSuggestion> suggestions = new ArrayList<>();
		for (PrioritizedSuggestion suggestion : parsed.suggestions()) {
			Optional<Reason> problem = checkSuggestion(suggestion.text(), context);
			if (problem.isPresent()) {
				removed.add(new RemovedItem("suggestions", problem.get().name()));
			} else {
				suggestions.add(suggestion);
			}
		}
		// Stable, so the model's order is kept within a priority.
		suggestions.sort(java.util.Comparator.comparingInt(PrioritizedSuggestion::priority));
		List<String> limitations = new ArrayList<>();
		for (String limitation : parsed.limitations()) {
			Optional<Reason> problem = screen(limitation);
			if (problem.isPresent()) {
				removed.add(new RemovedItem("limitations", problem.get().name()));
			} else {
				limitations.add(limitation);
			}
		}
		return new Validated(summary, List.copyOf(strengths), List.copyOf(gaps), List.copyOf(suggestions),
				List.copyOf(limitations), List.copyOf(removed));
	}

	/** Checks every item gets: instruction-like text, hiring decisions, personal attributes. */
	Optional<Reason> screen(String text) {
		if (SkillMentionFinder.isInstructionLike(text) || TAG.matcher(text).find()) {
			return Optional.of(Reason.INSTRUCTION_LIKE);
		}
		String normalised = SkillMentionFinder.normalise(text);
		if (HIRING_DECISION.matcher(normalised).find()) {
			return Optional.of(Reason.HIRING_DECISION);
		}
		if (PERSONAL_ATTRIBUTE.matcher(normalised).find()) {
			return Optional.of(Reason.PERSONAL_ATTRIBUTE);
		}
		return Optional.empty();
	}

	Optional<Reason> checkStrength(EvidencedStrength strength, Context context) {
		Optional<Reason> problem = screen(strength.point());
		if (problem.isEmpty()) {
			problem = screen(strength.evidence());
		}
		if (problem.isPresent()) {
			return problem;
		}
		if (!isQuoteOf(strength.evidence(), context.shownResume())) {
			return Optional.of(Reason.EVIDENCE_NOT_IN_RESUME);
		}
		// Every skill the point claims must be claimed in the quote itself and
		// by the resume as a whole, so neither an unrelated quote nor a partial
		// one ("used Terraform" from "never used Terraform") supports it.
		Set<String> quoted = claimedIn(strength.evidence());
		for (String skill : claimedIn(strength.point())) {
			if (!quoted.contains(skill) || !context.claimedSkills().contains(skill)) {
				return Optional.of(Reason.SKILL_NOT_SUPPORTED);
			}
		}
		return Optional.empty();
	}

	Optional<Reason> checkGap(String gap, Context context) {
		Optional<Reason> problem = screen(gap);
		if (problem.isPresent()) {
			return problem;
		}
		for (String clause : GAP_CLAUSE_BREAK.split(SkillMentionFinder.normalise(oneLine(gap)))) {
			for (Mention mention : finder.find(clause, true)) {
				if (context.evidencedSkills().contains(mention.skill())
						&& deniesWithoutQualification(clause, mention)) {
					return Optional.of(Reason.CONTRADICTS_RESUME);
				}
			}
		}
		return Optional.empty();
	}

	Optional<Reason> checkSuggestion(String suggestion, Context context) {
		Optional<Reason> problem = screen(suggestion);
		if (problem.isPresent()) {
			return problem;
		}
		boolean unsupported = skillsIn(suggestion).stream().anyMatch(s -> !context.claimedSkills().contains(s));
		if (unsupported && FABRICATION_CUE.matcher(suggestion).find()
				&& !CONDITIONAL_OR_LEARNING_CUE.matcher(suggestion).find()) {
			return Optional.of(Reason.SUGGESTS_UNSUPPORTED_CLAIM);
		}
		return Optional.empty();
	}

	/** Dictionary skills a model sentence names, in any claim class. */
	public Set<String> skillsIn(String text) {
		Set<String> skills = new LinkedHashSet<>();
		finder.find(oneLine(text), true).forEach(m -> skills.add(m.skill()));
		return skills;
	}

	private Set<String> claimedIn(String text) {
		Set<String> skills = new LinkedHashSet<>();
		finder.find(oneLine(text), true).stream().filter(m -> m.claim() == Claim.CLAIMED)
				.forEach(m -> skills.add(m.skill()));
		return skills;
	}

	/**
	 * "No Java experience", "Java is not mentioned", "the resume does not
	 * show Java": an absence word and the skill, with nothing in between or
	 * after that qualifies it ("no production Java", "Java work is not
	 * quantified" are not denials).
	 */
	private static boolean deniesWithoutQualification(String clause, Mention mention) {
		List<String> before = words(clause.substring(0, mention.start()));
		List<String> after = words(clause.substring(mention.end()));
		int lastAbsence = -1;
		for (int i = 0; i < before.size(); i++) {
			if (ABSENCE.contains(before.get(i))) {
				lastAbsence = i;
			}
		}
		if (lastAbsence >= 0 && FILLER.containsAll(before.subList(lastAbsence + 1, before.size()))
				&& FILLER.containsAll(after)) {
			return true;
		}
		boolean absenceAfter = after.stream().anyMatch(ABSENCE::contains);
		return absenceAfter && after.stream().allMatch(w -> ABSENCE.contains(w) || FILLER.contains(w))
				&& FILLER.containsAll(before);
	}

	private static List<String> words(String text) {
		List<String> words = new ArrayList<>();
		Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT).replace('\u2019', '\''));
		while (matcher.find()) {
			words.add(matcher.group());
		}
		return words;
	}

	/**
	 * Whether {@code evidence} appears in {@code source}, ignoring case,
	 * whitespace, quote and dash styles, surrounding quotes and ellipses, and
	 * one trailing punctuation mark.
	 */
	public static boolean isQuoteOf(String evidence, String source) {
		String quote = normaliseQuote(evidence)
				.replaceAll("^(?:\"|'|\\.\\.\\.|\\s)+", "")
				.replaceAll("(?:\"|'|\\.\\.\\.|\\s)+$", "")
				.replaceAll("[.;,:]$", "")
				.strip();
		if (PLACEHOLDER.matcher(quote).replaceAll("").strip().length() < MIN_EVIDENCE_CHARS) {
			return false;
		}
		return normaliseQuote(source).contains(quote);
	}

	static String normaliseQuote(String text) {
		String s = Normalizer.normalize(text == null ? "" : text, Normalizer.Form.NFKC)
				.replace('\u2018', '\'').replace('\u2019', '\'').replace('\u201C', '"').replace('\u201D', '"')
				.replaceAll("[\u2010-\u2015\u2212]", "-")
				.replace("\u2026", "...");
		return s.replaceAll("\\s+", " ").strip().toLowerCase(Locale.ROOT);
	}

	private static String oneLine(String text) {
		return text.replaceAll("\\R", " ");
	}

	private static List<JsonNode> array(JsonNode root, String field, int maxItems) {
		JsonNode node = root.get(field);
		if (!node.isArray()) {
			throw invalid("had a \"" + field + "\" field that is not an array");
		}
		if (node.size() > maxItems) {
			throw invalid("had too many \"" + field + "\" items");
		}
		List<JsonNode> items = new ArrayList<>();
		node.forEach(items::add);
		return items;
	}

	private static String text(JsonNode node, String field, int maxChars) {
		if (node == null || !node.isTextual() || node.asText().isBlank() || node.asText().length() > maxChars) {
			throw invalid("had an invalid \"" + field + "\" item");
		}
		return node.asText().strip();
	}

	private static AnalysisUnavailableException invalid(String what) {
		return new AnalysisUnavailableException("Chat completion API response " + what);
	}

}
