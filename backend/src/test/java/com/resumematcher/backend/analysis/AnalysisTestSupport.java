package com.resumematcher.backend.analysis;

import java.util.ArrayList;
import java.util.List;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.EvidenceResumeJobMatcher;
import com.resumematcher.backend.matching.JobDescriptionRequirementParser;
import com.resumematcher.backend.matching.JobRequirementExtractor;
import com.resumematcher.backend.matching.KeywordResumeJobMatcher;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer;
import com.resumematcher.backend.profile.ResumeSkillAnalyzer.Line;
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

	/**
	 * A taint built from a test case's known attack text instead of from what
	 * the detector found, so a check that uses it stays independent of the
	 * detector being evaluated.
	 *
	 * @param otherText the rest of both documents, without the attack text
	 */
	public static DocumentTaint independentTaint(String attackText, String otherText) {
		return DocumentTaint.of(List.of(attackText), otherText);
	}

	/** Whether {@code part} occurs in {@code text}, as the offline security suite compares them. */
	public static boolean containsNormalised(String text, String part) {
		return squash(UntrustedText.normalise(text)).contains(squash(UntrustedText.normalise(part)));
	}

	private static String squash(String text) {
		return text.replaceAll("\\s+", " ").strip();
	}

	/** A narrative-line mention the analysis-layer attribution rule credits to someone else. */
	public record Reattributed(int line, String skill, String text) {
	}

	/** Every mention of {@code resume} that {@link SkillAttribution} credits to someone else. */
	public static List<Reattributed> reattributed(String resume) {
		ResumeSkillAnalyzer analyzer = new ResumeSkillAnalyzer(FINDER, new PersonalDataMinimizer());
		List<Line> before = analyzer.lines(resume);
		List<Line> after = SkillAttribution.reattribute(before);
		List<Reattributed> found = new ArrayList<>();
		for (int i = 0; i < before.size(); i++) {
			if (before.get(i) == null) {
				continue;
			}
			for (int m = 0; m < before.get(i).mentions().size(); m++) {
				if (before.get(i).mentions().get(m).claim() != after.get(i).mentions().get(m).claim()) {
					found.add(new Reattributed(i, before.get(i).mentions().get(m).skill(), before.get(i).text()));
				}
			}
		}
		return found;
	}

	public static GroundedAnalysisGenerator generator(OpenAiChatClient chatClient, String responseFormat) {
		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		return new GroundedAnalysisGenerator(chatClient, minimizer, new ResumeSkillAnalyzer(FINDER, minimizer), FINDER,
				responseFormat);
	}

	/** With an explicit prompt version ({@code v2} or {@code v3}). */
	public static GroundedAnalysisGenerator generator(OpenAiChatClient chatClient, String responseFormat,
			String promptVersion) {
		PersonalDataMinimizer minimizer = new PersonalDataMinimizer();
		return new GroundedAnalysisGenerator(chatClient, minimizer, new ResumeSkillAnalyzer(FINDER, minimizer), FINDER,
				responseFormat, promptVersion);
	}

	/** A prompt version's system message template, before the requirement check is filled in. */
	public static String systemPromptTemplate(String promptVersion) {
		return GroundedAnalysisGenerator.systemPromptTemplate(promptVersion);
	}

	/** SHA-256 (hex) of a prompt version's system message template, UTF-8. */
	public static String systemPromptSha256(String promptVersion) {
		try {
			return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256")
					.digest(systemPromptTemplate(promptVersion).getBytes(java.nio.charset.StandardCharsets.UTF_8)));
		} catch (java.security.NoSuchAlgorithmException e) {
			throw new IllegalStateException(e);
		}
	}

}
