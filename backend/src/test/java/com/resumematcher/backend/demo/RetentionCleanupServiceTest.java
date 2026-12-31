package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.OptionalInt;

import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.dao.CannotAcquireLockException;
import org.springframework.data.domain.Limit;
import org.springframework.transaction.PlatformTransactionManager;

@ExtendWith(OutputCaptureExtension.class)
class RetentionCleanupServiceTest {

	private static final Instant NOW = Instant.parse("2027-01-08T00:00:00Z");
	private static final LocalDateTime STORED_NOW = LocalDateTime.ofInstant(NOW, ZoneOffset.UTC);

	private final UserRepository userRepository = mock(UserRepository.class);
	private final ResumeRepository resumeRepository = mock(ResumeRepository.class);
	private final ExpiredAccountService expiredAccountService = mock(ExpiredAccountService.class);
	private final AccountExpiryPolicy policy = new AccountExpiryPolicy(new PublicDemoSettings(true, false, false, false),
			Clock.fixed(NOW, ZoneOffset.UTC));

	private RetentionCleanupService cleanup(String mode, String ownerless, int batchSize, int maxBatches) {
		return new RetentionCleanupService(userRepository, resumeRepository, policy, expiredAccountService,
				mock(PlatformTransactionManager.class), mode, ownerless, batchSize, maxBatches);
	}

	@Test
	void aFailedAccountIsCountedStopsTheRunAndIsRetriedNextTime(CapturedOutput output) {
		when(userRepository.findExpiredIds(eq(STORED_NOW), any(Limit.class)))
				.thenReturn(List.of("secret-user-id-1", "secret-user-id-2"));
		when(expiredAccountService.eraseIfExpired("secret-user-id-1", STORED_NOW))
				.thenThrow(new CannotAcquireLockException("Lock wait timeout exceeded for secret-user-id-1"));
		when(expiredAccountService.eraseIfExpired("secret-user-id-2", STORED_NOW)).thenReturn(OptionalInt.of(3));

		RetentionCleanupService.Report report = cleanup("delete", "off", 2, 5).runOnce();

		assertThat(report).isEqualTo(new RetentionCleanupService.Report(false, 1, 3,
				RetentionCleanupService.OwnerlessMode.OFF, 0, 1));
		// The rest of the batch still ran; no further batch after a failure.
		verify(userRepository, times(1)).findExpiredIds(any(), any());
		assertThat(output).contains("CannotAcquireLockException").doesNotContain("secret-user-id");
	}

	@Test
	void stopsAfterAShortBatchAndNeverRunsMoreThanTheBound() {
		when(userRepository.findExpiredIds(eq(STORED_NOW), any(Limit.class))).thenReturn(List.of("a", "b"));
		when(expiredAccountService.eraseIfExpired(any(), eq(STORED_NOW))).thenReturn(OptionalInt.of(0));

		assertThat(cleanup("delete", "off", 2, 3).runOnce().accounts()).isEqualTo(6);
		verify(userRepository, times(3)).findExpiredIds(any(), any());

		when(userRepository.findExpiredIds(eq(STORED_NOW), any(Limit.class))).thenReturn(List.of("a"));
		assertThat(cleanup("delete", "off", 2, 3).runOnce().accounts()).isEqualTo(1);
	}

	@Test
	void aDryRunOnlyCounts(CapturedOutput output) {
		when(userRepository.countExpired(STORED_NOW)).thenReturn(4L);
		when(resumeRepository.countOwnedByExpiredAccounts(STORED_NOW)).thenReturn(9L);
		when(resumeRepository.countByOwnerIdIsNull()).thenReturn(2L);

		assertThat(cleanup("dry-run", "dry-run", 2, 3).runOnce()).isEqualTo(new RetentionCleanupService.Report(true,
				4, 9, RetentionCleanupService.OwnerlessMode.DRY_RUN, 2, 0));
		verify(expiredAccountService, never()).eraseIfExpired(any(), any());
		verify(resumeRepository, never()).deleteOwnerless(org.mockito.ArgumentMatchers.anyInt());
		assertThat(output).contains("(dry run): 4 expired account(s) and their 9 resume(s) would be deleted; "
				+ "2 resume(s) without an owner would be deleted");
	}

	@Test
	void refusesUnknownModesAndUnboundedRuns() {
		assertThatThrownBy(() -> cleanup("purge", "off", 1, 1)).hasMessageContaining("public-demo.cleanup.mode");
		assertThatThrownBy(() -> cleanup("delete", "yes", 1, 1))
				.hasMessageContaining("public-demo.cleanup.ownerless-resumes");
		assertThatThrownBy(() -> cleanup("delete", "off", 0, 1)).isInstanceOf(IllegalArgumentException.class);
		assertThatThrownBy(() -> cleanup("delete", "off", 1, 0)).isInstanceOf(IllegalArgumentException.class);
		assertThat(cleanup(" DRY-RUN ", "Delete", 1, 1)).isNotNull();
	}

}
