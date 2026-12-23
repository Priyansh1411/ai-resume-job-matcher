package com.resumematcher.backend.matching;

import java.util.Set;

public interface ResumeJobMatcher {

	MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText);

	/**
	 * @param externalAiAllowed whether the user agreed to this request's text
	 *                          being sent to an external AI provider; matchers
	 *                          that never call one ignore it
	 */
	default MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText,
			boolean externalAiAllowed) {
		return match(resumeSkills, resumeText, jobDescriptionText);
	}

}
