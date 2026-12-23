package com.resumematcher.backend.matching;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.entity.ResumeSkill;
import com.resumematcher.backend.observability.ResumeProcessingMetrics;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSkillRepository;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import org.springframework.stereotype.Service;

@Service
public class ResumeJobMatchService {

	private final ResumeRepository resumeRepository;
	private final ResumeSkillRepository resumeSkillRepository;
	private final ResumeJobMatcher resumeJobMatcher;
	private final CurrentUserProvider currentUserProvider;
	private final ResumeProcessingMetrics resumeProcessingMetrics;

	public ResumeJobMatchService(ResumeRepository resumeRepository, ResumeSkillRepository resumeSkillRepository,
			ResumeJobMatcher resumeJobMatcher, CurrentUserProvider currentUserProvider,
			ResumeProcessingMetrics resumeProcessingMetrics) {
		this.resumeRepository = resumeRepository;
		this.resumeSkillRepository = resumeSkillRepository;
		this.resumeJobMatcher = resumeJobMatcher;
		this.currentUserProvider = currentUserProvider;
		this.resumeProcessingMetrics = resumeProcessingMetrics;
	}

	/** Keyword matching only: nothing is sent to an external AI provider. */
	public MatchResult matchResumeToJobDescription(String resumeId, String jobDescriptionText) {
		return matchResumeToJobDescription(resumeId, jobDescriptionText, false);
	}

	/**
	 * @param useExternalAi the user opted in to semantic matching for this
	 *                      request; it only takes effect if the server has it enabled
	 */
	public MatchResult matchResumeToJobDescription(String resumeId, String jobDescriptionText, boolean useExternalAi) {
		Instant start = Instant.now();
		try {
			// Ownership before processing-status: a caller who doesn't own this resume
			// shouldn't be able to learn anything about it - its state, or even that
			// it exists, so someone else's resume is reported exactly like a missing
			// one (404, same message). Unreachable without an authenticated user
			// (SecurityConfiguration), hence the plain 403 for that case.
			String currentUserId = currentUserProvider.getCurrentUserId()
					.orElseThrow(() -> new ResumeAccessDeniedException("Not authorized to access this resume"));
			Resume resume = resumeRepository.findByIdAndOwnerId(resumeId, currentUserId)
					.orElseThrow(() -> new ResumeNotFoundException("No resume found with id: " + resumeId));

			if (resume.getProcessingStatus() != ProcessingStatus.COMPLETED) {
				throw new ResumeNotReadyException("Resume has not finished processing yet");
			}

			List<ResumeSkill> resumeSkills = resumeSkillRepository.findByResumeId(resumeId);
			Set<String> resumeSkillNames = resumeSkills.stream()
					.map(ResumeSkill::getSkillName)
					.collect(Collectors.toSet());

			return resumeJobMatcher.match(resumeSkillNames, resume.getExtractedText(), jobDescriptionText,
					useExternalAi);
		} finally {
			resumeProcessingMetrics.recordMatchingDuration(Duration.between(start, Instant.now()));
		}
	}

}
