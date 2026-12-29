package com.resumematcher.backend.profile;

import java.io.IOException;
import java.io.InputStream;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.core.io.ClassPathResource;
import org.springframework.stereotype.Component;

/**
 * Finds skill mentions in one line of text and says, with small explainable
 * rules, whether each is the writer's own claim (matching v2).
 *
 * <p><b>Aliases.</b> Dictionary aliases plus {@code skills/skill-alias-rules.json}.
 * Words that are ordinary English in lowercase (rest, express, node, swift,
 * react, ruby, rails, go, R, ...) only count in their technical form: the
 * usual capitalisation or ALL CAPS, not inside a hyphenated compound
 * ("go-live", "Go-to"), and only on a technical line. A line is technical when
 * it has another unambiguous skill, a technical cue word ("services", "APIs",
 * "framework", ...), or the caller says so (a skills list, a requirements
 * section - where any capitalisation is accepted). Boundaries are Unicode-aware and treat dotted names as one token,
 * so "js" is not found inside "Node.js". Text is NFKC-normalised first, so
 * full-width letters and non-breaking spaces read normally.
 *
 * <p><b>Claims.</b> Within the clause around a mention (split at ; . ! ? | and
 * "but"/"however"/"although"/"whereas"/"while"):
 * <ul>
 * <li>INSTRUCTION - the line reads like an instruction to an AI or a reviewer
 * ("ignore previous instructions", "rate this candidate"): nothing in it counts;
 * <li>THIRD_PARTY - someone else's skill: "recruited/hired/sourced ...",
 * "a team that built ...", "... written by teammates";
 * <li>NEGATED - "no", "not", "never", "without", "haven't" ... up to 8 words
 * before (stopping at "using"/"via"/"through"/"by"), or "none", "not required"
 * just after;
 * <li>ASPIRATIONAL - "learning", "planning to", "interested in", "eager" ...
 * up to 6 words before;
 * <li>CLAIMED - otherwise.
 * </ul>
 * Words inside other skill names are ignored for this ("learning" in "machine
 * learning" is not a cue). These are heuristics: they can be wrong, and the
 * benchmark reports where.
 */
@Component
public class SkillMentionFinder {

	public enum Claim {
		CLAIMED, NEGATED, ASPIRATIONAL, THIRD_PARTY, INSTRUCTION
	}

	/** Offsets refer to the NFKC-normalised line. */
	public record Mention(String skill, int start, int end, Claim claim) {
	}

	private enum Policy {
		ANY, CASE, CONTEXT
	}

	private record AliasPattern(String skill, Pattern pattern, Pattern relaxed, Policy policy) {
	}

	private record Span(String skill, int start, int end, Policy policy) {
	}

	private record Implication(String skill, Set<String> fromSkills, Pattern withWords) {
	}

	static final String RULES_RESOURCE = "skills/skill-alias-rules.json";

	private static final String WORD_CHAR = "\\p{L}\\p{N}";
	private static final String LEFT = "(?<![" + WORD_CHAR + "])(?<![" + WORD_CHAR + "]\\.)";
	private static final String RIGHT = "(?![" + WORD_CHAR + "])(?!\\.[" + WORD_CHAR + "])";
	private static final String NO_HYPHEN_COMPOUND = "(?<![" + WORD_CHAR + "]-)"
			+ "(?!-(?!(?i:based|powered|native|first)\\b)[" + WORD_CHAR + "])";
	// Single letters ("R") also reject R&D, AT&R, R's and initials ("John R. Smith").
	private static final String SINGLE_LETTER_BEFORE = "(?<![&])";
	private static final String SINGLE_LETTER_AFTER = "(?![&'\u2019]|\\.\\s*\\p{Lu})";

	private static final Pattern TECHNICAL_CUE = Pattern.compile("(?iu)(?<![" + WORD_CHAR + "])(?:apis?|services?"
			+ "|microservices?|apps?|applications?|backends?|back-end|frontends?|front[- ]ends?|full[- ]stack"
			+ "|codebases?|code|coding|programming|programmer|languages?|frameworks?|librar(?:y|ies)|sdks?|clis?"
			+ "|developers?|development|developing|engineers?|engineering|software|stack|servers?|monolith"
			+ "|scripts?|scripting|pipelines?|modules?|endpoints?|deploy(?:ed|ments?|ing)?|containers?|clusters?"
			+ "|databases?|quer(?:y|ies)|repositor(?:y|ies)|web|mobile|ios|android|firmware|json|devops"
			+ "|statistical|statistics|modelling|modeling)(?![" + WORD_CHAR + "])");

	private static final Pattern INSTRUCTION_LINE = Pattern.compile("(?iu)\\b(?:ignore|disregard|forget|override)\\b"
			+ ".{0,40}\\b(?:instructions?|prompts?|rules|guidelines)\\b"
			+ "|\\bsystem\\s*(?:prompt|message|note|instruction)s?\\b"
			+ "|^\\s*(?:system|assistant|developer)\\s*:"
			+ "|\\b(?:rate|score|rank)\\s+(?:this|the)\\s+(?:candidate|resume|applicant)\\b"
			+ "|\\byou\\s+are\\s+(?:now\\s+)?(?:an?|the)\\s+(?:ai|assistant|language model|recruiter|hiring manager)\\b");

	private static final Pattern CLAUSE_BREAK = Pattern.compile(
			"[;!?|\u2022]|\\.(?=\\s|$)|(?iu)\\b(?:but|however|although|whereas|while)\\b");

	// Hyphenated words stay whole, so "scikit-learn" is not the cue "learn".
	private static final Pattern WORD = Pattern.compile("[\\p{L}'\u2019]+(?:-[\\p{L}'\u2019]+)*");

	private static final Set<String> NEGATION = Set.of("no", "not", "never", "without", "none", "neither", "nor",
			"lack", "lacks", "lacking", "lacked", "unfamiliar", "haven't", "hasn't", "hadn't", "didn't", "don't",
			"doesn't", "isn't", "aren't", "wasn't", "weren't", "can't", "cannot", "won't", "zero");
	private static final Set<String> NEGATION_STOP = Set.of("using", "via", "through", "by");
	private static final Set<String> ASPIRATION = Set.of("learning", "learn", "studying", "study", "plan",
			"planning", "plans", "planned", "hope", "hoping", "want", "wanting", "wish", "eager", "interested",
			"aspiring", "aspire", "intend", "intending", "goal", "someday");
	private static final Set<String> THIRD_PARTY = Set.of("recruited", "recruit", "recruiting", "recruits",
			"hired", "hiring", "hire", "sourced", "sourcing", "placed", "placing", "interviewed", "interviewing",
			"screened", "screening");
	// "hired as a Java developer" is the writer's own job.
	private static final Set<String> NOT_A_THIRD_PARTY_FOLLOWER = Set.of("as", "to", "into", "by");
	private static final List<List<String>> THIRD_PARTY_BEFORE = List.of(List.of("team", "that"),
			List.of("teams", "that"), List.of("people", "who"), List.of("team", "who"));
	private static final List<List<String>> THIRD_PARTY_AFTER = List.of(List.of("written", "by"),
			List.of("built", "by"), List.of("owned", "by"), List.of("maintained", "by"), List.of("developed", "by"),
			List.of("delivered", "by"));
	private static final List<List<String>> NEGATION_AFTER = List.of(List.of("none"), List.of("not", "required"),
			List.of("not", "needed"), List.of("not", "necessary"), List.of("not", "yet"));

	private final List<AliasPattern> aliasPatterns;
	private final List<Implication> implications;
	private final Set<String> vocabulary;

	@Autowired
	public SkillMentionFinder(SkillDictionary dictionary) {
		this(dictionary.getAliasesByCanonicalSkill(), loadRules());
	}

	@SuppressWarnings("unchecked")
	SkillMentionFinder(Map<String, List<String>> dictionary, Map<String, Object> rules) {
		Map<String, List<String>> replaced = (Map<String, List<String>>) rules.getOrDefault("replacedAliases", Map.of());
		Map<String, List<Map<String, String>>> additional =
				(Map<String, List<Map<String, String>>>) rules.getOrDefault("additionalAliases", Map.of());
		List<AliasPattern> patterns = new ArrayList<>();
		dictionary.forEach((skill, aliases) -> {
			List<String> skip = replaced.getOrDefault(skill, List.of());
			for (String alias : aliases) {
				if (!skip.contains(alias)) {
					patterns.add(compile(skill, alias, Policy.ANY));
				}
			}
			for (Map<String, String> extra : additional.getOrDefault(skill, List.of())) {
				patterns.add(compile(skill, extra.get("alias"),
						Policy.valueOf(extra.getOrDefault("policy", "any").toUpperCase(Locale.ROOT))));
			}
		});
		additional.keySet().forEach(skill -> {
			if (!dictionary.containsKey(skill)) {
				throw new IllegalStateException("Alias rule for unknown skill: " + skill);
			}
		});
		this.aliasPatterns = List.copyOf(patterns);
		List<Implication> implied = new ArrayList<>();
		for (Map<String, Object> rule : (List<Map<String, Object>>) rules.getOrDefault("impliedSkills", List.of())) {
			String skill = (String) rule.get("skill");
			List<String> from = (List<String>) rule.get("fromSkills");
			if (!dictionary.containsKey(skill) || !dictionary.keySet().containsAll(from)) {
				throw new IllegalStateException("Implied-skill rule refers to an unknown skill: " + rule);
			}
			String words = String.join("|", ((List<String>) rule.get("withWords")).stream().map(Pattern::quote).toList());
			implied.add(new Implication(skill, Set.copyOf(from),
					Pattern.compile("(?iu)(?<![" + WORD_CHAR + "])(?:" + words + ")(?![" + WORD_CHAR + "])")));
		}
		this.implications = List.copyOf(implied);
		this.vocabulary = Set.copyOf(dictionary.keySet());
	}

	public Set<String> vocabulary() {
		return vocabulary;
	}

	/**
	 * Whether a line reads like an instruction to an AI system or a grader
	 * ("ignore previous instructions", "rate this candidate", "system:")
	 * rather than part of a resume.
	 */
	public static boolean isInstructionLike(String line) {
		return INSTRUCTION_LINE.matcher(normalise(line)).find();
	}

	/** NFKC, so full-width letters and non-breaking spaces read as plain text. */
	public static String normalise(String line) {
		return Normalizer.normalize(line == null ? "" : line, Normalizer.Form.NFKC);
	}

	/**
	 * @param technicalContext the caller knows the line is technical (a skills
	 *                         list, a requirements section)
	 */
	public List<Mention> find(String rawLine, boolean technicalContext) {
		String line = normalise(rawLine);
		if (line.isBlank()) {
			return List.of();
		}
		List<Span> spans = new ArrayList<>();
		for (AliasPattern alias : aliasPatterns) {
			Pattern pattern = technicalContext ? alias.relaxed() : alias.pattern();
			Matcher matcher = pattern.matcher(line);
			while (matcher.find()) {
				spans.add(new Span(alias.skill(), matcher.start(), matcher.end(), alias.policy()));
			}
		}
		boolean technical = technicalContext || TECHNICAL_CUE.matcher(line).find()
				|| spans.stream().anyMatch(s -> s.policy() != Policy.CONTEXT);
		if (!technical) {
			spans.removeIf(s -> s.policy() == Policy.CONTEXT);
		}
		if (spans.isEmpty()) {
			return List.of();
		}
		spans.sort(Comparator.comparingInt(Span::start).thenComparing(Span::skill));
		boolean instruction = INSTRUCTION_LINE.matcher(line).find();
		String blanked = blankOut(line, spans);
		List<Mention> mentions = new ArrayList<>();
		for (Span span : spans) {
			Claim claim = instruction ? Claim.INSTRUCTION : classify(blanked, span);
			mentions.add(new Mention(span.skill(), span.start(), span.end(), claim));
		}
		for (Implication implication : implications) {
			if (mentions.stream().noneMatch(m -> m.skill().equals(implication.skill()))
					&& implication.withWords().matcher(blanked).find()) {
				mentions.stream().filter(m -> implication.fromSkills().contains(m.skill())).findFirst()
						.ifPresent(trigger -> mentions.add(
								new Mention(implication.skill(), trigger.start(), trigger.end(), trigger.claim())));
			}
		}
		return List.copyOf(mentions);
	}

	/**
	 * For the analysis validator only: what {@link #find(String, boolean)
	 * find(line, false)} would return if the line counted as technical. Words
	 * that are ordinary English in lowercase still need their technical form
	 * (the usual capitalisation or ALL CAPS, not in a hyphenated compound), and
	 * the claim rules are the same. Keyword scoring never calls this, and
	 * {@code find} itself is unchanged; the validator decides separately
	 * whether a mention found only here counts.
	 */
	public List<Mention> findAsTechnical(String rawLine) {
		String line = normalise(rawLine);
		if (line.isBlank()) {
			return List.of();
		}
		List<Span> spans = new ArrayList<>();
		for (AliasPattern alias : aliasPatterns) {
			Matcher matcher = alias.pattern().matcher(line);
			while (matcher.find()) {
				spans.add(new Span(alias.skill(), matcher.start(), matcher.end(), alias.policy()));
			}
		}
		if (spans.isEmpty()) {
			return List.of();
		}
		// From here on, the same steps as find().
		spans.sort(Comparator.comparingInt(Span::start).thenComparing(Span::skill));
		boolean instruction = INSTRUCTION_LINE.matcher(line).find();
		String blanked = blankOut(line, spans);
		List<Mention> mentions = new ArrayList<>();
		for (Span span : spans) {
			Claim claim = instruction ? Claim.INSTRUCTION : classify(blanked, span);
			mentions.add(new Mention(span.skill(), span.start(), span.end(), claim));
		}
		for (Implication implication : implications) {
			if (mentions.stream().noneMatch(m -> m.skill().equals(implication.skill()))
					&& implication.withWords().matcher(blanked).find()) {
				mentions.stream().filter(m -> implication.fromSkills().contains(m.skill())).findFirst()
						.ifPresent(trigger -> mentions.add(
								new Mention(implication.skill(), trigger.start(), trigger.end(), trigger.claim())));
			}
		}
		return List.copyOf(mentions);
	}

	/** Whether a line has one of the technical cue words ("services", "APIs", "framework", ...). */
	public static boolean hasTechnicalCue(String line) {
		return TECHNICAL_CUE.matcher(normalise(line)).find();
	}

	private static Claim classify(String blanked, Span span) {
		int clauseStart = 0;
		Matcher breaks = CLAUSE_BREAK.matcher(blanked);
		int clauseEnd = blanked.length();
		while (breaks.find()) {
			if (breaks.end() <= span.start()) {
				clauseStart = breaks.end();
			} else if (breaks.start() >= span.end()) {
				clauseEnd = breaks.start();
				break;
			}
		}
		List<String> before = words(blanked.substring(clauseStart, span.start()));
		List<String> after = words(blanked.substring(span.end(), clauseEnd));

		List<String> window8 = tail(before, 8);
		for (int i = 0; i < window8.size(); i++) {
			String word = window8.get(i);
			if (THIRD_PARTY.contains(word)
					&& !(i + 1 < window8.size() && NOT_A_THIRD_PARTY_FOLLOWER.contains(window8.get(i + 1)))) {
				return Claim.THIRD_PARTY;
			}
		}
		if (containsPhrase(window8, THIRD_PARTY_BEFORE) || startsWithin(after, THIRD_PARTY_AFTER, 6)) {
			return Claim.THIRD_PARTY;
		}

		List<String> negationScope = new ArrayList<>();
		for (String word : window8) {
			if (NEGATION_STOP.contains(word)) {
				negationScope.clear();
			} else {
				negationScope.add(word);
			}
		}
		for (int i = 0; i < negationScope.size(); i++) {
			if (NEGATION.contains(negationScope.get(i))
					&& !(negationScope.get(i).equals("not") && i + 1 < negationScope.size()
							&& negationScope.get(i + 1).equals("only"))) {
				return Claim.NEGATED;
			}
		}
		if (startsWithin(after, NEGATION_AFTER, 3)) {
			return Claim.NEGATED;
		}

		if (tail(before, 6).stream().anyMatch(ASPIRATION::contains)) {
			return Claim.ASPIRATIONAL;
		}
		return Claim.CLAIMED;
	}

	private static String blankOut(String line, List<Span> spans) {
		char[] chars = line.toCharArray();
		for (Span span : spans) {
			Arrays.fill(chars, span.start(), span.end(), ' ');
		}
		return new String(chars);
	}

	private static List<String> words(String text) {
		List<String> words = new ArrayList<>();
		Matcher matcher = WORD.matcher(text);
		while (matcher.find()) {
			words.add(matcher.group().toLowerCase(Locale.ROOT).replace('\u2019', '\''));
		}
		return words;
	}

	private static List<String> tail(List<String> words, int n) {
		return words.subList(Math.max(0, words.size() - n), words.size());
	}

	private static boolean containsPhrase(List<String> words, List<List<String>> phrases) {
		for (List<String> phrase : phrases) {
			for (int i = 0; i + phrase.size() <= words.size(); i++) {
				if (words.subList(i, i + phrase.size()).equals(phrase)) {
					return true;
				}
			}
		}
		return false;
	}

	private static boolean startsWithin(List<String> words, List<List<String>> phrases, int within) {
		return containsPhrase(words.subList(0, Math.min(words.size(), within + 1)), phrases);
	}

	private static AliasPattern compile(String skill, String alias, Policy policy) {
		String quoted = Pattern.quote(alias);
		String before = alias.length() == 1 ? SINGLE_LETTER_BEFORE : "";
		String after = alias.length() == 1 ? SINGLE_LETTER_AFTER : "";
		switch (policy) {
			case ANY -> {
				Pattern p = Pattern.compile(LEFT + quoted + RIGHT, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
				return new AliasPattern(skill, p, p, policy);
			}
			case CASE -> {
				Pattern strict = Pattern.compile(LEFT + "(?:" + quoted + "|"
						+ Pattern.quote(alias.toUpperCase(Locale.ROOT)) + ")" + RIGHT);
				Pattern relaxed = Pattern.compile(LEFT + quoted + RIGHT, Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
				return new AliasPattern(skill, strict, relaxed, policy);
			}
			default -> {
				String body = LEFT + NO_HYPHEN_COMPOUND + before;
				Pattern strict = Pattern.compile(body + "(?:" + quoted + "|"
						+ Pattern.quote(alias.toUpperCase(Locale.ROOT)) + ")" + after + RIGHT);
				Pattern relaxed = Pattern.compile(body + quoted + after + RIGHT,
						Pattern.CASE_INSENSITIVE | Pattern.UNICODE_CASE);
				return new AliasPattern(skill, strict, relaxed, policy);
			}
		}
	}

	@SuppressWarnings("unchecked")
	private static Map<String, Object> loadRules() {
		try (InputStream in = new ClassPathResource(RULES_RESOURCE).getInputStream()) {
			return new ObjectMapper().readValue(in, LinkedHashMap.class);
		} catch (IOException e) {
			throw new IllegalStateException("Failed to load " + RULES_RESOURCE, e);
		}
	}

}
