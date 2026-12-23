package com.resumematcher.backend.library;

import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;

import com.resumematcher.backend.dto.ResumeListItemResponse;
import com.resumematcher.backend.dto.ResumeListResponse;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSummary;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Lets a user see and delete their own resumes - and only their own: every
 * query is scoped to the current user, so another user's resume is listed
 * never and deleted never, and trying to delete one is answered exactly like a
 * missing id (404).
 */
@Service
public class ResumeLibraryService {

	/** Listing is capped; the response says how many there are in all. */
	public static final int MAX_LISTED_RESUMES = 100;

	private static final Logger log = LoggerFactory.getLogger(ResumeLibraryService.class);

	private final ResumeRepository resumeRepository;
	private final CurrentUserProvider currentUserProvider;

	public ResumeLibraryService(ResumeRepository resumeRepository, CurrentUserProvider currentUserProvider) {
		this.resumeRepository = resumeRepository;
		this.currentUserProvider = currentUserProvider;
	}

	@Transactional(readOnly = true)
	public ResumeListResponse listOwnResumes() {
		String ownerId = currentUserId();
		List<ResumeListItemResponse> resumes = resumeRepository
				.findSummariesByOwnerId(ownerId, Limit.of(MAX_LISTED_RESUMES)).stream()
				.map(ResumeLibraryService::toListItem)
				.toList();
		return new ResumeListResponse(resumes, resumeRepository.countByOwnerId(ownerId), MAX_LISTED_RESUMES);
	}

	/**
	 * Deletes the resume - its extracted text, profile (name, email, phone) and
	 * skills - in one transaction. Nothing else holds resume data: the uploaded
	 * file itself is never stored, and match results, embeddings and AI
	 * analyses are computed per request and never persisted.
	 */
	@Transactional
	public void deleteOwnResume(String resumeId) {
		String ownerId = currentUserId();
		if (resumeRepository.deleteByIdAndOwnerId(resumeId, ownerId) == 0) {
			throw new ResumeNotFoundException("No resume found with id: " + resumeId);
		}
		log.info("Resume {} deleted by its owner", resumeId);
	}

	private String currentUserId() {
		// Only reachable if the security configuration let an unauthenticated
		// request through; refused like every other resume endpoint does.
		return currentUserProvider.getCurrentUserId()
				.orElseThrow(() -> new ResumeAccessDeniedException("Not authorized to access this resume"));
	}

	private static ResumeListItemResponse toListItem(ResumeSummary summary) {
		return new ResumeListItemResponse(
				summary.id(),
				summary.originalFilename(),
				summary.contentType(),
				summary.fileSizeBytes(),
				summary.processingStatus(),
				toUtcInstant(summary.createdAt()));
	}

	// created_at comes back as the database session's wall-clock time, which the
	// datasource declares to be UTC (serverTimezone=UTC in
	// spring.datasource.url) - not the JVM's zone. Verified with the JVM in
	// UTC+05:30 against a UTC MySQL (ResumeLibraryIntegrationTest).
	private static String toUtcInstant(LocalDateTime createdAt) {
		return createdAt == null ? null : createdAt.toInstant(ZoneOffset.UTC).toString();
	}

}
