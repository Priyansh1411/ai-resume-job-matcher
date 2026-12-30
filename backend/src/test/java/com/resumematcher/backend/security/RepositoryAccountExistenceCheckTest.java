package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import com.resumematcher.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

class RepositoryAccountExistenceCheckTest {

	private final UserRepository userRepository = mock(UserRepository.class);
	private final RepositoryAccountExistenceCheck check = new RepositoryAccountExistenceCheck(userRepository);

	@Test
	void reportsWhetherTheAccountExists() {
		when(userRepository.existsById("present")).thenReturn(true);
		when(userRepository.existsById("deleted")).thenReturn(false);

		assertThat(check.exists("present")).isTrue();
		assertThat(check.exists("deleted")).isFalse();
	}

	@Test
	void aFailedQueryIsReportedAsUnknownNeverAsMissingOrPresent() {
		when(userRepository.existsById("user-1")).thenThrow(new DataAccessResourceFailureException("unreachable"));

		assertThatThrownBy(() -> check.exists("user-1"))
				.isInstanceOf(AccountStatusUnavailableException.class)
				.hasCauseInstanceOf(DataAccessResourceFailureException.class);
	}

	@Test
	void aTransactionThatCannotBeginIsReportedAsUnknownToo() {
		// What an unreachable database looks like before any query runs.
		when(userRepository.existsById("user-1"))
				.thenThrow(new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"));

		assertThatThrownBy(() -> check.exists("user-1"))
				.isInstanceOf(AccountStatusUnavailableException.class)
				.hasCauseInstanceOf(CannotCreateTransactionException.class);
	}

}
