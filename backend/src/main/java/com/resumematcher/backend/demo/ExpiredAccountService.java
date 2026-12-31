package com.resumematcher.backend.demo;

import java.time.LocalDateTime;
import java.util.OptionalInt;

import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.repository.UserRepository;
import com.resumematcher.backend.security.AccountEraser;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Deletes expired accounts, one per transaction. Each takes the account's row
 * lock first and checks again that it is expired, so it is serialised with
 * the account's uploads (which share-lock the row), its owner's own deletion
 * and the other paths here; whichever comes second finds the outcome of the
 * first. Logs counts only, never an id or email.
 */
@Service
public class ExpiredAccountService {

	private static final Logger log = LoggerFactory.getLogger(ExpiredAccountService.class);

	private final UserRepository userRepository;
	private final AccountExpiryPolicy accountExpiryPolicy;
	private final AccountEraser accountEraser;

	public ExpiredAccountService(UserRepository userRepository, AccountExpiryPolicy accountExpiryPolicy,
			AccountEraser accountEraser) {
		this.userRepository = userRepository;
		this.accountExpiryPolicy = accountExpiryPolicy;
		this.accountEraser = accountEraser;
	}

	/**
	 * Deletes the account if it is expired at {@code now}.
	 *
	 * @return how many resumes went with it, or empty if it was not deleted
	 *         (gone already, or not expired)
	 */
	@Transactional
	public OptionalInt eraseIfExpired(String userId, LocalDateTime now) {
		User user = userRepository.findByIdForUpdate(userId).orElse(null);
		if (user == null || !AccountExpiryPolicy.isExpiredAt(user, now)) {
			return OptionalInt.empty();
		}
		return OptionalInt.of(accountEraser.erase(user));
	}

	/**
	 * Registration with the email of an account that has expired but not yet
	 * been deleted: deletes that account first, so the email can be used again
	 * and the old account's data never meets the new one.
	 *
	 * @return whether the email is now free: its holder had expired and is
	 *         deleted, here or by a concurrent cleanup or deletion that got
	 *         there first. False if it is held by an account that has not
	 *         expired (a registration that won a race, for one).
	 */
	@Transactional
	public boolean releaseEmailOfExpiredHolder(String email) {
		User holder = userRepository.findByEmail(email).orElse(null);
		if (holder == null) {
			return true;
		}
		OptionalInt resumes = eraseIfExpired(holder.getId(), accountExpiryPolicy.now());
		if (resumes.isPresent()) {
			log.info("Expired account deleted at registration of its email, with {} resume(s)", resumes.getAsInt());
			return true;
		}
		// Not deleted: gone already (free), or still active (not free).
		return userRepository.findByEmail(email).isEmpty();
	}

}
