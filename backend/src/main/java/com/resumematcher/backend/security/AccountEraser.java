package com.resumematcher.backend.security;

import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.ratelimit.RateLimiterService;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes an account and everything stored for it, inside the caller's
 * transaction, which must already hold the account's row lock
 * ({@code UserRepository.findByIdForUpdate}): its resumes (their profiles and
 * skills go with them, ON DELETE CASCADE), then the account. Its rate-limit
 * entries are forgotten once the transaction commits. The one deletion of an
 * account, whether its owner asked ({@link AccountDeletionService}) or it
 * expired in the public demo.
 */
@Component
public class AccountEraser {

	private final UserRepository userRepository;
	private final ResumeRepository resumeRepository;
	private final RateLimiterService rateLimiterService;

	public AccountEraser(UserRepository userRepository, ResumeRepository resumeRepository,
			RateLimiterService rateLimiterService) {
		this.userRepository = userRepository;
		this.resumeRepository = resumeRepository;
		this.rateLimiterService = rateLimiterService;
	}

	/** @return how many resumes were deleted with the account */
	@Transactional(propagation = Propagation.MANDATORY)
	public int erase(User lockedUser) {
		int resumes = resumeRepository.deleteAllByOwnerId(lockedUser.getId());
		userRepository.delete(lockedUser);
		userRepository.flush();
		rateLimiterService.forgetUser(lockedUser.getId()); // after commit
		return resumes;
	}

}
