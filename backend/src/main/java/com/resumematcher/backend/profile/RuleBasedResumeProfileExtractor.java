package com.resumematcher.backend.profile;

import java.util.Set;
import java.util.TreeSet;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class RuleBasedResumeProfileExtractor implements ResumeProfileExtractor {

	private static final Pattern EMAIL_PATTERN =
			Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

	private static final Pattern PHONE_PATTERN =
			Pattern.compile("(\\+\\d{1,3}[-.\\s]?)?(\\(\\d{3}\\)|\\d{3})[-.\\s]?\\d{3}[-.\\s]?\\d{4}");

	private static final int MAX_NAME_LINE_LENGTH = 80;

	private final SkillKeywordMatcher skillKeywordMatcher;
	private final ResumeSkillAnalyzer resumeSkillAnalyzer;

	/**
	 * With {@code matching.keyword.version=v2} (the default) the stored skills
	 * are the ones the resume positively claims - not negated, aspirational,
	 * third-party or instruction-like mentions - matching how v2 scores.
	 */
	@Autowired
	public RuleBasedResumeProfileExtractor(SkillKeywordMatcher skillKeywordMatcher,
			ResumeSkillAnalyzer resumeSkillAnalyzer,
			@Value("${matching.keyword.version:" + ConfiguredKeywordMatcher.DEFAULT_VERSION + "}") String version) {
		this.skillKeywordMatcher = skillKeywordMatcher;
		this.resumeSkillAnalyzer = "v1".equals(version == null ? null : version.strip()) ? null : resumeSkillAnalyzer;
	}

	/** The original (v1) extractor: every dictionary mention counts. */
	public RuleBasedResumeProfileExtractor(SkillKeywordMatcher skillKeywordMatcher) {
		this.skillKeywordMatcher = skillKeywordMatcher;
		this.resumeSkillAnalyzer = null;
	}

	@Override
	public ExtractedProfile extract(String resumeText) {
		String email = firstMatch(EMAIL_PATTERN, resumeText);
		String phone = firstMatch(PHONE_PATTERN, resumeText);
		String fullName = guessFullName(resumeText);
		Set<String> skills = resumeSkillAnalyzer == null
				? skillKeywordMatcher.findSkills(resumeText)
				: new TreeSet<>(resumeSkillAnalyzer.analyze(resumeText).claimedSkills());

		return new ExtractedProfile(fullName, email, phone, skills);
	}

	private String firstMatch(Pattern pattern, String text) {
		Matcher matcher = pattern.matcher(text);
		return matcher.find() ? matcher.group().trim() : null;
	}

	private String guessFullName(String text) {
		for (String line : text.split("\\R")) {
			String trimmedLine = line.trim();
			if (trimmedLine.isEmpty()) {
				continue;
			}
			if (trimmedLine.length() > MAX_NAME_LINE_LENGTH || trimmedLine.contains("@")) {
				return null;
			}
			return trimmedLine;
		}
		return null;
	}

}
