package com.resumematcher.backend.analysis;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.EvidenceResumeJobMatcher;
import com.resumematcher.backend.matching.JobDescriptionRequirementParser;
import com.resumematcher.backend.matching.JobRequirementExtractor;
import com.resumematcher.backend.matching.KeywordResumeJobMatcher;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;
import com.resumematcher.backend.profile.SkillMentionFinder;

/** Production rule objects wired by hand, for analysis tests without Spring. */
public final class AnalysisTestSupport {

	private static final SkillDictionary DICTIONARY = new SkillDictionary();
	private static final SkillMentionFinder FINDER = new SkillMentionFinder(DICTIONARY);

	private AnalysisTestSupport() {
	}

	public static SkillMentionFinder finder() {
		return FINDER;
	}

	public static ConfiguredKeywordMatcher keywordMatcher(String version) {
		return new ConfiguredKeywordMatcher(version,
				new KeywordResumeJobMatcher(new JobDescriptionRequirementParser(new SkillKeywordMatcher(DICTIONARY))),
				new EvidenceResumeJobMatcher(new JobRequirementExtractor(FINDER, true),
						new ResumeSkillAnalyzer(FINDER, new PersonalDataMinimizer()),
						EvidenceResumeJobMatcher.DEFAULT_LISTED_ONLY_CREDIT));
	}

	public static GroundedAnalysisGenerator generator(OpenAiChatClient chatClient, String responseFormat) {
		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		return new GroundedAnalysisGenerator(chatClient, minimizer, new ResumeSkillAnalyzer(FINDER, minimizer), FINDER,
				responseFormat);
	}

}
