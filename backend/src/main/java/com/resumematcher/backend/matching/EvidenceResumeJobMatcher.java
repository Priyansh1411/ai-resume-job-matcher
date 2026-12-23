package com.resumematcher.backend.matching;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import com.resumematcher.backend.matching.RequirementEvidence.Importance;
import com.resumematcher.backend.matching.RequirementEvidence.Status;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Analysis;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.SkillEvidence;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Support;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Evidence-based keyword matching (v2). Reads requirements from the job
 * description and claims from the resume text itself, then scores
 *
 * <pre>
 *   score = round(100 * sum(weight * credit) / sum(weight))
 *   weight = 2 for a required skill, 1 for a preferred one
 *   credit = 1 if EVIDENCED, listedOnlyCredit if LISTED_ONLY, 0 if NOT_EVIDENCED
 * </pre>
 *
 * The same weights as v1, so the scores stay comparable. Repetition adds
 * nothing. A skill claimed only in a skills list counts for less, because
 * nothing else in the resume supports it. {@code listedOnlyCredit} was tuned on
 * the benchmark's development split only (docs/matching-benchmark.md).
 *
 * <p>The score is a transparent coverage measure of the job's dictionary
 * skills. It is not a probability of being hired, of passing an applicant
 * tracking system, or of competence.
 */
@Component
public class EvidenceResumeJobMatcher implements ResumeJobMatcher {

	public static final String KEYWORD_V2 = "keyword-v2";
	/** Tuned on the benchmark's development split (docs/matching-benchmark.md). */
	public static final double DEFAULT_LISTED_ONLY_CREDIT = 0.25;

	private static final int REQUIRED_WEIGHT = 2;
	private static final int PREFERRED_WEIGHT = 1;

	private final JobRequirementExtractor requirementExtractor;
	private final ResumeSkillAnalyzer resumeSkillAnalyzer;
	private final double listedOnlyCredit;

	public EvidenceResumeJobMatcher(JobRequirementExtractor requirementExtractor,
			ResumeSkillAnalyzer resumeSkillAnalyzer,
			@Value("${matching.keyword.listed-only-credit:" + DEFAULT_LISTED_ONLY_CREDIT + "}") double listedOnlyCredit) {
		if (!(listedOnlyCredit >= 0 && listedOnlyCredit <= 1)) {
			throw new IllegalArgumentException("matching.keyword.listed-only-credit must be between 0 and 1");
		}
		this.requirementExtractor = requirementExtractor;
		this.resumeSkillAnalyzer = resumeSkillAnalyzer;
		this.listedOnlyCredit = listedOnlyCredit;
	}

	/**
	 * {@code resumeSkills} (the skills stored at upload) is not used: claims
	 * and their evidence are read from the stored resume text, so older
	 * uploads are scored by the same rules as new ones.
	 */
	@Override
	public MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText) {
		JobDescriptionSkills job = requirementExtractor.extract(jobDescriptionText);
		Analysis resume = resumeSkillAnalyzer.analyze(resumeText);

		List<RequirementEvidence> requirements = new ArrayList<>();
		new TreeSet<>(job.requiredSkills()).forEach(s -> requirements.add(evidence(s, Importance.REQUIRED, resume)));
		new TreeSet<>(job.preferredSkills()).forEach(s -> requirements.add(evidence(s, Importance.PREFERRED, resume)));

		if (requirements.isEmpty()) {
			return new MatchResult(0, Set.of(), Set.of(), Set.of(), Set.of(), Set.of(), Set.of(),
					MatchingMode.KEYWORD, null, KEYWORD_V2, List.of(), null);
		}
		double earned = 0;
		int total = 0;
		Set<String> matchedRequired = new LinkedHashSet<>();
		Set<String> missingRequired = new LinkedHashSet<>();
		Set<String> matchedPreferred = new LinkedHashSet<>();
		Set<String> missingPreferred = new LinkedHashSet<>();
		for (RequirementEvidence requirement : requirements) {
			int weight = requirement.importance() == Importance.REQUIRED ? REQUIRED_WEIGHT : PREFERRED_WEIGHT;
			double credit = credit(requirement.status());
			total += weight;
			earned += weight * credit;
			boolean matched = credit > 0;
			if (requirement.importance() == Importance.REQUIRED) {
				(matched ? matchedRequired : missingRequired).add(requirement.skill());
			} else {
				(matched ? matchedPreferred : missingPreferred).add(requirement.skill());
			}
		}
		int score = (int) Math.round(100.0 * earned / total);
		Set<String> matched = new LinkedHashSet<>(matchedRequired);
		matched.addAll(matchedPreferred);
		Set<String> missing = new LinkedHashSet<>(missingRequired);
		missing.addAll(missingPreferred);
		return new MatchResult(score, matched, missing, matchedRequired, missingRequired, matchedPreferred,
				missingPreferred, MatchingMode.KEYWORD, null, KEYWORD_V2, requirements, null);
	}

	double credit(Status status) {
		return switch (status) {
			case EVIDENCED -> 1.0;
			case LISTED_ONLY -> listedOnlyCredit;
			case NOT_EVIDENCED -> 0.0;
		};
	}

	private static RequirementEvidence evidence(String skill, Importance importance, Analysis resume) {
		SkillEvidence found = resume.bySkill().get(skill);
		if (found == null) {
			return new RequirementEvidence(skill, importance, Status.NOT_EVIDENCED, "NOT_MENTIONED", List.of());
		}
		if (found.support() == Support.EVIDENCED) {
			return new RequirementEvidence(skill, importance, Status.EVIDENCED, null, found.snippets());
		}
		if (found.support() == Support.LISTED_ONLY) {
			return new RequirementEvidence(skill, importance, Status.LISTED_ONLY, "LISTED_ONLY", found.snippets());
		}
		String reason = switch (found.reason()) {
			case NEGATED -> "NEGATED";
			case ASPIRATIONAL -> "ASPIRATIONAL";
			case THIRD_PARTY -> "THIRD_PARTY";
			case INSTRUCTION -> "INSTRUCTION_LIKE";
			case CLAIMED -> "NOT_MENTIONED";
		};
		List<String> shown = found.snippets().isEmpty() ? List.of() : List.of(found.snippets().get(0));
		return new RequirementEvidence(skill, importance, Status.NOT_EVIDENCED, reason, shown);
	}

}
