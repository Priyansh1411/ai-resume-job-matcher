package com.resumematcher.backend.security;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.repository.UserRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/**
 * {@link AccountExistenceCheck} against the {@code users} table: one
 * primary-key lookup, comparing {@code expires_at} with the application's UTC
 * clock (never the database's).
 */
@Component
public class RepositoryAccountExistenceCheck implements AccountExistenceCheck {

	private final UserRepository userRepository;
	private final AccountExpiryPolicy accountExpiryPolicy;

	public RepositoryAccountExistenceCheck(UserRepository userRepository, AccountExpiryPolicy accountExpiryPolicy) {
		this.userRepository = userRepository;
		this.accountExpiryPolicy = accountExpiryPolicy;
	}

	@Override
	public boolean isActive(String userId) {
		try {
			return userRepository.existsActiveById(userId, accountExpiryPolicy.now());
		} catch (DataAccessException | TransactionException e) {
			// The repository call runs in its own read-only transaction, so an
			// unreachable database can also surface as a failure to begin it
			// (CannotCreateTransactionException), not only as a failed query.
			throw new AccountStatusUnavailableException("Could not determine whether the account exists", e);
		}
	}

}
