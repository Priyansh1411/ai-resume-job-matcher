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
 * <li>the job names the skill;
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

	private ValidatorEvidence() {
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
			String text = SkillMentionFinder.normalise(line.text());
			List<Mention> added = new ArrayList<>();
			for (Mention found : finder.findAsTechnical(text)) {
				boolean known = line.mentions().stream().anyMatch(m -> m.skill().equals(found.skill())
						&& m.start() == found.start() && m.end() == found.end());
				if (!known && jobSkills.contains(found.skill()) && technicalUse(text, found)
						&& technicalElsewhere(lines, i, found.skill())) {
					added.add(found);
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
