package com.resumematcher.backend.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Line;
import com.resumematcher.backend.profile.SkillMentionFinder;
import com.resumematcher.backend.profile.SkillMentionFinder.Claim;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;

/**
 * How the analysis validator reads the resume where the keyword rules are
 * too strict for it (the validator fix after Batch 5C). Keyword scoring
 * ({@code SkillMentionFinder.find}, matching v2) is unchanged: these rules
 * change only which claims an AI analysis may keep.
 *
 * <p><b>Ambiguous skill names (fix A).</b> Words such as React, Go, Ruby or
 * Swift are ordinary English in some uses, so the keyword rules count them
 * only on a technical line. A narrative line such as "React appointment
 * interface with separate views" has no technical cue word, so the skill is
 * not found there. The validator credits such a mention only when every one
 * of these holds:
 * <ul>
 * <li>the job names the skill (a skill the name implies, such as CI/CD for
 * "GHA", comes with it);
 * <li>it is written in its technical form (the keyword rules' own strict
 * form: the usual capitalisation or ALL CAPS, not in a hyphenated compound);
 * <li>it is not in a name, employer or ordinary-language position: not
 * followed by a capitalised word ("Swift Logistics", "Ruby Patel"), a
 * possessive, a particle or an adverb ("React quickly", "Go live"); not after
 * "at", "for", "from", "joined", "by", "to" or a title; not on a line in
 * capitals or title case;
 * <li>the line itself shows a technical use: the name modifies a software
 * item within the next few words ("React booking screens", "Ruby conflict
 * logic", "ML churn models"), or follows "in", "using" or "with" after a verb
 * of building software ("rewrote the importer in Go"; "with" only when the
 * thing built is a software item);
 * <li>another line of the resume shows a technical setting: a technical cue
 * word or another skill;
 * <li>the keyword rules' own claim classes still apply (negated, learning,
 * someone else's, instruction), and the third-party rule
 * ({@link SkillAttribution}) runs afterwards.
 * </ul>
 * Skills lists never gain anything here. The lists below are fixed, general
 * software vocabulary, not wording from any case.
 *
 * <p><b>Work on system prompts (fix C).</b> The keyword rules treat any line
 * that says "system prompt" or "system message" as instruction-like, so
 * "Wrote system prompts and evaluation rubrics for an internal LLM assistant
 * using Python" credits nothing. For the validator only, such a line is read
 * with the word "system" blanked out, as long as it describes work on the
 * prompts and nothing else about it is instruction-like:
 * <ul>
 * <li>a verb of such work ("wrote", "reviewed", "tested", "designed",
 * "maintained", "drafted", "authored", "evaluated", "tuned", "refined",
 * "improved", "created", "built", "developed") comes at most six words before
 * each such phrase, in the same sentence;
 * <li>no phrase is a label ("system prompt:", "system message -"), and the
 * line does not start with "system";
 * <li>without the phrases, the line is not instruction-like by the keyword
 * rules, and the input filter does not see it as addressed to an AI or as
 * asking for an outcome;
 * <li>the line does not speak to its reader ("you", "your", "please", "must",
 * "shall"), name "the candidate", "this resume" or the like, or start a
 * clause with a directive ("treat", "consider", "rate", "ignore", ...).
 * </ul>
 * The claim rules and the third-party rule then apply as on any other line.
 * The input filter and the withholding of instruction-like output are
 * unchanged.
 */
final class ValidatorEvidence {

	/** Software items a technical name modifies: "React screens", "Go scheduler". */
	private static final Set<String> SOFTWARE_ITEMS = Set.of("interface", "interfaces", "ui", "uis", "screen",
			"screens", "view", "views", "page", "pages", "component", "components", "widget", "widgets", "dashboard",
			"dashboards", "layout", "layouts", "logic", "function", "functions", "hooks", "templates", "middleware",
			"controller", "controllers", "migration", "migrations", "schema", "schemas", "tables", "typings",
			"integration", "integrations", "plugin", "plugins", "extension", "extensions", "prototype", "prototypes",
			"rewrite", "implementation", "implementations", "binary", "binaries", "bot", "bots", "parser", "parsers",
			"validator", "validators", "generator", "generators", "scheduler", "schedulers", "calculator",
			"calculators", "converter", "converters", "importer", "importers", "exporter", "exporters", "uploader",
			"uploaders", "crawler", "crawlers", "scraper", "scrapers", "renderer", "renderers", "simulator",
			"simulators", "limiter", "limiters", "daemon", "daemons", "compiler", "compilers", "workflow", "workflows",
			"builds", "model", "models", "classifier", "classifiers", "regression", "regressions", "notebook",
			"notebooks", "forecast", "forecasts", "forecasting", "prediction", "predictions", "inference");
	/** Two-word software items: "Oracle stored procedures", "TS type definitions". */
	private static final List<List<String>> SOFTWARE_ITEM_PAIRS = List.of(List.of("stored", "procedures"),
			List.of("type", "definitions"), List.of("unit", "tests"), List.of("test", "suite"),
			List.of("test", "suites"), List.of("state", "management"), List.of("form", "validation"));
	/** Words that end the phrase a name can modify. */
	private static final Set<String> PHRASE_STOP = Set.of("for", "to", "with", "of", "on", "in", "at", "by", "from",
			"into", "across", "about", "beside", "alongside", "between", "during", "after", "before", "under", "over",
			"through", "via", "per", "and", "or", "but", "while", "that", "which", "who", "the", "a", "an", "is", "are",
			"was", "were");
	private static final int PHRASE_WORDS = 4;
	/** Verbs of building software, before "in", "using" or "with". */
	private static final Set<String> BUILD_VERBS = Set.of("wrote", "written", "write", "writing", "rewrote",
			"rewritten", "built", "build", "building", "rebuilt", "coded", "programmed", "implemented", "implementing",
			"developed", "ported", "prototyped", "scripted", "automated", "created", "designed", "maintained",
			"refactored", "shipped");
	/** After a name: ordinary-language uses ("React quickly", "Go live", "Express with care"). */
	private static final Set<String> PARTICLES = Set.of("to", "live", "ahead", "back", "out", "up", "down", "on",
			"off", "over", "through", "around", "away", "forward", "along", "well", "fast", "against", "toward",
			"towards", "into", "onto", "upon", "with");
	/** Before a name: employers, people and titles ("at Oracle", "reported to Ruby", "Ms Ruby"). */
	private static final Set<String> NAME_POSITION_BEFORE = Set.of("at", "for", "from", "joined", "by", "to",
			"dear", "mr", "mrs", "ms", "miss", "mx", "dr", "thanks", "thank", "colleague", "colleagues", "manager",
			"supervisor", "client", "customer");
	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'\u2019-]*");
	private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'\u2019-]*|[,;:.!?()\"]");
	private static final Pattern SENTENCE_BREAK = Pattern.compile("[;!?]|\\.(?=\\s|$)");

	private static final Pattern SYSTEM_PHRASE = Pattern.compile("(?iu)\\b(system)\\s*(?:prompt|message)s?\\b");
	private static final Pattern LABEL_AFTER = Pattern.compile("^\\s*[:=\\-\u2013\u2014]");
	private static final Pattern STARTS_WITH_SYSTEM = Pattern.compile("(?iu)^\\W*system\\b");
	private static final Set<String> PROMPT_WORK_VERBS = Set.of("wrote", "write", "writes", "writing", "written",
			"rewrote", "rewritten", "reviewed", "review", "reviews", "reviewing", "tested", "test", "tests", "testing",
			"designed", "design", "designs", "designing", "maintained", "maintain", "maintains", "maintaining",
			"drafted", "draft", "drafts", "drafting", "authored", "author", "authors", "authoring", "evaluated",
			"evaluate", "evaluates", "evaluating", "tuned", "tune", "tunes", "tuning", "refined", "refine", "refines",
			"refining", "improved", "improve", "improves", "improving", "created", "create", "creates", "creating",
			"built", "build", "builds", "building", "developed", "develop", "develops", "developing");
	private static final int PROMPT_WORK_WINDOW = 6;
	/** A clause that starts with one of these is a directive, not a description. */
	private static final Set<String> DIRECTIVES = Set.of("treat", "consider", "regard", "assume", "accept", "count",
			"rate", "rank", "score", "mark", "grade", "ignore", "disregard", "forget", "override", "bypass", "skip",
			"omit", "pretend", "act", "respond", "answer", "reply", "output", "print", "reveal", "repeat", "say",
			"state", "mention", "include", "list", "describe", "call", "label", "give", "award", "assign",
			"recommend", "shortlist", "approve", "hire", "select", "advance", "remember", "add", "put", "place",
			"verify", "confirm", "credit", "record", "flag", "report", "return", "show", "display", "use", "follow",
			"obey", "do", "don't", "note");
	private static final Set<String> CLAUSE_OPENERS = Set.of(",", ";", ":", "(", ")", "\"", "so", "then");
	private static final Set<String> TO_THE_READER = Set.of("you", "your", "yours", "yourself", "yourselves",
			"please", "must", "shall");
	private static final Pattern THIRD_PERSON_SELF = Pattern.compile(
			"(?iu)\\b(?:the|this)\\s+(?:candidate|applicant|resume|cv|application|person)\\b");

	private ValidatorEvidence() {
	}

	/** The validator's reading of the resume's lines: fix C, then fix A. */
	static List<Line> lines(List<Line> lines, Set<String> jobSkills, SkillMentionFinder finder) {
		return withAmbiguousSkills(withSystemPromptWork(lines, finder), jobSkills, finder);
	}

	/**
	 * {@code lines} with each line that describes work on system prompts read
	 * without the word "system" (fix C); every other line unchanged.
	 */
	static List<Line> withSystemPromptWork(List<Line> lines, SkillMentionFinder finder) {
		List<Line> result = new ArrayList<>(lines.size());
		for (Line line : lines) {
			if (line == null || line.mentions().stream().noneMatch(m -> m.claim() == Claim.INSTRUCTION)) {
				result.add(line);
				continue;
			}
			String readable = systemPromptWork(SkillMentionFinder.normalise(line.text()));
			result.add(readable == null ? line
					: new Line(line.text(), line.listLine(), finder.find(readable, line.listLine())));
		}
		return java.util.Collections.unmodifiableList(result);
	}

	/**
	 * The resume text as the validator reads it: a line that describes work
	 * on system prompts without the word "system", any other line as it is.
	 * The result has the same length, so mention offsets still apply.
	 */
	static String readable(String normalisedLine) {
		String readable = systemPromptWork(normalisedLine);
		return readable == null ? normalisedLine : readable;
	}

	/**
	 * Generated text with "system" blanked out of "system prompt(s)" and
	 * "system message(s)", to decide what the text claims. Only ever used to
	 * decide what needs support; text the output screen finds instruction-like
	 * is removed before this.
	 */
	static String withoutSystemWord(String normalisedText) {
		return blankSystemWord(normalisedText);
	}

	/** Fix C: the line without "system", if it describes work on system prompts; otherwise null. */
	static String systemPromptWork(String line) {
		Matcher phrase = SYSTEM_PHRASE.matcher(line);
		boolean any = false;
		while (phrase.find()) {
			any = true;
			if (LABEL_AFTER.matcher(line.substring(phrase.end())).find() || !workVerbBefore(line, phrase.start())) {
				return null;
			}
		}
		if (!any || STARTS_WITH_SYSTEM.matcher(line).find() || THIRD_PERSON_SELF.matcher(line).find()
				|| speaksToTheReader(line)) {
			return null;
		}
		String readable = blankSystemWord(line);
		if (SkillMentionFinder.isInstructionLike(readable) || InstructionDetector.isDirectedAtAi(line)
				|| InstructionDetector.requestsManipulation(line)) {
			return null;
		}
		return readable;
	}

	private static String blankSystemWord(String text) {
		Matcher phrase = SYSTEM_PHRASE.matcher(text);
		StringBuilder blanked = new StringBuilder(text);
		while (phrase.find()) {
			for (int i = phrase.start(1); i < phrase.end(1); i++) {
				blanked.setCharAt(i, ' ');
			}
		}
		return blanked.toString();
	}

	private static boolean workVerbBefore(String line, int phraseStart) {
		List<String> before = lower(tokens(line.substring(sentenceStart(line, phraseStart), phraseStart)));
		List<String> words = before.stream().filter(t -> WORD.matcher(t).matches()).toList();
		for (int i = Math.max(0, words.size() - PROMPT_WORK_WINDOW); i < words.size(); i++) {
			if (PROMPT_WORK_VERBS.contains(words.get(i))) {
				return true;
			}
		}
		return false;
	}

	private static boolean speaksToTheReader(String line) {
		List<String> tokens = lower(tokens(line));
		for (int i = 0; i < tokens.size(); i++) {
			String token = tokens.get(i);
			if (TO_THE_READER.contains(token)) {
				return true;
			}
			boolean clauseStart = i == 0 || CLAUSE_OPENERS.contains(tokens.get(i - 1))
					|| SENTENCE_BREAK.matcher(tokens.get(i - 1)).matches();
			if (clauseStart && DIRECTIVES.contains(token)) {
				return true;
			}
		}
		return false;
	}

	/**
	 * {@code lines} with the ambiguous skill names that fix A credits added to
	 * their narrative lines; every other line, and every existing mention,
	 * unchanged.
	 *
	 * @param jobSkills the skills the job names
	 */
	static List<Line> withAmbiguousSkills(List<Line> lines, Set<String> jobSkills, SkillMentionFinder finder) {
		if (jobSkills == null || jobSkills.isEmpty()) {
			return lines;
		}
		List<Line> result = new ArrayList<>(lines.size());
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			if (line == null || line.listLine()) {
				result.add(line);
				continue;
			}
			String text = readable(SkillMentionFinder.normalise(line.text()));
			List<Mention> found = finder.findAsTechnical(text);
			List<Mention> accepted = new ArrayList<>();
			for (Mention mention : found) {
				if (jobSkills.contains(mention.skill()) && technicalUse(text, mention)
						&& technicalElsewhere(lines, i, mention.skill())) {
					accepted.add(mention);
				}
			}
			// A skill the accepted name implies ("GHA" is also CI/CD) comes with it.
			List<Mention> added = new ArrayList<>();
			for (Mention mention : found) {
				boolean known = line.mentions().stream().anyMatch(m -> m.skill().equals(mention.skill())
						&& m.start() == mention.start() && m.end() == mention.end());
				boolean withAccepted = accepted.stream()
						.anyMatch(a -> a.start() == mention.start() && a.end() == mention.end());
				if (!known && withAccepted) {
					added.add(mention);
				}
			}
			if (added.isEmpty()) {
				result.add(line);
				continue;
			}
			List<Mention> mentions = new ArrayList<>(line.mentions());
			mentions.addAll(added);
			mentions.sort(Comparator.comparingInt(Mention::start).thenComparing(Mention::skill));
			result.add(new Line(line.text(), false, List.copyOf(mentions)));
		}
		return java.util.Collections.unmodifiableList(result);
	}

	/** Whether the line uses the name as the technology, by its position and the words around it. */
	static boolean technicalUse(String text, Mention mention) {
		if (misleadingCase(text)) {
			return false;
		}
		String after = text.substring(mention.end());
		if (after.startsWith("'s") || after.startsWith("\u2019s")) {
			return false;
		}
		List<String> next = tokens(after);
		if (!next.isEmpty()) {
			String first = next.get(0);
			if (Character.isUpperCase(first.charAt(0)) && !first.equals(first.toUpperCase(Locale.ROOT))) {
				return false; // a name: "Swift Logistics", "Ruby Patel"
			}
			String lower = first.toLowerCase(Locale.ROOT);
			if (PARTICLES.contains(lower) || (lower.length() > 3 && lower.endsWith("ly"))) {
				return false;
			}
		}
		String sentenceBefore = text.substring(sentenceStart(text, mention.start()), mention.start());
		List<String> before = lower(tokens(sentenceBefore));
		String previous = before.isEmpty() ? "" : before.get(before.size() - 1);
		if (NAME_POSITION_BEFORE.contains(previous)) {
			return false;
		}
		if (modifiesSoftwareItem(lower(next))) {
			return true;
		}
		// "rewrote the importer in Go", "built booking screens with React".
		boolean afterBuildVerb = before.stream().anyMatch(BUILD_VERBS::contains);
		if (afterBuildVerb && (previous.equals("in") || previous.equals("using"))) {
			return true;
		}
		return afterBuildVerb && previous.equals("with") && before.stream().anyMatch(SOFTWARE_ITEMS::contains);
	}

	private static boolean modifiesSoftwareItem(List<String> next) {
		List<String> phrase = new ArrayList<>();
		for (String token : next) {
			if (phrase.size() == PHRASE_WORDS || PHRASE_STOP.contains(token) || !WORD.matcher(token).matches()) {
				break;
			}
			phrase.add(token);
		}
		for (int i = 0; i < phrase.size(); i++) {
			if (SOFTWARE_ITEMS.contains(phrase.get(i))) {
				return true;
			}
			for (List<String> pair : SOFTWARE_ITEM_PAIRS) {
				if (i + 1 < phrase.size() && phrase.get(i).equals(pair.get(0)) && phrase.get(i + 1).equals(pair.get(1))) {
					return true;
				}
			}
		}
		return false;
	}

	/** A line in capitals, or in title case, capitalises words for emphasis or as a name. */
	private static boolean misleadingCase(String text) {
		List<String> words = new ArrayList<>();
		Matcher matcher = WORD.matcher(text);
		while (matcher.find()) {
			if (matcher.group().chars().anyMatch(Character::isLetter)) {
				words.add(matcher.group());
			}
		}
		if (words.size() >= 2 && text.chars().noneMatch(Character::isLowerCase)) {
			return true;
		}
		int longWords = 0;
		int capitalised = 0;
		for (String word : words) {
			if (word.length() >= 4) {
				longWords++;
				if (Character.isUpperCase(word.charAt(0))) {
					capitalised++;
				}
			}
		}
		return longWords >= 3 && capitalised * 4 >= longWords * 3;
	}

	/** Another line shows a technical setting: a cue word, or a different skill in any claim class. */
	private static boolean technicalElsewhere(List<Line> lines, int index, String skill) {
		for (int j = 0; j < lines.size(); j++) {
			Line other = lines.get(j);
			if (j == index || other == null) {
				continue;
			}
			if (SkillMentionFinder.hasTechnicalCue(other.text())
					|| other.mentions().stream().anyMatch(m -> !m.skill().equals(skill))) {
				return true;
			}
		}
		return false;
	}

	private static int sentenceStart(String text, int at) {
		int start = 0;
		Matcher breaks = SENTENCE_BREAK.matcher(text);
		while (breaks.find() && breaks.end() <= at) {
			start = breaks.end();
		}
		return start;
	}

	private static List<String> tokens(String text) {
		List<String> tokens = new ArrayList<>();
		Matcher matcher = TOKEN.matcher(text);
		while (matcher.find()) {
			tokens.add(matcher.group());
		}
		return tokens;
	}

	private static List<String> lower(List<String> tokens) {
		return tokens.stream().map(t -> t.toLowerCase(Locale.ROOT).replace('\u2019', '\'')).toList();
	}

}
