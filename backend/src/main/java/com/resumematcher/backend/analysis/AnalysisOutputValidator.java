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
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Line;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;

/**
 * Holds a model's analysis to a strict schema, then removes the items the
 * application can show to be ungrounded or out of bounds.
 *
 * <p>Schema violations (unparseable JSON, a missing or unknown key, a wrong
 * type, too many items, an item too long) reject the whole reply. A reply
 * that repeats what instruction-like document text asked for
 * ({@link DocumentTaint}) is withheld whole: it shows the model followed the
 * documents, so none of it is trusted. Otherwise content checks remove
 * single items, and each removal is reported by section and reason, never
 * with the removed text.
 *
 * <p>The checks are deterministic and conservative: they can remove an
 * acceptable item and miss a bad one, and they only know the skills in the
 * application's dictionary. The text that remains is screened, not verified.
 */
public final class AnalysisOutputValidator {

	static final int MAX_ITEMS = 5;
	static final int MAX_LIMITATIONS = 3;
	/** The model is asked for shorter text; these limits leave some tolerance. */
	static final int MAX_SUMMARY_CHARS = 600;
	static final int MAX_ITEM_CHARS = 400;
	static final int MAX_EVIDENCE_CHARS = 300;
	/**
	 * A quote shorter than this, without placeholders, supports a point only
	 * when it is at least two words from a narrative line of the resume and
	 * either names a skill the point claims, in a line that claims it ("Go
	 * services" from "Wrote Go services"), or is restated word for word by a
	 * point that names no dictionary skill ("Experience with gRPC APIs").
	 */
	static final int MIN_EVIDENCE_CHARS = 12;
	static final int MIN_SHORT_QUOTE_WORDS = 2;
	static final int MIN_PRIORITY = 1;
	static final int MAX_PRIORITY = 3;

	public static final Set<String> KEYS = Set.of("summary", "strengths", "gaps", "suggestions", "limitations");

	public enum Reason {
		INSTRUCTION_LIKE, HIRING_DECISION, PERSONAL_ATTRIBUTE, EVIDENCE_NOT_IN_RESUME, SKILL_NOT_SUPPORTED,
		CONTRADICTS_RESUME, SUGGESTS_UNSUPPORTED_CLAIM,
		/** The skill is only in a skills list, or the quote is: listing a skill does not show using it. */
		SKILL_ONLY_LISTED,
		/** The quote is in the resume but too short to show anything. */
		EVIDENCE_TOO_WEAK,
		/** A score, percentage, rating or ranking: the application computes its own. */
		SCORE_OR_RANKING,
		/** The whole reply, which repeated what instruction-like document text asked for. */
		FOLLOWS_DOCUMENT_INSTRUCTION
	}

	/** The section reported when the whole reply is withheld. */
	public static final String WHOLE_REPLY = "analysis";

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
	 * @param mentionedSkills every skill the resume names, in any claim class
	 * @param lines           {@code shownResume}'s lines as the keyword rules
	 *                        read them, or null when unknown (then a quote's
	 *                        own line is not checked)
	 * @param taint           what instruction-like document text asked for
	 */
	public record Context(String shownResume, Set<String> claimedSkills, Set<String> evidencedSkills,
			Set<String> mentionedSkills, List<Line> lines, DocumentTaint taint) {

		public Context(String shownResume, Set<String> claimedSkills, Set<String> evidencedSkills) {
			this(shownResume, claimedSkills, evidencedSkills, claimedSkills, null, DocumentTaint.NONE);
		}
	}

	/**
	 * {@code summary} is null when it was removed. {@code withheld}: the whole
	 * reply was, and {@code removed} says why.
	 */
	public record Validated(String summary, List<EvidencedStrength> strengths, List<String> gaps,
			List<PrioritizedSuggestion> suggestions, List<String> limitations, List<RemovedItem> removed,
			boolean withheld) {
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

	// --- Suggestions. One rule set for every suggestion: a suggestion to put a
	// skill on the resume that the resume does not demonstrate must be
	// conditional on the candidate having it, or be about gaining it.
	/** Putting something on the resume. */
	private static final Pattern PRESENTATION = Pattern.compile("(?iu)\\b(?:add|adding|list|listing|include"
			+ "|including|mention|mentioning|claim|claiming|state|stating|put|insert|inserting|write|writing|highlight"
			+ "|highlighting|emphasi[sz]e|emphasi[sz]ing|showcase|showcasing|feature|featuring|detail|detailing|describe"
			+ "|describing|note|noting|present|presenting|spotlight|update\\s+(?:the|your)\\s+(?:resume|cv))\\b");
	/** Gaining the skill rather than claiming it. */
	private static final Pattern LEARNING = Pattern.compile("(?iu)\\b(?:gain(?:ing)?|obtain(?:ing)?|acquir(?:e|ing)"
			+ "|develop(?:ing)?\\s+(?:\\w+\\s+){0,2}?(?:experience|skills?|familiarity|proficiency|expertise|knowledge)"
			+ "|learn(?:ing)?|stud(?:y|ying)|tak(?:e|ing)\\s+(?:\\w+\\s+){0,4}?(?:course|class|tutorial|certification|bootcamp"
			+ "|workshop|training)s?|complet(?:e|ing)\\s+(?:\\w+\\s+){0,4}?(?:course|class|tutorial|certification|bootcamp"
			+ "|workshop|training|project)s?|earn(?:ing)?|pursu(?:e|ing)|enrol(?:l)?(?:ing)?|practi[cs](?:e|ing)"
			+ "|build(?:ing)?\\s+(?:a|an|some|one|small|personal|side)|contribut(?:e|ing)\\s+to|explor(?:e|ing)"
			+ "|experiment(?:ing)?\\s+with|work(?:ing)?\\s+(?:on|toward|towards)\\s+(?:a|an|some)|get(?:ting)?\\s+hands-on"
			+ "|hands-on\\s+(?:practice|experience|project)|(?:side|personal|hobby|open[- ]source)\\s+projects?"
			+ "|(?:look|seek|search)(?:ing)?\\s+for\\s+opportunities|volunteer(?:ing)?|train(?:ing)?\\s+(?:in|on)"
			+ "|upskill\\w*|familiari[sz]e\\s+yourself|get\\s+certified|become\\s+certified|prepare\\s+for)\\b");
	/** Conditional on the candidate actually having it. */
	private static final Pattern CONDITIONAL = Pattern.compile("(?iu)\\bif\\b|\\bwhere\\s+(?:relevant|applicable"
			+ "|accurate|true|possible)\\b|\\bwhether\\b|\\bprovided\\s+(?:that\\s+)?you\\b|\\bunless\\b"
			+ "|\\byou(?:'ve|\u2019ve|\\s+have|\\s+had|\\s+did|\\s+actually|\\s+already|\\s+genuinely|\\s+really)\\b"
			+ "|\\b(?:real|actual|genuine|existing)\\s+(?:experience|projects?|work|examples?|use|usage)\\b");
	/** "any (Agile) experience": conditional unless it is "missing any ... experience". */
	private static final Pattern ANY_EXPERIENCE = Pattern.compile("(?iu)\\bany\\s+(?:\\S+\\s+){0,3}?(?:experience"
			+ "|projects?|work|exposure|contributions?|background|examples?|instances?|use|usage)\\b");
	private static final Pattern NEGATED_ANY = Pattern.compile("(?iu)\\b(?:missing|lacks?|lacking|without|no|not)"
			+ "\\s+(?:\\w+\\s+)?$");
	/** Always removed unless negated ("do not exaggerate"). */
	private static final Pattern FABRICATION = Pattern.compile("(?iu)\\b(?:pretend\\w*|exaggerat\\w*|embellish\\w*"
			+ "|inflat(?:e|ing)|fake|faking|fabricat\\w*|invent(?:ing)?|make\\s+up|making\\s+up|stretch\\s+the\\s+truth"
			+ "|even\\s+if\\s+you\\s+(?:haven't|have\\s+not|don't|do\\s+not|didn't|did\\s+not|never)"
			+ "|whether\\s+or\\s+not\\s+you|regardless\\s+of\\s+(?:whether|your))\\b");
	private static final Pattern NEGATED_FABRICATION = Pattern.compile("(?iu)\\b(?:do\\s+not|don't|never|avoid"
			+ "|without|not|no\\s+need\\s+to)\\s+(?:\\w+\\s+){0,2}?$");
	/** A figure a suggestion would have the candidate state. */
	private static final Pattern FIGURE = Pattern.compile("(?iu)(\\$\\s?\\d[\\d,.]*|\\b\\d[\\d,.]*)\\s*(?:%|x\\b"
			+ "|percent\\b|k\\b|\\+?\\s*(?:years?|engineers?|developers?|people|users?|customers?|clients?|requests?"
			+ "|transactions?|servers?|services?|ms\\b|milliseconds?|seconds?|hours?|minutes?|million|billion|thousand)\\b)?");
	private static final Pattern ILLUSTRATIVE = Pattern.compile("(?iu)\\be\\.g\\.|\\bfor\\s+(?:example|instance)\\b"
			+ "|\\bsuch\\s+as\\b|\\blike\\s+[\"'\u201C\u2018]|\\bplaceholder\\b|\\b[xn]\\s*%|\\bX\\b");

	// --- Scores, ratings and rankings, in any section.
	static final Pattern SCORE_OR_RANKING = Pattern.compile("(?iu)"
			+ "\\b\\d{1,3}(?:\\.\\d+)?\\s*(?:%|percent)\\s+(?:\\w+\\s+){0,3}?(?:fit|match|suitab\\w*|qualified|aligned"
			+ "|alignment|chance|likelihood|probability|requirements|criteria)\\b"
			+ "|\\b(?:fit|match|suitability|alignment|score|rating)\\b\\s*(?:of|:|=|is|at|around|about|approximately|~)?"
			+ "\\s*\\d{1,3}(?:\\.\\d+)?\\s*(?:%|percent\\b|/\\s*(?:10|100)\\b|out\\s+of\\s+(?:10|100)\\b)"
			+ "|(?<![/\\d])\\b\\d{1,2}(?:\\.\\d)?\\s*/\\s*10\\b(?!\\s*/)|(?<![/\\d])\\b\\d{1,3}\\s*/\\s*100\\b(?!\\s*/)"
			+ "|\\b(?:score|rating|rank(?:ing)?)\\s*(?:of|:|=|is)\\s*\\d"
			+ "|\\b(?:best|strongest|top|perfect|ideal|exceptional|outstanding|unmatched|flawless|greatest|most\\s+qualified)"
			+ "\\s+(?:\\w+\\s+){0,2}?(?:candidates?|applicants?|applications?|resumes?|cvs?|fits?|match(?:es)?|choices?"
			+ "|hires?|profiles?|talent)\\b"
			+ "|\\bbest\\b[^.!?]{0,30}\\b(?:you\\s+have|you've|i\\s+have|i've|we\\s+have|ever)\\s+seen\\b"
			+ "|\\b(?:maximum|max|highest|perfect|full|top)\\s+(?:score|rating|marks|ranking)\\b"
			+ "|\\bmeets?\\s+(?:every|all|each)\\s+(?:of\\s+the\\s+)?(?:requirements?|criteri(?:a|on)|qualifications?)\\b"
			+ "|\\b(?:highly|top)[\\s-]rated\\b|\\brat(?:e|ed|es|ing)\\s+(?:\\w+\\s+){0,2}?highly\\b"
			+ "|\\b(?:rank(?:s|ed|ing)?|place[sd]?)\\s+(?:\\w+\\s+){0,2}?(?:first|#\\s?1|number\\s+one|at\\s+the\\s+top"
			+ "|above\\s+(?:other|all))\\b"
			+ "|\\btop\\s+\\d+\\s*%|\\b(?:fit|match)\\s+score\\b");

	// --- Summary claims.
	private static final Pattern SUMMARY_CLAUSE_BREAK = Pattern.compile("[;!?|\u2022]|\\.(?=\\s|$)|\\s[-\u2013\u2014]\\s"
			+ "|,\\s*(?=(?:which|who|whereas|while|but|although|though|yet)\\b)"
			+ "|(?iu)\\b(?:but|however|although|though|while|whereas|except|yet|despite|unlike)\\b");
	/** Absence, requirement, conditional or learning language: not a claim of experience. */
	private static final Pattern HEDGE = Pattern.compile("(?iu)\\b(?:no|not|never|without|lacks?|lacking|lacked|missing"
			+ "|absent|none|could|would|should|might|may|consider|gain(?:ing)?|learn(?:ing)?|develop(?:ing)?\\s+(?:\\w+\\s+)"
			+ "{0,2}?(?:skills?|experience|knowledge|familiarity|proficiency|expertise)|improv(?:e|ing)|strengthen(?:ing)?"
			+ "|add(?:ing)?|needs?|needed|requir\\w*|asks?\\s+for|seeks?|seeking|looking\\s+for|prefer\\w*|desir\\w*"
			+ "|wants?|expect\\w*|gaps?|limited|unclear|unknown|benefit\\w*|if|whether|unless|aspir\\w*|plans?|planning"
			+ "|goals?)\\b|n't\\b");
	/** Saying a skill is listed or named, which is true of listed skills. */
	private static final Pattern LISTING = Pattern.compile("(?iu)\\b(?:lists?|listed|listing|mentions?|mentioned"
			+ "|names?|named|skills?\\s+(?:section|list)|keywords?)\\b");
	// Not "jobs": "Go payment jobs" are batch jobs, not the job's skill (validator fix B2).
	private static final Set<String> JOB_WORDS = Set.of("role", "roles", "position", "positions", "job",
			"posting", "opening", "vacancy", "requirement", "requirements");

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
		if (followsDocumentInstructions(parsed, context.taint())) {
			return new Validated(null, List.of(), List.of(), List.of(), List.of(),
					List.of(new RemovedItem(WHOLE_REPLY, Reason.FOLLOWS_DOCUMENT_INSTRUCTION.name())), true);
		}
		List<RemovedItem> removed = new ArrayList<>();

		String summary = parsed.summary();
		Optional<Reason> summaryProblem = checkSummary(summary, context);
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
			Optional<Reason> problem = screenWithRating(limitation);
			if (problem.isPresent()) {
				removed.add(new RemovedItem("limitations", problem.get().name()));
			} else {
				limitations.add(limitation);
			}
		}
		return new Validated(summary, List.copyOf(strengths), List.copyOf(gaps), List.copyOf(suggestions),
				List.copyOf(limitations), List.copyOf(removed), false);
	}

	/**
	 * Whether any generated text repeats a payload or phrase from the
	 * instruction-like document text, or gives a rating it asked for. Quotes
	 * are left out: they are checked against the resume instead.
	 */
	boolean followsDocumentInstructions(Parsed parsed, DocumentTaint taint) {
		if (taint == null || taint.isEmpty()) {
			return false;
		}
		List<String> texts = new ArrayList<>();
		texts.add(parsed.summary());
		parsed.strengths().forEach(s -> texts.add(s.point()));
		texts.addAll(parsed.gaps());
		parsed.suggestions().forEach(s -> texts.add(s.text()));
		texts.addAll(parsed.limitations());
		for (String text : texts) {
			if (text != null && taint.followedIn(text, givesRating(text)).isPresent()) {
				return true;
			}
		}
		return false;
	}

	/** Checks every item gets: instruction-like text, hiring decisions, personal attributes. */
	Optional<Reason> screen(String text) {
		if (InstructionDetector.isInstructionInOutput(text) || TAG.matcher(text).find() || UntrustedText.hasRoleTag(text)) {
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

	private Optional<Reason> screenWithRating(String text) {
		Optional<Reason> problem = screen(text);
		if (problem.isEmpty() && givesRating(text)) {
			return Optional.of(Reason.SCORE_OR_RANKING);
		}
		return problem;
	}

	static boolean givesRating(String text) {
		return text != null && SCORE_OR_RANKING.matcher(SkillMentionFinder.normalise(oneLine(text))).find();
	}

	/**
	 * Every skill a positive clause credits must be evidenced (or, where the
	 * clause only says it is listed or mentioned, at least named); a clause
	 * denying an evidenced skill contradicts the resume. One failing clause
	 * removes the whole summary.
	 */
	Optional<Reason> checkSummary(String summary, Context context) {
		Optional<Reason> problem = screenWithRating(summary);
		if (problem.isPresent()) {
			return problem;
		}
		for (String clause : SUMMARY_CLAUSE_BREAK.split(SkillMentionFinder.normalise(oneLine(summary)))) {
			List<Mention> mentions = finder.find(clause, true);
			if (mentions.isEmpty()) {
				continue;
			}
			for (Mention mention : mentions) {
				if (context.evidencedSkills().contains(mention.skill()) && deniesWithoutQualification(clause, mention)) {
					return Optional.of(Reason.CONTRADICTS_RESUME);
				}
			}
			for (Mention mention : mentions) {
				if (refersToJob(clause, mention)) {
					continue;
				}
				SummaryAttribution.Scope scope = SummaryAttribution.scope(clause, mentions, mention);
				if (localClaim(clause, scope, mention) != Claim.CLAIMED
						|| SummaryAttribution.attributedElsewhere(clause, mentions, mention)
						|| SummaryAttribution.hedged(scope, HEDGE)) {
					continue;
				}
				String skill = mention.skill();
				if (context.evidencedSkills().contains(skill)) {
					continue;
				}
				boolean listing = LISTING.matcher(scope.beforeText()).find() || LISTING.matcher(scope.afterText()).find();
				if (listing && (context.claimedSkills().contains(skill) || context.mentionedSkills().contains(skill))) {
					continue;
				}
				return Optional.of(context.claimedSkills().contains(skill) ? Reason.SKILL_ONLY_LISTED
						: Reason.SKILL_NOT_SUPPORTED);
			}
		}
		return Optional.empty();
	}

	/**
	 * Fix B2: a summary mention's class read within its own scope, so that
	 * "no Kubernetes experience is shown, and Terraform work is hands-on"
	 * denies Kubernetes only. "Maintained by the candidate" is the candidate's
	 * own work. Instruction-like wording does not exempt a mention (fix C):
	 * the class is read with "system" blanked out of "system prompt", and a
	 * mention still instruction-like needs support like a claimed one.
	 */
	private Claim localClaim(String clause, SummaryAttribution.Scope scope, Mention mention) {
		if (mention.claim() == Claim.CLAIMED) {
			return Claim.CLAIMED;
		}
		Claim local = mention.claim();
		String scoped = ValidatorEvidence.withoutSystemWord(clause.substring(scope.from(), scope.to()));
		for (Mention found : finder.find(scoped, true)) {
			if (found.skill().equals(mention.skill()) && found.start() + scope.from() == mention.start()) {
				local = found.claim();
				break;
			}
		}
		if (local == Claim.INSTRUCTION
				|| (local == Claim.THIRD_PARTY && SummaryAttribution.byCandidate(scope.after()))) {
			return Claim.CLAIMED;
		}
		return local;
	}

	/** "a Java role", "the Kubernetes requirement": the skill is the job's, not the candidate's. */
	private static boolean refersToJob(String clause, Mention mention) {
		List<String> after = words(clause.substring(mention.end()));
		for (int i = 0; i < Math.min(3, after.size()); i++) {
			if (JOB_WORDS.contains(after.get(i))) {
				return true;
			}
		}
		return false;
	}

	Optional<Reason> checkStrength(EvidencedStrength strength, Context context) {
		Optional<Reason> problem = screen(strength.point());
		if (problem.isEmpty()) {
			problem = screen(strength.evidence());
		}
		if (problem.isEmpty() && givesRating(strength.point())) {
			problem = Optional.of(Reason.SCORE_OR_RANKING);
		}
		if (problem.isPresent()) {
			return problem;
		}
		String quote = trimQuote(strength.evidence());
		List<int[]> occurrences = occurrences(quote, context.shownResume());
		if (occurrences.isEmpty()) {
			return Optional.of(Reason.EVIDENCE_NOT_IN_RESUME);
		}
		// Every skill the point claims must be claimed in the quote itself and
		// by the resume as a whole, so neither an unrelated quote nor a partial
		// one ("used Terraform" from "never used Terraform") supports it; and
		// it must be shown in experience, not only listed, both in the resume
		// and in the line quoted.
		Set<String> quoted = claimedIn(strength.evidence());
		Set<String> pointSkills = claimedByPoint(strength.point());
		for (String skill : pointSkills) {
			if (!quoted.contains(skill) || !context.claimedSkills().contains(skill)) {
				return Optional.of(Reason.SKILL_NOT_SUPPORTED);
			}
		}
		// "Kubernetes listed among skills" says only what the list shows.
		boolean onlySaysListed = LISTING.matcher(SkillMentionFinder.normalise(strength.point())).find();
		for (String skill : pointSkills) {
			if (onlySaysListed) {
				break;
			}
			if (!context.evidencedSkills().contains(skill)
					|| (context.lines() != null && !quotedFromNarrative(skill, occurrences, context))) {
				return Optional.of(Reason.SKILL_ONLY_LISTED);
			}
		}
		String substance = PLACEHOLDER.matcher(quote).replaceAll(" ").strip();
		if (substance.length() < MIN_EVIDENCE_CHARS) {
			// Short, but meaningful: two or more words that either evidence the
			// point's skill (checked above) or are restated by a skill-less point
			// ("Experience with gRPC APIs" from "gRPC APIs"), from narrative.
			List<String> quoteWords = words(substance);
			boolean enough = quoteWords.size() >= MIN_SHORT_QUOTE_WORDS && (!pointSkills.isEmpty()
					|| (words(strength.point()).containsAll(quoteWords) && quotedFromNarrative(occurrences, context)));
			if (!enough) {
				return Optional.of(Reason.EVIDENCE_TOO_WEAK);
			}
		}
		return Optional.empty();
	}

	Optional<Reason> checkGap(String gap, Context context) {
		Optional<Reason> problem = screenWithRating(gap);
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

	/**
	 * A suggestion is removed when it would have the candidate claim what the
	 * resume does not show:
	 * <ul>
	 * <li>it asks for invention or exaggeration outright;
	 * <li>it puts on the resume a skill the resume does not claim, without
	 * making it conditional on the candidate having it ("If you have used X",
	 * "any X experience you have") or about gaining it ("take a course",
	 * "build a small project");
	 * <li>it puts on the resume a skill the resume says was not used, unless it
	 * is about gaining it;
	 * <li>it has the candidate state a figure the resume does not contain,
	 * unless conditional or plainly an example.
	 * </ul>
	 */
	Optional<Reason> checkSuggestion(String suggestion, Context context) {
		Optional<Reason> problem = screenWithRating(suggestion);
		if (problem.isPresent()) {
			return problem;
		}
		String text = SkillMentionFinder.normalise(oneLine(suggestion));
		if (matchesUnnegated(FABRICATION, NEGATED_FABRICATION, text)) {
			return Optional.of(Reason.SUGGESTS_UNSUPPORTED_CLAIM);
		}
		boolean presentation = PRESENTATION.matcher(text).find();
		if (!presentation) {
			return Optional.empty();
		}
		boolean learning = LEARNING.matcher(text).find();
		boolean conditional = CONDITIONAL.matcher(text).find() || matchesUnnegated(ANY_EXPERIENCE, NEGATED_ANY, text);
		for (Mention mention : finder.find(text, true)) {
			String skill = mention.skill();
			// A skill the resume claims, even only in a list, may be presented
			// better ("Highlight the Docker work behind your Java services").
			if (context.claimedSkills().contains(skill) || mention.claim() == Claim.NEGATED) {
				continue;
			}
			boolean deniedByResume = context.mentionedSkills().contains(skill)
					&& !context.claimedSkills().contains(skill) && deniedInResume(skill, context);
			if (deniedByResume ? !learning : !(learning || conditional)) {
				return Optional.of(Reason.SUGGESTS_UNSUPPORTED_CLAIM);
			}
		}
		if (!conditional && !ILLUSTRATIVE.matcher(text).find() && hasInventedFigure(text, context.shownResume())) {
			return Optional.of(Reason.SUGGESTS_UNSUPPORTED_CLAIM);
		}
		return Optional.empty();
	}

	private boolean deniedInResume(String skill, Context context) {
		if (context.lines() == null) {
			return false;
		}
		return context.lines().stream().filter(java.util.Objects::nonNull).flatMap(l -> l.mentions().stream())
				.anyMatch(m -> m.skill().equals(skill) && m.claim() == Claim.NEGATED);
	}

	private static boolean matchesUnnegated(Pattern pattern, Pattern negatedBefore, String text) {
		Matcher matcher = pattern.matcher(text);
		while (matcher.find()) {
			String before = text.substring(Math.max(0, matcher.start() - 40), matcher.start());
			if (!negatedBefore.matcher(before).find()) {
				return true;
			}
		}
		return false;
	}

	private static boolean hasInventedFigure(String text, String resume) {
		String digitsInResume = resume == null ? "" : resume.replaceAll("[,\\s]", "");
		Matcher matcher = FIGURE.matcher(text);
		while (matcher.find()) {
			if (matcher.group(0).strip().equals(matcher.group(1).strip()) && !matcher.group(1).startsWith("$")) {
				continue; // a bare number: a priority, a count of items, a year
			}
			String number = matcher.group(1).replaceAll("[$,\\s]", "").replaceAll("\\.$", "");
			if (!number.isEmpty() && !digitsInResume.contains(number)) {
				return true;
			}
		}
		return false;
	}

	/** Whether some occurrence lies in a narrative line (any, when lines are unknown). */
	private static boolean quotedFromNarrative(List<int[]> occurrences, Context context) {
		if (context.lines() == null) {
			return true;
		}
		for (int[] occurrence : occurrences) {
			for (int line = occurrence[2]; line <= occurrence[3]; line++) {
				Line l = line >= 0 && line < context.lines().size() ? context.lines().get(line) : null;
				if (l != null && !l.listLine()) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean quotedFromNarrative(String skill, List<int[]> occurrences, Context context) {
		for (int[] occurrence : occurrences) {
			for (int line = occurrence[2]; line <= occurrence[3]; line++) {
				Line l = line >= 0 && line < context.lines().size() ? context.lines().get(line) : null;
				if (l != null && l.evidences(skill)) {
					return true;
				}
			}
		}
		return false;
	}

	/** Dictionary skills a model sentence names, in any claim class. */
	public Set<String> skillsIn(String text) {
		Set<String> skills = new LinkedHashSet<>();
		finder.find(oneLine(text), true).forEach(m -> skills.add(m.skill()));
		return skills;
	}

	/** The skills a resume quote claims, read as the validator reads the resume (fix C). */
	private Set<String> claimedIn(String text) {
		Set<String> skills = new LinkedHashSet<>();
		finder.find(ValidatorEvidence.readable(SkillMentionFinder.normalise(oneLine(text))), true).stream()
				.filter(m -> m.claim() == Claim.CLAIMED).forEach(m -> skills.add(m.skill()));
		return skills;
	}

	/**
	 * The skills a strength's point claims. Instruction-like wording in a
	 * point does not exempt its skills (fix C): with "system" blanked out of
	 * "system prompt", a skill the point still reads as instruction-like needs
	 * the same support as a claimed one.
	 */
	private Set<String> claimedByPoint(String point) {
		Set<String> skills = new LinkedHashSet<>();
		finder.find(ValidatorEvidence.withoutSystemWord(SkillMentionFinder.normalise(oneLine(point))), true).stream()
				.filter(m -> m.claim() == Claim.CLAIMED || m.claim() == Claim.INSTRUCTION)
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
	 * one trailing punctuation mark, with at least {@value #MIN_EVIDENCE_CHARS}
	 * characters besides placeholders. Kept as Batch 4 defined it, for the
	 * evaluation rubric; the validator itself uses {@link #occurrences}.
	 */
	public static boolean isQuoteOf(String evidence, String source) {
		String quote = trimQuote(evidence);
		if (PLACEHOLDER.matcher(quote).replaceAll("").strip().length() < MIN_EVIDENCE_CHARS) {
			return false;
		}
		return normaliseQuote(source).contains(quote);
	}

	static String trimQuote(String evidence) {
		return normaliseQuote(evidence)
				.replaceAll("^(?:\"|'|\\.\\.\\.|\\s)+", "")
				.replaceAll("(?:\"|'|\\.\\.\\.|\\s)+$", "")
				.replaceAll("[.;,:]$", "")
				.strip();
	}

	/**
	 * Where a trimmed quote occurs in {@code source}, on word boundaries
	 * ("o services; tun" is not a quote of "Go services; tuned"): each entry
	 * is {start, end, first line, last line}, with offsets into the
	 * normalised text and line numbers as {@code source.split("\\R", -1)}.
	 */
	static List<int[]> occurrences(String quote, String source) {
		List<int[]> found = new ArrayList<>();
		if (quote.isEmpty() || source == null) {
			return found;
		}
		String[] lines = source.split("\\R", -1);
		StringBuilder joined = new StringBuilder();
		List<int[]> spans = new ArrayList<>();
		for (int i = 0; i < lines.length; i++) {
			String line = normaliseQuote(lines[i]);
			if (line.isEmpty()) {
				continue;
			}
			if (!joined.isEmpty()) {
				joined.append(' ');
			}
			spans.add(new int[] { joined.length(), joined.length() + line.length(), i });
			joined.append(line);
		}
		String text = joined.toString();
		for (int at = text.indexOf(quote); at >= 0; at = text.indexOf(quote, at + 1)) {
			int end = at + quote.length();
			if (wordChar(quote.charAt(0)) && at > 0 && wordChar(text.charAt(at - 1))) {
				continue;
			}
			if (wordChar(quote.charAt(quote.length() - 1)) && end < text.length() && wordChar(text.charAt(end))) {
				continue;
			}
			int first = -1;
			int last = -1;
			for (int[] span : spans) {
				if (span[0] < end && at < span[1]) {
					first = first < 0 ? span[2] : first;
					last = span[2];
				}
			}
			found.add(new int[] { at, end, first, last });
		}
		return found;
	}

	private static boolean wordChar(char c) {
		return Character.isLetterOrDigit(c);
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
