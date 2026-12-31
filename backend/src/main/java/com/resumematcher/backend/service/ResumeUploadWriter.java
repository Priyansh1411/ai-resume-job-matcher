package com.resumematcher.backend.service;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.profile.ResumeProfileExtractionService;
import com.resumematcher.backend.profile.ResumeProfileExtractionService.ProfileOutcome;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.security.AccountUnavailableException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Writes everything an upload stores - the resume, and for a readable one its
 * profile and skills - in one transaction, after all parsing is done. Either
 * all of it is stored or none of it: no half-processed or ownerless rows.
 *
 * <p>The owner's {@code users} row is share-locked first. If the account has
 * been deleted meanwhile, or has expired (public demo), nothing is written
 * and the request is answered 401
 * ({@link AccountUnavailableException}) - decided by that explicit check, not
 * by interpreting a foreign-key error. A deletion that starts while this
 * holds the lock waits for it, then deletes the new rows with the rest.
 */
@Component
public class ResumeUploadWriter {

	private final UserRepository userRepository;
	private final ResumeRepository resumeRepository;
	private final ResumeProfileExtractionService resumeProfileExtractionService;
	private final AccountExpiryPolicy accountExpiryPolicy;

	public ResumeUploadWriter(UserRepository userRepository, ResumeRepository resumeRepository,
			ResumeProfileExtractionService resumeProfileExtractionService, AccountExpiryPolicy accountExpiryPolicy) {
		this.userRepository = userRepository;
		this.resumeRepository = resumeRepository;
		this.resumeProfileExtractionService = resumeProfileExtractionService;
		this.accountExpiryPolicy = accountExpiryPolicy;
	}

	/**
	 * @param extractedText the document's text, or null if it couldn't be read
	 *                      (stored as FAILED, without a profile)
	 * @param profile       the profile computed from that text; ignored when
	 *                      there is none
	 */
	@Transactional
	public Resume store(String ownerId, String filename, String contentType, long sizeBytes, String extractedText,
			ProfileOutcome profile) {
		// Under the share lock, so the account can't be deleted until this commits;
		// an expired one (public demo) may not write either.
		userRepository.findByIdForShare(ownerId)
				.filter(owner -> !accountExpiryPolicy.isExpired(owner))
				.orElseThrow(AccountUnavailableException::new);

		Resume resume = new Resume();
		resume.setOriginalFilename(filename);
		resume.setContentType(contentType);
		resume.setFileSizeBytes(sizeBytes);
		resume.setOwnerId(ownerId);
		resume.setExtractedText(extractedText);
		resume.setProcessingStatus(extractedText != null ? ProcessingStatus.COMPLETED : ProcessingStatus.FAILED);
		Resume saved = resumeRepository.save(resume);

		if (extractedText != null) {
			resumeProfileExtractionService.store(saved.getId(), profile);
		}
		return saved;
	}

}
