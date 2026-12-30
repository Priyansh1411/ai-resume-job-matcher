package com.resumematcher.backend.security;

import java.nio.charset.StandardCharsets;

import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.ratelimit.RateLimitDecision;
import com.resumematcher.backend.ratelimit.RateLimitTier;
import com.resumematcher.backend.ratelimit.RateLimiterService;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Permanently deletes the caller's own account and everything stored for it,
 * after the current password has been confirmed.
 *
 * <p>One transaction: the user row is locked, the password checked, then the
 * user's resumes are deleted (their profiles and skills go with them through
 * the V2 and V3 cascades), the token used is recorded as revoked, and the user
 * row is deleted. If any step fails, nothing is deleted.
 *
 * <p>Every other token of the account stops working too, because
 * {@link JwtAuthenticationFilter} rejects any token whose account no longer
 * exists. Recording the token used as revoked keeps that one rejected even
 * without the account check.
 */
@Service
public class AccountDeletionService {

	/** BCrypt reads only the first 72 bytes; registration refuses anything longer. */
	private static final int MAX_PASSWORD_BYTES = 72;

	private static final String INCORRECT_PASSWORD = "Current password is incorrect";

	private static final Logger log = LoggerFactory.getLogger(AccountDeletionService.class);

	private final UserRepository userRepository;
	private final ResumeRepository resumeRepository;
	private final PasswordEncoder passwordEncoder;
	private final TokenRevocationService tokenRevocationService;
	private final RateLimiterService rateLimiterService;

	public AccountDeletionService(UserRepository userRepository, ResumeRepository resumeRepository,
			PasswordEncoder passwordEncoder, TokenRevocationService tokenRevocationService,
			RateLimiterService rateLimiterService) {
		this.userRepository = userRepository;
		this.resumeRepository = resumeRepository;
		this.passwordEncoder = passwordEncoder;
		this.tokenRevocationService = tokenRevocationService;
		this.rateLimiterService = rateLimiterService;
	}

	/**
	 * @param claims          the verified claims of the token that made the request; only
	 *                        its own account ({@code sub}) can be deleted
	 * @param currentPassword the account's password, confirming the deletion
	 * @return how many resumes were deleted with the account
	 * @throws AccountNotFoundException             if the account no longer exists
	 * @throws RateLimitExceededException           if the account's password-attempt budget is used up
	 * @throws IncorrectPasswordException           if the password is not the account's
	 * @throws RevocationStatusUnavailableException if the token's revocation could not be recorded
	 */
	@Transactional
	public int deleteOwnAccount(JwtClaims claims, String currentPassword) {
		User user = userRepository.findByIdForUpdate(claims.userId())
				.orElseThrow(() -> new AccountNotFoundException("The account no longer exists"));

		// The same per-account budget as login (AuthService), consumed by every
		// attempt, before the password is checked.
		RateLimitDecision decision = rateLimiterService.tryConsume(
				AuthService.accountRateLimitKey(user.getEmail()), RateLimitTier.AUTH_LOGIN_PER_ACCOUNT);
		if (!decision.allowed()) {
			throw new RateLimitExceededException(decision.retryAfterSeconds());
		}

		// BCrypt ignores everything after 72 bytes, so a longer value whose first
		// 72 bytes are the password would otherwise be accepted. No account can
		// have a longer password, so it is simply incorrect.
		if (currentPassword.getBytes(StandardCharsets.UTF_8).length > MAX_PASSWORD_BYTES
				|| !passwordEncoder.matches(currentPassword, user.getPasswordHash())) {
			throw new IncorrectPasswordException(INCORRECT_PASSWORD);
		}

		int deletedResumes = resumeRepository.deleteAllByOwnerId(user.getId());
		tokenRevocationService.revoke(claims);
		userRepository.delete(user);
		userRepository.flush();

		// No account id or email: once deleted, the account is not recorded here.
		log.info("Account deleted by its owner, with {} resume(s)", deletedResumes);
		return deletedResumes;
	}

}
