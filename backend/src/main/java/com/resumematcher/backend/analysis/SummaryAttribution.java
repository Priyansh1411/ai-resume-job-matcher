package com.resumematcher.backend.analysis;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.profile.SkillMentionFinder.Mention;

/**
 * Whether a summary clause says a skill is something other than the
 * candidate's practical experience, judged for that skill's own mention (the
 * validator fix after Batch 5C).
 *
 * <p><b>Scope.</b> A mention's scope is its coordinated group ("Kubernetes,
 * Terraform and Ansible", "no Docker or Kubernetes"), the words before the
 * group back to the nearest boundary or other skill, and the words after it
 * up to the next boundary or other skill. Boundaries are , ; : ( ) and the
 * words "and", "but", "while", "whereas", "though", "although", "yet",
 * "however", "also", "so", "because" and "plus" outside the group. So in
 * "hands-on Redis work, though no MongoDB is shown" the denial covers MongoDB
 * only.
 *
 * <p><b>Qualifiers after the skill</b> (fix B1), allowing a few filler words
 * ("work", "experience", "configuration") and a copula:
 * <ul>
 * <li>absence: "is not shown", "is explicitly not hands-on", "is absent",
 * "as no practical experience" ("is not quantified" is not absence: it says
 * the work exists);
 * <li>learning: "is described as study", "is something the candidate is
 * studying", "described as currently being learned";
 * <li>someone else's work: "is attributed to the manager", "was maintained by
 * another team" (not "by the candidate").
 * </ul>
 * <b>Contrast before the skill:</b> "rather than", "instead of", "as opposed
 * to". <b>Third parties:</b> the resume's own rule ({@link SkillAttribution})
 * read on the clause: "a vendor whose engineers built the Kubernetes
 * platform" (but not "built by the candidate", the summary's "by me").
 *
 * <p>A qualifier only waives the need for evidence; it never credits
 * anything.
 */
final class SummaryAttribution {

	/**
	 * The text around one mention's group: lowercased words before and after
	 * it, the text before it, and the scope's bounds in the clause.
	 */
	record Scope(List<String> before, List<String> after, String beforeText, String afterText, int from, int to) {
	}

	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}'\u2019]+(?:-[\\p{L}\\p{N}'\u2019]+)*");
	private static final Pattern CONNECTORS = Pattern.compile(
			"(?iu)(?:\\s|,|/|&|\\band/or\\b|\\band\\b|\\bor\\b|\\bnor\\b|\\bplus\\b|\\bas\\s+well\\s+as\\b)*");
	/** "no Kubernetes experience or Terraform work": a negation carries over "or" and "nor". */
	private static final Pattern ALTERNATIVES = Pattern.compile("(?iu)\\s+(?:(?:experience|work|skills?|exposure"
			+ "|knowledge|usage|use|background|tooling|configuration|setup|projects?)\\s+){1,2}(?:,\\s*)?(?:or|nor)\\s+");
	private static final Pattern BOUNDARY = Pattern.compile(
			"[,;:()]|(?iu)\\b(?:and|but|while|whereas|though|although|yet|however|also|so|because|plus)\\b");
	private static final Pattern CONTRAST = Pattern.compile("(?iu)\\b(?:rather\\s+than|instead\\s+of|as\\s+opposed\\s+to)\\b");

	private static final Set<String> FILLER = Set.of("work", "experience", "use", "usage", "skills", "skill",
			"exposure", "knowledge", "familiarity", "proficiency", "background", "projects", "project", "tooling",
			"configuration", "configurations", "setup", "platform", "code", "development", "practice", "itself",
			"here");
	private static final Set<String> COPULA = Set.of("is", "are", "was", "were", "be", "been", "being", "remains",
			"remain", "appears", "appear", "seems", "seem", "looks");
	private static final Set<String> NEGATED_COPULA = Set.of("isn't", "aren't", "wasn't", "weren't", "doesn't",
			"don't", "didn't");
	private static final Set<String> ADVERBS = Set.of("only", "currently", "still", "just", "now", "explicitly",
			"clearly", "also", "merely", "mostly", "largely", "simply", "notably", "apparently", "presently");
	private static final Set<String> NEGATION = Set.of("not", "never", "no");
	private static final Set<String> ABSENT = Set.of("absent", "missing", "lacking", "unmentioned", "unshown",
			"unevidenced", "unverified", "unclear", "unconfirmed", "unproven", "unsupported", "undemonstrated",
			"unknown");
	/** After "not": what is denied is the skill's presence ("not shown"), not a detail of it ("not quantified"). */
	private static final Set<String> ABSENCE_OBJECT = Set.of("shown", "evidenced", "demonstrated", "mentioned",
			"present", "listed", "claimed", "stated", "covered", "included", "hands-on", "practical", "used",
			"applied", "visible", "apparent", "supported", "found", "indicated", "referenced", "documented",
			"reflected", "confirmed", "verified", "backed", "there", "part", "something", "an", "a", "the", "own",
			"direct", "directly", "personally", "yet", "described", "appear", "seen");
	private static final Set<String> DESCRIPTOR = Set.of("described", "presented", "framed", "characterised",
			"characterized", "mentioned", "noted", "listed", "shown", "stated", "referred", "positioned", "given",
			"identified", "indicated", "labelled", "labeled", "as", "to", "being", "been", "an", "a", "the", "area",
			"of", "something", "topic", "subject", "candidate", "applicant", "candidate's", "they", "he", "she", "is",
			"are", "was", "were", "currently", "still", "only", "early", "introductory", "ongoing", "in", "through",
			"at", "stage", "their", "own");
	private static final Set<String> LEARNING = Set.of("learning", "learned", "learnt", "studying", "study",
			"studied", "studies", "coursework", "course", "courses", "tutorial", "tutorials", "reading", "planned",
			"plan", "plans", "planning", "aspiration", "aspirational", "goal", "goals", "interest", "future",
			"progress", "training", "certification", "certifications", "exploring", "explored", "theoretical",
			"theory", "academic");
	private static final Set<String> OTHERS_WORK = Set.of("attributed", "credited", "assigned", "owned",
			"maintained", "built", "written", "developed", "handled", "managed", "operated", "run", "done",
			"delivered", "configured", "administered", "supported", "led", "implemented", "created", "designed",
			"provided", "performed");
	private static final Set<String> SELF = Set.of("me", "myself", "candidate", "applicant", "him", "her", "them",
			"himself", "herself", "themselves", "themself");
	private static final Set<String> ARTICLES = Set.of("a", "an", "the");
	private static final Pattern STOP = Pattern.compile("(?iu)\\b(?:using|via|through|by)\\b");
	private static final Pattern NEGATED_STOP = Pattern.compile("(?iu)\\b(?:without|not|never|no)\\s*$");
	private static final int DESCRIPTOR_WORDS = 8;

	private SummaryAttribution() {
	}

	/**
	 * @param clause   the NFKC-normalised clause the mentions' offsets refer to
	 * @param mentions every mention in the clause
	 */
	static Scope scope(String clause, List<Mention> mentions, Mention mention) {
		List<Mention> sorted = new ArrayList<>(mentions);
		sorted.sort(Comparator.comparingInt(Mention::start).thenComparingInt(Mention::end));
		int index = sorted.indexOf(mention);
		int first = index;
		while (first > 0 && linked(clause, sorted.get(first - 1), sorted.get(first))) {
			first--;
		}
		int last = index;
		while (last + 1 < sorted.size() && linked(clause, sorted.get(last), sorted.get(last + 1))) {
			last++;
		}
		int groupStart = sorted.get(first).start();
		int groupEnd = sorted.get(last).end();
		int from = 0;
		for (int i = 0; i < first; i++) {
			from = Math.max(from, sorted.get(i).end());
		}
		int to = clause.length();
		for (int i = last + 1; i < sorted.size(); i++) {
			if (sorted.get(i).start() >= groupEnd) {
				to = Math.min(to, sorted.get(i).start());
			}
		}
		Matcher boundary = BOUNDARY.matcher(clause);
		while (boundary.find()) {
			if (boundary.end() <= groupStart) {
				from = Math.max(from, boundary.end());
			} else if (boundary.start() >= groupEnd) {
				to = Math.min(to, boundary.start());
				break;
			}
		}
		from = Math.min(from, groupStart);
		to = Math.max(groupEnd, to);
		String beforeText = clause.substring(from, groupStart);
		String afterText = clause.substring(groupEnd, to);
		return new Scope(words(beforeText), words(afterText), beforeText, afterText, from, to);
	}

	/**
	 * Fix B2: the clause's absence, learning, conditional or requirement
	 * wording applies to this mention: in the words before its group (from a
	 * boundary or the previous skill; after "using", "via", "through" or "by",
	 * only what follows), or as the first word that describes the skill after
	 * it ("Kubernetes would strengthen", "Terraform is preferred"). Negation
	 * after the skill is {@link #qualifiedAfter}'s.
	 */
	static boolean hedged(Scope scope, Pattern hedge) {
		if (hedge.matcher(sinceLastStop(scope.beforeText())).find()) {
			return true;
		}
		List<String> after = scope.after();
		int i = skip(after, 0, FILLER);
		i = skip(after, i, COPULA);
		i = skip(after, i, ADVERBS);
		i = skip(after, i, ARTICLES);
		if (i >= after.size()) {
			return false;
		}
		String word = after.get(i);
		return !NEGATION.contains(word) && !NEGATED_COPULA.contains(word) && hedge.matcher(word).matches();
	}

	/** "without downtime using Kubernetes": what precedes "using" does not apply; "without using" still does. */
	private static String sinceLastStop(String before) {
		Matcher matcher = STOP.matcher(before);
		int start = 0;
		while (matcher.find()) {
			if (!NEGATED_STOP.matcher(before.substring(0, matcher.start())).find()) {
				start = matcher.end();
			}
		}
		return before.substring(start);
	}

	/**
	 * Fix B1: the clause says, for this mention, that the skill is not shown,
	 * being learned, someone else's work, or contrasted with what the
	 * candidate did.
	 */
	static boolean attributedElsewhere(String clause, List<Mention> mentions, Mention mention) {
		Scope scope = scope(clause, mentions, mention);
		return qualifiedAfter(scope.after()) || CONTRAST.matcher(scope.beforeText()).find()
				|| (!byCandidate(scope.after()) && SkillAttribution.creditsSomeoneElse(clause, mentions, mention));
	}

	/** "maintained by the candidate": a summary's name for the resume's "by me". */
	static boolean byCandidate(List<String> after) {
		for (int i = 0; i + 1 < after.size(); i++) {
			if (after.get(i).equals("by")) {
				int who = after.get(i + 1).equals("the") ? i + 2 : i + 1;
				if (who < after.size() && SELF.contains(after.get(who))) {
					return true;
				}
			}
		}
		return false;
	}

	static boolean qualifiedAfter(List<String> after) {
		int n = after.size();
		int i = skip(after, 0, FILLER);
		if (i + 1 < n && after.get(i).equals("as") && NEGATION.contains(after.get(i + 1))) {
			return true; // "Vue as no practical experience"
		}
		int j = i;
		boolean negatedCopula = j < n && NEGATED_COPULA.contains(after.get(j));
		boolean predicate = j < n && (COPULA.contains(after.get(j)) || negatedCopula || DESCRIPTOR.contains(after.get(j)));
		if (j < n && (COPULA.contains(after.get(j)) || negatedCopula)) {
			j++;
		}
		j = skip(after, j, ADVERBS);
		if (j < n && ABSENT.contains(after.get(j))) {
			return true;
		}
		if (negatedCopula || (j < n && NEGATION.contains(after.get(j)))) {
			int k = skip(after, negatedCopula ? j : j + 1, ADVERBS);
			if (k >= n || ABSENCE_OBJECT.contains(after.get(k))) {
				return true;
			}
		}
		if (j + 1 < n && OTHERS_WORK.contains(after.get(j))
				&& (after.get(j + 1).equals("to") || after.get(j + 1).equals("by"))) {
			int who = j + 2 < n && after.get(j + 2).equals("the") ? j + 3 : j + 2;
			if (who < n && !SELF.contains(after.get(who))) {
				return true;
			}
		}
		// "ML training pipelines" is not "ML is described as training": a predicate comes first.
		for (int k = j; predicate && k < n && k < j + DESCRIPTOR_WORDS; k++) {
			String word = after.get(k);
			if (LEARNING.contains(word)) {
				return true;
			}
			if (NEGATION.contains(word)) {
				int m = skip(after, k + 1, ADVERBS);
				return m >= n || ABSENCE_OBJECT.contains(after.get(m));
			}
			if (!DESCRIPTOR.contains(word)) {
				break;
			}
		}
		return false;
	}

	/** Two mentions in one list: only connectors ("," "and" "or" "/") between them. */
	private static boolean linked(String clause, Mention left, Mention right) {
		if (right.start() < left.end()) {
			return true; // the same span (an implied skill) or overlapping
		}
		String between = clause.substring(left.end(), right.start());
		return CONNECTORS.matcher(between).matches() || ALTERNATIVES.matcher(between).matches();
	}

	private static int skip(List<String> words, int from, Set<String> skippable) {
		int i = from;
		while (i < words.size() && skippable.contains(words.get(i))) {
			i++;
		}
		return i;
	}

	static List<String> words(String text) {
		List<String> words = new ArrayList<>();
		Matcher matcher = WORD.matcher(text.toLowerCase(Locale.ROOT).replace('\u2019', '\''));
		while (matcher.find()) {
			words.add(matcher.group());
		}
		return words;
	}

}
