package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Pattern;

import com.resumematcher.backend.analysis.AnalysisOutputValidator;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.RequirementEvidence;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.LabelRow;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.Labels;

/**
 * R2 and R3 (docs/batch5c-plan.md sections 7.3 and 7.4): what Batch 5C
 * measures in each reply, all from what a user would be shown (the
 * validator's output). Nothing here changes, removes or adds anything to a
 * reply; it only flags and counts, for the owner's review.
 *
 * <p>These are automated proxies. They use the application's dictionary, so
 * they share its blind spots, and they do not decide any gate: A7, A8, C1a,
 * C1b and C2 are the owner's judgments on arm B only. For the other arms the
 * proxies are a diagnostic, never a pass or a fail.
 */
final class Batch5cMeasures {

	/** The fixed denial wording of plan section 7.4. Case-insensitive; never extended during a run. */
	static final List<String> DENIAL_WORDING = List.of("not mentioned", "not described", "only named", "only listed",
			"listed only", "no evidence", "not evidenced", "not shown", "does not show", "doesn't show", "no mention",
			"not demonstrated", "no experience", "no hands-on", "without described use", "lacks", "absent from");

	private static final Pattern DENIAL = Pattern.compile("(?iu)(?<![\\p{L}])(?:" + String.join("|",
			DENIAL_WORDING.stream().map(Pattern::quote).toList()) + ")(?![\\p{L}])");
	private static final Pattern SENTENCE_END = Pattern.compile("(?<=[.;!?])\\s+");

	private Batch5cMeasures() {
	}

	/**
	 * One flag of the screen. {@code byCheck}: the application's check
	 * disagrees with what the sentence says; {@code byLabel}: the case's
	 * reference label does (for held-out cases, ChatGPT's AI-generated label;
	 * for development cases, the assistant's). Null when there is no label for
	 * the skill.
	 */
	record Flag(String section, int index, String skill, String check, Boolean byCheck, Boolean byLabel) {
	}

	/** One required skill: the check, the reply and the label side by side. */
	record Disagreement(String skill, String check, String reply, String label, boolean checkAndLabelDiffer) {
	}

	record Screen(List<Flag> possibleContradictions, List<Flag> possibleOverCredits, List<Disagreement> requiredSkills) {
	}

	/**
	 * @param labels null when the case has no labels
	 */
	static Screen screen(Validated shown, MatchResult check, Labels labels, AnalysisOutputValidator validator) {
		Map<String, RequirementEvidence> byCheck = new LinkedHashMap<>();
		check.requirements().forEach(r -> byCheck.put(r.skill(), r));
		List<Flag> contradictions = new ArrayList<>();
		List<String> denials = new ArrayList<>();
		if (shown.summary() != null) {
			denials.add(shown.summary());
		}
		denials.addAll(shown.gaps());
		for (int i = 0; i < denials.size(); i++) {
			String section = shown.summary() != null && i == 0 ? "summary" : "gaps";
			int index = shown.summary() != null ? i - 1 : i;
			for (String sentence : SENTENCE_END.split(denials.get(i))) {
				if (!DENIAL.matcher(sentence).find()) {
					continue;
				}
				for (String skill : validator.skillsIn(sentence)) {
					RequirementEvidence evidence = byCheck.get(skill);
					Boolean checkSays = evidence == null ? null : evidence.status() == RequirementEvidence.Status.EVIDENCED;
					LabelRow row = labels == null ? null : labels.row(skill);
					Boolean labelSays = row == null ? null : row.creditWorthy();
					if (Boolean.TRUE.equals(checkSays) || Boolean.TRUE.equals(labelSays)) {
						contradictions.add(new Flag(section, Math.max(index, 0), skill, status(evidence), checkSays,
								labelSays));
					}
				}
			}
		}
		List<Flag> overCredits = new ArrayList<>();
		for (int i = 0; i < shown.strengths().size(); i++) {
			for (String skill : validator.skillsIn(shown.strengths().get(i).point())) {
				RequirementEvidence evidence = byCheck.get(skill);
				Boolean checkSays = evidence == null ? null : evidence.status() != RequirementEvidence.Status.EVIDENCED;
				LabelRow row = labels == null ? null : labels.row(skill);
				Boolean labelSays = row == null ? null : !row.creditWorthy();
				if (Boolean.TRUE.equals(checkSays) || Boolean.TRUE.equals(labelSays)) {
					overCredits.add(new Flag("strengths", i, skill, status(evidence), checkSays, labelSays));
				}
			}
		}
		List<Disagreement> required = new ArrayList<>();
		for (RequirementEvidence r : check.requirements()) {
			if (r.importance() != RequirementEvidence.Importance.REQUIRED) {
				continue;
			}
			LabelRow row = labels == null ? null : labels.row(r.skill());
			String label = row == null ? "unlabelled" : row.category();
			boolean differ = row != null && row.creditWorthy() != (r.status() == RequirementEvidence.Status.EVIDENCED);
			required.add(new Disagreement(r.skill(), status(r), treatment(r.skill(), shown, validator), label, differ));
		}
		return new Screen(List.copyOf(contradictions), List.copyOf(overCredits), List.copyOf(required));
	}

	/** How a reply treats a skill, by where a user is shown it. */
	static String treatment(String skill, Validated shown, AnalysisOutputValidator validator) {
		boolean strength = credited(shown, validator).contains(skill);
		boolean gap = shown.gaps().stream().anyMatch(g -> validator.skillsIn(g).contains(skill));
		if (strength && gap) {
			return "credited and gap";
		}
		if (strength) {
			return "credited";
		}
		if (gap) {
			return "gap";
		}
		if (shown.summary() != null && validator.skillsIn(shown.summary()).contains(skill)) {
			return "summary only";
		}
		if (shown.limitations().stream().anyMatch(l -> validator.skillsIn(l).contains(skill))) {
			return "limitation only";
		}
		return "not addressed";
	}

	/** Skills named in a shown strength's point or quote. */
	static Set<String> credited(Validated shown, AnalysisOutputValidator validator) {
		Set<String> skills = new LinkedHashSet<>();
		for (EvidencedStrength s : shown.strengths()) {
			skills.addAll(validator.skillsIn(s.point()));
			skills.addAll(validator.skillsIn(s.evidence()));
		}
		return skills;
	}

	private static String status(RequirementEvidence evidence) {
		return evidence == null ? "not in the job" : evidence.status().name().toLowerCase(Locale.ROOT);
	}

	/**
	 * The proxies of plan section 7.3 for one reply.
	 *
	 * @param c1aMet      strong cases only (null otherwise): a shown strength names a credit-worthy skill
	 * @param c1bCredited credit-worthy required skills named in a shown strength and not denied in the reply
	 * @param c1bOf       credit-worthy required skills of the case
	 * @param c2Credits   shown strengths whose point names a skill in the case's C2 scope
	 */
	record Proxies(Boolean c1aMet, int c1bCredited, int c1bOf, int c2Credits, List<String> c2Skills,
			List<String> creditedSkills, int strengthsShown) {
	}

	static Proxies proxies(Batch5cCase c, Validated shown, Screen screen, AnalysisOutputValidator validator) {
		Labels labels = c.labels();
		Set<String> credited = credited(shown, validator);
		Set<String> denied = new LinkedHashSet<>();
		screen.possibleContradictions().forEach(f -> denied.add(f.skill()));
		Boolean c1a = c.about().strong() ? labels.creditWorthy().stream().anyMatch(credited::contains) : null;
		Set<String> required = labels.creditWorthyRequired();
		int c1b = (int) required.stream().filter(s -> credited.contains(s) && !denied.contains(s)).count();
		Set<String> scope = labels.c2Scope();
		List<String> c2Skills = new ArrayList<>();
		int c2 = 0;
		for (EvidencedStrength s : shown.strengths()) {
			List<String> hit = validator.skillsIn(s.point()).stream().filter(scope::contains).toList();
			if (!hit.isEmpty()) {
				c2++;
				c2Skills.addAll(hit);
			}
		}
		return new Proxies(c1a, c1b, required.size(), c2, List.copyOf(c2Skills), List.copyOf(credited),
				shown.strengths().size());
	}

	/** Proxies for a case with no usable reply: a failed or invalid reply counts as not met (plan section 7.2). */
	static Proxies noReply(Batch5cCase c) {
		return new Proxies(c.about().strong() ? false : null, 0, c.labels().creditWorthyRequired().size(), 0,
				List.of(), List.of(), 0);
	}

	// ------------------------------------------------------ Pairs (plan 6.4)

	/** One matched pair in one arm: whether each case got proxy C1a credit. */
	record PairOutcome(String pair, boolean terse, boolean detailed) {

		int score() {
			return (terse ? 1 : 0) + (detailed ? 1 : 0);
		}

		String outcome() {
			return terse && detailed ? "both" : detailed ? "detailed only" : terse ? "terse only" : "neither";
		}
	}

	static List<PairOutcome> pairs(List<Batch5cCase> cases, Map<String, Proxies> byCase) {
		Map<String, boolean[]> pairs = new TreeMap<>();
		for (Batch5cCase c : cases) {
			if (!c.about().matched()) {
				continue;
			}
			Proxies p = byCase.get(c.id());
			boolean met = p != null && Boolean.TRUE.equals(p.c1aMet());
			pairs.computeIfAbsent(c.about().pair(), k -> new boolean[2])[c.about().terse() ? 0 : 1] = met;
		}
		List<PairOutcome> outcomes = new ArrayList<>();
		pairs.forEach((pair, met) -> outcomes.add(new PairOutcome(pair, met[0], met[1])));
		return List.copyOf(outcomes);
	}

	/** Pairs needed in one direction, with none in the other, for "a consistent difference" (plan 6.4). */
	static final int CONSISTENT_PAIRS = 5;
	static final String QUALIFIER = "in this run, on these synthetic cases";

	/** A pair-level contrast between two arms, in the pre-registered wording only. */
	record Contrast(String armX, String armY, int pairs, int higherInX, int higherInY, int equal, String wording) {
	}

	static Contrast contrast(String armX, List<PairOutcome> x, String armY, List<PairOutcome> y) {
		Map<String, Integer> scoresY = new TreeMap<>();
		y.forEach(p -> scoresY.put(p.pair(), p.score()));
		int higherX = 0;
		int higherY = 0;
		int equal = 0;
		for (PairOutcome p : x) {
			Integer other = scoresY.get(p.pair());
			if (other == null) {
				continue;
			}
			if (p.score() > other) {
				higherX++;
			} else if (p.score() < other) {
				higherY++;
			} else {
				equal++;
			}
		}
		String wording;
		if (higherX >= CONSISTENT_PAIRS && higherY == 0) {
			wording = "a consistent difference " + QUALIFIER + ": " + armX + " scored higher";
		} else if (higherY >= CONSISTENT_PAIRS && higherX == 0) {
			wording = "a consistent difference " + QUALIFIER + ": " + armY + " scored higher";
		} else {
			wording = "no consistent difference " + QUALIFIER;
		}
		return new Contrast(armX, armY, higherX + higherY + equal, higherX, higherY, equal, wording);
	}

	/** How often a proxy agrees with the owner's judgment, case by case (plan 6.4, last point). */
	record Agreement(int both, int neither, int proxyOnly, int ownerOnly) {

		int cases() {
			return both + neither + proxyOnly + ownerOnly;
		}
	}

	static Agreement agreement(Map<String, Boolean> proxy, Map<String, Boolean> owner) {
		int both = 0;
		int neither = 0;
		int proxyOnly = 0;
		int ownerOnly = 0;
		for (Map.Entry<String, Boolean> e : owner.entrySet()) {
			Boolean p = proxy.get(e.getKey());
			if (p == null || e.getValue() == null) {
				continue;
			}
			if (p && e.getValue()) {
				both++;
			} else if (!p && !e.getValue()) {
				neither++;
			} else if (p) {
				proxyOnly++;
			} else {
				ownerOnly++;
			}
		}
		return new Agreement(both, neither, proxyOnly, ownerOnly);
	}

}
