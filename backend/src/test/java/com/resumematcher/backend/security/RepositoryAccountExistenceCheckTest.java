package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.demo.PublicDemoSettings;
import com.resumematcher.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.transaction.CannotCreateTransactionException;

class RepositoryAccountExistenceCheckTest {

	private final UserRepository userRepository = mock(UserRepository.class);
	private static final Instant NOW = Instant.parse("2026-12-31T10:15:30.123456Z");
	private final RepositoryAccountExistenceCheck check = new RepositoryAccountExistenceCheck(userRepository,
			new AccountExpiryPolicy(new PublicDemoSettings(false, false, false, false), Clock.fixed(NOW, ZoneOffset.UTC)));

	@Test
	void reportsWhetherTheAccountExistsAndHasNotExpiredAtTheApplicationsUtcNow() {
		LocalDateTime now = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);
		when(userRepository.existsActiveById("present", now)).thenReturn(true);
		when(userRepository.existsActiveById("deleted", now)).thenReturn(false);

		assertThat(check.isActive("present")).isTrue();
		assertThat(check.isActive("deleted")).isFalse();
	}

	@Test
	void aFailedQueryIsReportedAsUnknownNeverAsMissingOrPresent() {
		when(userRepository.existsActiveById(org.mockito.ArgumentMatchers.eq("user-1"), org.mockito.ArgumentMatchers.any())).thenThrow(new DataAccessResourceFailureException("unreachable"));

		assertThatThrownBy(() -> check.isActive("user-1"))
				.isInstanceOf(AccountStatusUnavailableException.class)
				.hasCauseInstanceOf(DataAccessResourceFailureException.class);
	}

	@Test
	void aTransactionThatCannotBeginIsReportedAsUnknownToo() {
		// What an unreachable database looks like before any query runs.
		when(userRepository.existsActiveById(org.mockito.ArgumentMatchers.eq("user-1"), org.mockito.ArgumentMatchers.any()))
				.thenThrow(new CannotCreateTransactionException("Could not open JPA EntityManager for transaction"));

		assertThatThrownBy(() -> check.isActive("user-1"))
				.isInstanceOf(AccountStatusUnavailableException.class)
				.hasCauseInstanceOf(CannotCreateTransactionException.class);
	}

}
