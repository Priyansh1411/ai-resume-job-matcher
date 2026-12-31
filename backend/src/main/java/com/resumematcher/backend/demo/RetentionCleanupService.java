package com.resumematcher.backend.demo;

import java.time.LocalDateTime;
import java.util.List;
import java.util.Locale;
import java.util.OptionalInt;

import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.UserRepository;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.dao.DataAccessException;
import org.springframework.data.domain.Limit;
import org.springframework.stereotype.Service;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.TransactionException;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * One run of the retention cleanup: deletes accounts whose expiry has passed,
 * with their resumes, and - only if explicitly configured - resumes without
 * an owner.
 *
 * <ul>
 * <li>{@code public-demo.cleanup.mode}: {@code delete} (default) or
 *     {@code dry-run}, which only counts what would be deleted.</li>
 * <li>{@code public-demo.cleanup.ownerless-resumes}: {@code off} (default),
 *     {@code dry-run} or {@code delete}. Resumes without an owner can only
 *     predate account ownership (docs/privacy.md, "Resumes without an
 *     owner"); deleting them in a real deployment is the repository owner's
 *     decision, so it is never on by default.</li>
 * </ul>
 *
 * <p>Bounded: at most {@code max-batches-per-run} batches of
 * {@code batch-size} per run; whatever is left goes in the next run. Each
 * account is deleted in its own transaction (see {@link ExpiredAccountService}),
 * so one failure stops nothing else and a run interrupted part-way leaves
 * only whole accounts deleted. Idempotent: running again finds only what is
 * left. Every log line carries counts only.
 */
@Service
public class RetentionCleanupService {

	private static final Logger log = LoggerFactory.getLogger(RetentionCleanupService.class);

	enum Mode { DELETE, DRY_RUN }

	enum OwnerlessMode { OFF, DRY_RUN, DELETE }

	/** What one run did, or in a dry run would have done. Counts only. */
	public record Report(boolean dryRun, long accounts, long resumesOfAccounts, OwnerlessMode ownerlessMode,
			long ownerlessResumes, int failures) {
	}

	private final UserRepository userRepository;
	private final ResumeRepository resumeRepository;
	private final AccountExpiryPolicy accountExpiryPolicy;
	private final ExpiredAccountService expiredAccountService;
	private final TransactionTemplate transactionTemplate;
	private final Mode mode;
	private final OwnerlessMode ownerlessMode;
	private final int batchSize;
	private final int maxBatchesPerRun;

	public RetentionCleanupService(UserRepository userRepository, ResumeRepository resumeRepository,
			AccountExpiryPolicy accountExpiryPolicy, ExpiredAccountService expiredAccountService,
			PlatformTransactionManager transactionManager,
			@Value("${public-demo.cleanup.mode:delete}") String mode,
			@Value("${public-demo.cleanup.ownerless-resumes:off}") String ownerlessMode,
			@Value("${public-demo.cleanup.batch-size:100}") int batchSize,
			@Value("${public-demo.cleanup.max-batches-per-run:10}") int maxBatchesPerRun) {
		if (batchSize < 1 || maxBatchesPerRun < 1) {
			throw new IllegalArgumentException("public-demo.cleanup batch limits must be positive");
		}
		this.userRepository = userRepository;
		this.resumeRepository = resumeRepository;
		this.accountExpiryPolicy = accountExpiryPolicy;
		this.expiredAccountService = expiredAccountService;
		this.transactionTemplate = new TransactionTemplate(transactionManager);
		this.mode = parse(Mode.class, mode, "public-demo.cleanup.mode");
		this.ownerlessMode = parse(OwnerlessMode.class, ownerlessMode, "public-demo.cleanup.ownerless-resumes");
		this.batchSize = batchSize;
		this.maxBatchesPerRun = maxBatchesPerRun;
	}

	public Report runOnce() {
		// One instant for the whole run: an account expiring during it is left
		// for the next one.
		LocalDateTime now = accountExpiryPolicy.now();
		boolean dryRun = mode == Mode.DRY_RUN;
		long accounts = 0;
		long resumes = 0;
		int failures = 0;
		if (dryRun) {
			accounts = userRepository.countExpired(now);
			resumes = resumeRepository.countOwnedByExpiredAccounts(now);
		} else {
			for (int batch = 0; batch < maxBatchesPerRun; batch++) {
				List<String> expired = userRepository.findExpiredIds(now, Limit.of(batchSize));
				for (String userId : expired) {
					try {
						OptionalInt deleted = expiredAccountService.eraseIfExpired(userId, now);
						if (deleted.isPresent()) {
							accounts++;
							resumes += deleted.getAsInt();
						}
					} catch (DataAccessException | TransactionException e) {
						failures++;
						log.warn("Retention cleanup could not delete an expired account ({}); it is retried "
								+ "on the next run", e.getClass().getSimpleName());
					}
				}
				if (expired.size() < batchSize || failures > 0) {
					break; // all done, or let the next run retry what failed
				}
			}
		}

		long ownerless = switch (ownerlessMode) {
			case OFF -> 0;
			case DRY_RUN -> resumeRepository.countByOwnerIdIsNull();
			case DELETE -> deleteOwnerless();
		};

		Report report = new Report(dryRun, accounts, resumes, ownerlessMode, ownerless, failures);
		if (dryRun || accounts > 0 || failures > 0 || ownerlessMode != OwnerlessMode.OFF) {
			log.info("Retention cleanup{}: {} expired account(s) and their {} resume(s) {}{}",
					dryRun ? " (dry run)" : "", accounts, resumes, dryRun ? "would be deleted" : "deleted",
					switch (ownerlessMode) {
						case OFF -> "";
						case DRY_RUN -> "; " + ownerless + " resume(s) without an owner would be deleted";
						case DELETE -> "; " + ownerless + " resume(s) without an owner deleted";
					});
		}
		return report;
	}

	private long deleteOwnerless() {
		long deleted = 0;
		for (int batch = 0; batch < maxBatchesPerRun; batch++) {
			Integer count = transactionTemplate.execute(status -> resumeRepository.deleteOwnerless(batchSize));
			int n = count == null ? 0 : count;
			deleted += n;
			if (n < batchSize) {
				break;
			}
		}
		return deleted;
	}

	private static <E extends Enum<E>> E parse(Class<E> type, String value, String property) {
		try {
			return Enum.valueOf(type, value.trim().replace('-', '_').toUpperCase(Locale.ROOT));
		} catch (IllegalArgumentException e) {
			throw new IllegalArgumentException(property + " has an unknown value: " + value);
		}
	}

}
