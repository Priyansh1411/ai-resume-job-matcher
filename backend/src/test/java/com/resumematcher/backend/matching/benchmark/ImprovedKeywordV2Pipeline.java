package com.resumematcher.backend.matching.benchmark;

import java.util.LinkedHashSet;
import java.util.Set;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.matching.EvidenceResumeJobMatcher;
import com.resumematcher.backend.matching.JobDescriptionSkills;
import com.resumematcher.backend.matching.JobRequirementExtractor;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillMentionFinder;

/** The production evidence-based (v2) keyword pipeline, with its two tunable parameters exposed. */
final class ImprovedKeywordV2Pipeline implements BenchmarkPipeline {

	private final SkillMentionFinder finder;
	private final ResumeSkillAnalyzer analyzer;
	private final JobRequirementExtractor extractor;
	private final EvidenceResumeJobMatcher matcher;

	ImprovedKeywordV2Pipeline(double listedOnlyCredit, boolean preHeadingAsRequired) {
		this.finder = new SkillMentionFinder(new SkillDictionary());
		this.analyzer = new ResumeSkillAnalyzer(finder, new PersonalDataMinimizer());
		this.extractor = new JobRequirementExtractor(finder, preHeadingAsRequired);
		this.matcher = new EvidenceResumeJobMatcher(extractor, analyzer, listedOnlyCredit);
	}

	@Override
	public Set<String> vocabulary() {
		return finder.vocabulary();
	}

	@Override
	public Set<String> resumeSkills(String resumeText) {
		return analyzer.analyze(resumeText).claimedSkills();
	}

	@Override
	public JobSkills jobSkills(String jobDescriptionText) {
		JobDescriptionSkills skills = extractor.extract(jobDescriptionText);
		return new JobSkills(skills.requiredSkills(), skills.preferredSkills());
	}

	@Override
	public int score(Job job, Resume resume) {
		return matcher.match(Set.of(), resume.text(), job.text()).matchScorePercentage();
	}

	@Override
	public int labelledScore(Job job, Resume resume) {
		return LegacyKeywordV1Pipeline.formula(
				new JobSkills(new LinkedHashSet<>(job.required()), new LinkedHashSet<>(job.preferred())),
				new LinkedHashSet<>(resume.skills()));
	}

}
