package com.resumematcher.backend.matching;

import java.util.Set;

/**
 * Used when the server has semantic matching enabled: the external provider
 * is only involved for requests where the user opted in; every other request
 * - including any caller that doesn't say - gets the keyword matcher, and no
 * text leaves the server.
 */
public class ConsentAwareResumeJobMatcher implements ResumeJobMatcher {

	private final ResumeJobMatcher semanticMatcher;
	private final ResumeJobMatcher keywordMatcher;

	public ConsentAwareResumeJobMatcher(ResumeJobMatcher semanticMatcher, ResumeJobMatcher keywordMatcher) {
		this.semanticMatcher = semanticMatcher;
		this.keywordMatcher = keywordMatcher;
	}

	@Override
	public MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText) {
		return keywordMatcher.match(resumeSkills, resumeText, jobDescriptionText);
	}

	@Override
	public MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText,
			boolean externalAiAllowed) {
		return externalAiAllowed
				? semanticMatcher.match(resumeSkills, resumeText, jobDescriptionText)
				: keywordMatcher.match(resumeSkills, resumeText, jobDescriptionText);
	}

}
