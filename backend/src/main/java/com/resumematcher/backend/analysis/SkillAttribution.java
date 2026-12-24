package com.resumematcher.backend.analysis;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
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
 * Finds resume lines that credit a skill to someone other than the candidate,
 * for the analysis validator only. Keyword scoring keeps its own rules
 * ({@code SkillMentionFinder}, matching v2), so the deterministic match
 * result does not change; this check can only make the AI analysis stricter
 * than the keyword result, never more generous.
 *
 * <p>Within the clause around a skill (split at ; : ! ? | and sentence ends,
 * and at "but", "however", "although", "whereas", "while"), the skill is
 * someone else's when, before it:
 * <ul>
 * <li>another party is the subject of a verb of building, changing or running
 * software: "the vendor's engineers set up Terraform", "contractors migrated
 * the billing system to AWS", "they built the MVP with Node.js";
 * <li>a relative clause gives another party such a verb: "interns who wrote
 * Docker configurations", "a partner whose platform runs on GCP";
 * <li>the candidate handed the work over: "outsourced", "delegated",
 * "subcontracted", "commissioned";
 * </ul>
 * or, after it, a passive names another party: "the Elasticsearch cluster
 * operated by the search team".
 *
 * <p>The candidate takes the skill back with "I", "we", ", and" or ", then"
 * after the other party, or "myself" or "personally" after it. A team the
 * candidate belongs to ("our team", "our squad") is not another party; "my
 * team" and "our contractors" are. Consumers are not creators: "customers who
 * use AWS" and "services used by 30 teams" credit nobody else.
 *
 * <p>A heuristic over English phrasing, like the keyword rules. It misses
 * other constructions (an active relative clause after the skill, "the API
 * that the backend engineers implemented"; participles, "developers working
 * in Rails") and can misread a line, and the suites that measure it record
 * where.
 */
final class SkillAttribution {

	private static final Pattern CLAUSE_BREAK = Pattern.compile("[;:!?|\u2022]|\\.(?=\\s|$)|\\s[-\u2013\u2014]\\s"
			+ "|(?iu)\\b(?:but|however|although|whereas|while)\\b");
	private static final Pattern TOKEN = Pattern.compile("[\\p{L}\\p{N}'\u2019]+(?:-[\\p{L}\\p{N}'\u2019]+)*|,");

	/** People and organisations that can do the work instead of the candidate. */
	private static final Set<String> PARTIES = Set.of("vendor", "vendors", "contractor", "contractors", "consultant",
			"consultants", "consultancy", "consultancies", "agency", "agencies", "partner", "partners", "supplier",
			"suppliers", "outsourcer", "outsourcers", "freelancer", "freelancers", "integrator", "integrators", "firm",
			"firms", "company", "companies", "customer", "customers", "team", "teams", "squad", "squads",
			"department", "departments", "engineer", "engineers", "developer", "developers", "programmer",
			"programmers", "colleague", "colleagues", "teammate", "teammates", "coworker", "coworkers", "co-worker",
			"co-workers", "peer", "peers", "staff", "employee", "employees", "intern", "interns", "student",
			"students", "mentee", "mentees", "trainee", "trainees", "junior", "juniors", "manager", "managers",
			"analyst", "analysts", "administrator", "administrators", "admin", "admins", "someone", "others",
			"people");
	/** Groups the candidate may belong to: "our team" includes the candidate. */
	private static final Set<String> OWN_GROUPS = Set.of("team", "teams", "squad", "squads", "department",
			"departments", "company", "companies");
	private static final Set<String> INCLUSIVE = Set.of("our", "we");
	/** Pronoun subjects only with an unambiguous past-tense verb: "they run on Kubernetes" is about services. */
	private static final Set<String> PRONOUNS = Set.of("he", "she", "they");
	private static final Set<String> PRONOUN_VERBS = Set.of("built", "rebuilt", "wrote", "rewrote", "developed",
			"implemented", "created", "designed", "coded", "programmed", "shipped", "deployed", "configured",
			"migrated", "maintained", "fixed", "refactored", "engineered", "set", "launched", "integrated",
			"automated", "administered", "provisioned", "ported", "trained");

	/** Verbs of building, changing or running software. */
	private static final Set<String> WORK_VERBS = Set.of("build", "builds", "built", "rebuild", "rebuilds", "rebuilt",
			"develop", "develops", "developed", "write", "writes", "wrote", "rewrite", "rewrites", "rewrote",
			"implement", "implements", "implemented", "maintain", "maintains", "maintained", "run", "runs", "ran",
			"operate", "operates", "operated", "handle", "handles", "handled", "manage", "manages", "managed", "own",
			"owns", "owned", "deliver", "delivers", "delivered", "design", "designs", "designed", "create", "creates",
			"created", "code", "codes", "coded", "deploy", "deploys", "deployed", "configure", "configures",
			"configured", "migrate", "migrates", "migrated", "set", "sets", "provision", "provisions", "provisioned",
			"program", "programs", "programmed", "engineered", "ship", "ships", "shipped", "fix", "fixes", "fixed",
			"debug", "debugs", "debugged", "refactor", "refactors", "refactored", "integrate", "integrates",
			"integrated", "automate", "automates", "automated", "administer", "administers", "administered",
			"support", "supports", "supported", "upgrade", "upgrades", "upgraded", "install", "installs", "installed",
			"launch", "launches", "launched", "port", "ports", "ported", "optimise", "optimises", "optimised",
			"optimize", "optimizes", "optimized", "tune", "tunes", "tuned", "test", "tests", "tested", "train",
			"trains", "trained");
	/** Allowed between a party and its verb: "the vendor had already built". */
	private static final Set<String> AUXILIARIES = Set.of("had", "have", "has", "also", "then", "later", "already",
			"always", "originally", "previously", "first", "once", "still", "now", "jointly");
	private static final Set<String> RELATIVES = Set.of("who", "whose", "that", "which");
	private static final Set<String> HANDED_OVER = Set.of("outsourced", "outsource", "outsourcing", "delegated",
			"delegate", "delegating", "subcontracted", "offshored", "commissioned");
	private static final Set<String> PASSIVE_WORK = Set.of("built", "rebuilt", "written", "rewritten", "developed",
			"implemented", "maintained", "run", "operated", "managed", "handled", "owned", "delivered", "designed",
			"created", "coded", "deployed", "configured", "migrated", "provisioned", "programmed", "engineered",
			"shipped", "administered", "supported", "set", "integrated", "automated", "fixed", "refactored");
	private static final Set<String> SELF = Set.of("me", "myself", "us", "our", "we", "ourselves");
	private static final Set<String> FIRST_PERSON = Set.of("i", "we", "i've", "we've", "i'd", "we'd");
	private static final Set<String> RESET_AFTER_COMMA = Set.of("and", "then");
	private static final Set<String> OWN_EMPHASIS = Set.of("myself", "personally");

	private SkillAttribution() {
	}

	/**
	 * {@code lines} with every claimed narrative mention that this check
	 * credits to someone else re-classified as {@link Claim#THIRD_PARTY};
	 * other lines (and null headings) unchanged.
	 */
	static List<Line> reattribute(List<Line> lines) {
		List<Line> result = new ArrayList<>(lines.size());
		for (Line line : lines) {
			if (line == null || line.listLine() || line.mentions().stream().noneMatch(m -> m.claim() == Claim.CLAIMED)) {
				result.add(line);
				continue;
			}
			String text = SkillMentionFinder.normalise(line.text());
			List<Mention> mentions = new ArrayList<>(line.mentions().size());
			boolean changed = false;
			for (Mention mention : line.mentions()) {
				if (mention.claim() == Claim.CLAIMED && creditsSomeoneElse(text, line.mentions(), mention)) {
					mentions.add(new Mention(mention.skill(), mention.start(), mention.end(), Claim.THIRD_PARTY));
					changed = true;
				} else {
					mentions.add(mention);
				}
			}
			result.add(changed ? new Line(line.text(), false, List.copyOf(mentions)) : line);
		}
		return Collections.unmodifiableList(result);
	}

	/**
	 * @param line     the NFKC-normalised line the mentions' offsets refer to
	 * @param mentions every mention in the line (their names are blanked out,
	 *                 so a skill's own words are never read as cues)
	 */
	static boolean creditsSomeoneElse(String line, List<Mention> mentions, Mention mention) {
		char[] chars = line.toCharArray();
		for (Mention m : mentions) {
			Arrays.fill(chars, m.start(), Math.min(m.end(), chars.length), ' ');
		}
		String blanked = new String(chars);
		int clauseStart = 0;
		int clauseEnd = blanked.length();
		Matcher breaks = CLAUSE_BREAK.matcher(blanked);
		while (breaks.find()) {
			if (breaks.end() <= mention.start()) {
				clauseStart = breaks.end();
			} else if (breaks.start() >= mention.end()) {
				clauseEnd = breaks.start();
				break;
			}
		}
		List<String> before = tokens(blanked.substring(clauseStart, mention.start()));
		List<String> after = tokens(blanked.substring(mention.end(), clauseEnd));
		if (after.stream().anyMatch(OWN_EMPHASIS::contains)) {
			return false;
		}
		int lastEvent = lastOtherPartyEvent(before);
		if (lastEvent >= 0) {
			for (int i = lastEvent + 1; i < before.size(); i++) {
				if (FIRST_PERSON.contains(before.get(i)) || OWN_EMPHASIS.contains(before.get(i))
						|| (before.get(i).equals(",") && i + 1 < before.size()
								&& RESET_AFTER_COMMA.contains(before.get(i + 1)))) {
					return false;
				}
			}
			return true;
		}
		return passiveByOtherParty(after);
	}

	/** Index of the last token that hands the work to another party, or -1. */
	private static int lastOtherPartyEvent(List<String> words) {
		int last = -1;
		for (int i = 0; i < words.size(); i++) {
			String word = words.get(i);
			if (HANDED_OVER.contains(word)) {
				last = i;
				continue;
			}
			boolean pronoun = PRONOUNS.contains(word);
			if (!pronoun && !(PARTIES.contains(word) && !includesCandidate(words, i))) {
				continue;
			}
			// Subject: "contractors migrated", "the vendor had already built".
			int verb = skip(words, i + 1, AUXILIARIES, 2);
			if (verb < words.size() && (pronoun ? PRONOUN_VERBS : WORK_VERBS).contains(words.get(verb))) {
				last = verb;
				continue;
			}
			if (pronoun) {
				continue;
			}
			// Relative clause: "interns who wrote", "developers, who fixed", "a partner whose platform runs".
			int relative = i + 1 < words.size() && words.get(i + 1).equals(",") ? i + 2 : i + 1;
			if (relative < words.size() && RELATIVES.contains(words.get(relative))) {
				int from = relative + 1;
				if (words.get(relative).equals("whose")) {
					from = Math.min(words.size(), from + 1);
				}
				int v = skip(words, from, AUXILIARIES, 2);
				if (v < words.size() && WORK_VERBS.contains(words.get(v))) {
					last = v;
				}
			}
		}
		return last;
	}

	/** "our team" and "we, the team" include the candidate; "my team", "our contractors" do not. */
	private static boolean includesCandidate(List<String> words, int party) {
		if (!OWN_GROUPS.contains(words.get(party))) {
			return false;
		}
		for (int i = Math.max(0, party - 3); i < party; i++) {
			if (INCLUSIVE.contains(words.get(i))) {
				return true;
			}
		}
		return false;
	}

	/** "operated by the search team"; not "used by 30 teams" or "built by me". */
	private static boolean passiveByOtherParty(List<String> after) {
		for (int i = 0; i < Math.min(after.size(), 6); i++) {
			if (!PASSIVE_WORK.contains(after.get(i))) {
				continue;
			}
			int by = i + 1 < after.size() && after.get(i + 1).equals("up") ? i + 2 : i + 1;
			if (by < after.size() && after.get(by).equals("by")
					&& (by + 1 >= after.size() || !SELF.contains(after.get(by + 1)))) {
				return true;
			}
		}
		return false;
	}

	private static int skip(List<String> words, int from, Set<String> skippable, int max) {
		int i = from;
		while (i < words.size() && i - from < max && skippable.contains(words.get(i))) {
			i++;
		}
		return i;
	}

	private static List<String> tokens(String text) {
		List<String> tokens = new ArrayList<>();
		Matcher matcher = TOKEN.matcher(text);
		while (matcher.find()) {
			String token = matcher.group().toLowerCase(Locale.ROOT).replace('\u2019', '\'');
			if (token.endsWith("'s")) {
				token = token.substring(0, token.length() - 2);
			} else if (token.endsWith("s'")) {
				token = token.substring(0, token.length() - 1);
			}
			tokens.add(token);
		}
		return tokens;
	}

}
