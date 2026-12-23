package com.resumematcher.backend.analysis;

import java.util.Set;
import java.util.stream.Collectors;

import com.resumematcher.backend.dto.ResumeAnalysisResponse;
import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.entity.ResumeSkill;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.matching.ResumeNotReadyException;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSkillRepository;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

@Service
public class ResumeAnalysisService {

	private final boolean analysisEnabled;
	private final ResumeRepository resumeRepository;
	private final ResumeSkillRepository resumeSkillRepository;
	private final ConfiguredKeywordMatcher keywordMatcher;
	private final GroundedAnalysisGenerator generator;
	private final CurrentUserProvider currentUserProvider;

	public ResumeAnalysisService(
			@Value("${analysis.enabled:false}") boolean analysisEnabled,
			ResumeRepository resumeRepository,
			ResumeSkillRepository resumeSkillRepository,
			ConfiguredKeywordMatcher keywordMatcher,
			GroundedAnalysisGenerator generator,
			CurrentUserProvider currentUserProvider) {
		this.analysisEnabled = analysisEnabled;
		this.resumeRepository = resumeRepository;
		this.resumeSkillRepository = resumeSkillRepository;
		this.keywordMatcher = keywordMatcher;
		this.generator = generator;
		this.currentUserProvider = currentUserProvider;
	}

	/**
	 * @param externalAiConsent the user agreed, for this request, to their
	 *                          resume text being sent to the external AI provider
	 */
	public ResumeAnalysisResponse analyze(String resumeId, String jobDescriptionText, boolean externalAiConsent) {
		if (!analysisEnabled) {
			throw new AnalysisDisabledException();
		}
		if (!externalAiConsent) {
			throw new ExternalAiConsentRequiredException();
		}

		// Ownership before processing-status, same reasoning as ResumeJobMatchService:
		// a non-owner learns nothing - another user's resume is reported exactly
		// like a missing one.
		String currentUserId = currentUserProvider.getCurrentUserId()
				.orElseThrow(() -> new ResumeAccessDeniedException("Not authorized to access this resume"));
		Resume resume = resumeRepository.findByIdAndOwnerId(resumeId, currentUserId)
				.orElseThrow(() -> new ResumeNotFoundException("No resume found with id: " + resumeId));

		if (resume.getProcessingStatus() != ProcessingStatus.COMPLETED) {
			throw new ResumeNotReadyException("Resume has not finished processing yet");
		}

		Set<String> resumeSkillNames = resumeSkillRepository.findByResumeId(resumeId).stream()
				.map(ResumeSkill::getSkillName)
				.collect(Collectors.toSet());

		// The same deterministic requirement check the match endpoint uses, so
		// the analysis and the score agree on what is evidenced.
		MatchResult requirementCheck =
				keywordMatcher.match(resumeSkillNames, resume.getExtractedText(), jobDescriptionText);
		return generator.generate(resume.getExtractedText(), jobDescriptionText, requirementCheck).response();
	}

}
