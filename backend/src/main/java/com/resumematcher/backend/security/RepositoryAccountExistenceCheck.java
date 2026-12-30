package com.resumematcher.backend.security;

import com.resumematcher.backend.repository.UserRepository;
import org.springframework.dao.DataAccessException;
import org.springframework.stereotype.Component;
import org.springframework.transaction.TransactionException;

/** {@link AccountExistenceCheck} against the {@code users} table: one primary-key lookup. */
@Component
public class RepositoryAccountExistenceCheck implements AccountExistenceCheck {

	private final UserRepository userRepository;

	public RepositoryAccountExistenceCheck(UserRepository userRepository) {
		this.userRepository = userRepository;
	}

	@Override
	public boolean exists(String userId) {
		try {
			return userRepository.existsById(userId);
		} catch (DataAccessException | TransactionException e) {
			// The repository call runs in its own read-only transaction, so an
			// unreachable database can also surface as a failure to begin it
			// (CannotCreateTransactionException), not only as a failed query.
			throw new AccountStatusUnavailableException("Could not determine whether the account exists", e);
		}
	}

}
