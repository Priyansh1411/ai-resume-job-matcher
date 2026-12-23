package com.resumematcher.backend.matching;

import java.util.Set;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The keyword matcher selected by {@code matching.keyword.version}: {@code v2}
 * (evidence-based, the default since it was validated on the benchmark's
 * held-out split and challenge set; see docs/matching-benchmark.md) or
 * {@code v1} (the original matcher, kept selectable and reproducible).
 */
@Component
public class ConfiguredKeywordMatcher implements ResumeJobMatcher {

	public static final String DEFAULT_VERSION = "v2";

	private final String version;
	private final ResumeJobMatcher delegate;

	public ConfiguredKeywordMatcher(@Value("${matching.keyword.version:" + DEFAULT_VERSION + "}") String version,
			KeywordResumeJobMatcher v1, EvidenceResumeJobMatcher v2) {
		this.version = version == null ? "" : version.strip();
		this.delegate = switch (this.version) {
			case "v1" -> v1;
			case "v2" -> v2;
			default -> throw new IllegalStateException("matching.keyword.version must be v1 or v2");
		};
	}

	public String version() {
		return version;
	}

	@Override
	public MatchResult match(Set<String> resumeSkills, String resumeText, String jobDescriptionText) {
		return delegate.match(resumeSkills, resumeText, jobDescriptionText);
	}

}
