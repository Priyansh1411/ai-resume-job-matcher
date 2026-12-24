package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.math.BigDecimal;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.resumematcher.backend.ai.ProviderBudgetGuard.Call;
import com.resumematcher.backend.ai.ProviderBudgetGuard.Kind;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class LedgerBudgetGuardTest {

	private static final String BASE = "https://api.example.test/v1";
	private static final Map<String, LedgerBudgetGuard.Price> PRICES = Map.of(
			"embed-model", new LedgerBudgetGuard.Price(new BigDecimal("0.02"), BigDecimal.ZERO),
			"chat-model", new LedgerBudgetGuard.Price(new BigDecimal("0.15"), new BigDecimal("0.60")));

	/** The Batch 4 live-evaluation limits. */
	private static final LedgerBudgetGuard.Limits BATCH4 =
			new LedgerBudgetGuard.Limits(100, 50_000, 30, 60_000, 30_000, 130, 100_000);

	@TempDir
	Path dir;

	private LedgerBudgetGuard guard(LedgerBudgetGuard.Limits limits) {
		return new LedgerBudgetGuard(dir.resolve("ledger.json"), limits, PRICES, Set.of(BASE + "/"));
	}

	private static Call embedding(long tokens) {
		return new Call(Kind.EMBEDDING, "embed-model", BASE, tokens, 0);
	}

	private static Call chat(long input, long output) {
		return new Call(Kind.CHAT, "chat-model", BASE, input, output);
	}

	@Test
	void reservesTheWorstCaseAndSettlesToReportedUsage() {
		LedgerBudgetGuard guard = guard(BATCH4);

		ProviderBudgetGuard.Reservation reservation = guard.reserve(chat(4000, 1000));
		// 4000 x 0.15 + 1000 x 0.60 micro-USD.
		assertThat(guard.totals().costMicroUsd()).isEqualTo(1200);
		assertThat(guard.totals().chatOutputTokens()).isEqualTo(1000);

		reservation.settle(900, 250);
		assertThat(guard.totals().chatInputTokens()).isEqualTo(900);
		assertThat(guard.totals().costMicroUsd()).isEqualTo(135 + 150);
		assertThat(guard.totals().chatRequests()).isEqualTo(1);
	}

	@Test
	void unknownOutcomesStayAtTheWorstCase() {
		LedgerBudgetGuard guard = guard(BATCH4);
		guard.reserve(chat(4000, 1000)).settleUnknown();
		assertThat(guard.totals().chatInputTokens()).isEqualTo(4000);
		assertThat(guard.totals().unsettledRequests()).isEqualTo(1);
	}

	@Test
	void refusesTheRequestThatWouldExceedEachLimit() {
		LedgerBudgetGuard guard = guard(new LedgerBudgetGuard.Limits(2, 1000, 1, 5000, 1000, 3, 1_000_000));
		guard.reserve(embedding(400));
		guard.reserve(embedding(400));
		assertThatThrownBy(() -> guard.reserve(embedding(1))).isInstanceOf(BudgetExceededException.class)
				.hasMessageContaining("embedding request");

		guard.reserve(chat(100, 100));
		assertThatThrownBy(() -> guard.reserve(chat(100, 100))).hasMessageContaining("chat request");
		assertThat(guard.totals().totalRequests()).isEqualTo(3);
	}

	@Test
	void refusesOnTokenAndCostLimitsBeforeAnythingIsSent() {
		LedgerBudgetGuard tokens = guard(new LedgerBudgetGuard.Limits(10, 1000, 10, 5000, 1000, 20, 1_000_000));
		assertThatThrownBy(() -> tokens.reserve(embedding(1001))).hasMessageContaining("embedding input token");
		assertThatThrownBy(() -> tokens.reserve(chat(100, 1001))).hasMessageContaining("chat output token");
		assertThat(tokens.totals().totalRequests()).isZero();

		LedgerBudgetGuard cost = new LedgerBudgetGuard(dir.resolve("cost.json"),
				new LedgerBudgetGuard.Limits(100, 1_000_000, 100, 1_000_000, 1_000_000, 200, 1000), PRICES,
				Set.of(BASE));
		cost.reserve(chat(1000, 1000)); // 150 + 600 = 750 micro-USD
		assertThatThrownBy(() -> cost.reserve(chat(1000, 1000))).hasMessageContaining("cost");
	}

	@Test
	void survivesRestartsBecauseTheLedgerIsOnDisk() {
		LedgerBudgetGuard first = guard(new LedgerBudgetGuard.Limits(2, 10_000, 1, 1, 1, 3, 1_000_000));
		first.reserve(embedding(10)).settle(5, 0);
		first.reserve(embedding(10));

		LedgerBudgetGuard afterRestart = guard(new LedgerBudgetGuard.Limits(2, 10_000, 1, 1, 1, 3, 1_000_000));
		assertThat(afterRestart.totals().embeddingRequests()).isEqualTo(2);
		assertThatThrownBy(() -> afterRestart.reserve(embedding(1))).isInstanceOf(BudgetExceededException.class);
	}

	@Test
	void failsClosedWhenAccountingCannotBeTrusted() throws Exception {
		LedgerBudgetGuard guard = guard(BATCH4);
		assertThatThrownBy(() -> guard.reserve(new Call(Kind.CHAT, "unpriced-model", BASE, 1, 1)))
				.hasMessageContaining("No verified price");
		assertThatThrownBy(() -> guard.reserve(new Call(Kind.CHAT, "chat-model", "https://elsewhere.test/v1", 1, 1)))
				.hasMessageContaining("allow-list");

		Files.writeString(dir.resolve("ledger.json"), "{not json");
		assertThatThrownBy(() -> guard.reserve(embedding(1))).hasMessageContaining("ledger");
	}

	@Test
	void concurrentReservationsNeverOvershootALimit() throws Exception {
		LedgerBudgetGuard guard = guard(new LedgerBudgetGuard.Limits(25, 1_000_000, 0, 0, 0, 25, 1_000_000));
		ExecutorService pool = Executors.newFixedThreadPool(8);
		CountDownLatch start = new CountDownLatch(1);
		List<Future<Boolean>> results = new ArrayList<>();
		for (int i = 0; i < 60; i++) {
			results.add(pool.submit(() -> {
				start.await();
				try {
					guard.reserve(embedding(10));
					return true;
				} catch (BudgetExceededException e) {
					return false;
				}
			}));
		}
		start.countDown();
		long granted = 0;
		for (Future<Boolean> result : results) {
			if (result.get(30, TimeUnit.SECONDS)) {
				granted++;
			}
		}
		pool.shutdown();
		assertThat(granted).isEqualTo(25);
		assertThat(guard.totals().embeddingRequests()).isEqualTo(25);
	}

	@Test
	void theLedgerAndItsLockFileAreOwnerOnlyFromCreation() throws Exception {
		Path ledger = dir.resolve("ledger.json");
		Path lock = dir.resolve("ledger.json.lock");
		assertThat(lock).doesNotExist();
		guard(BATCH4).reserve(chat(100, 50)).settle(90, 40);

		// Read straight after creation: no code path changes them later.
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(lock))).isEqualTo("rw-------");
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(ledger))).isEqualTo("rw-------");
		try (var listing = Files.list(dir)) {
			assertThat(listing.map(p -> p.getFileName().toString())).containsExactlyInAnyOrder("ledger.json",
					"ledger.json.lock");
		}
	}

	@Test
	void anExistingLockFileIsUsedAsItIs() throws Exception {
		Path lock = dir.resolve("ledger.json.lock");
		Files.createFile(lock);
		Files.setPosixFilePermissions(lock, PosixFilePermissions.fromString("rw-r-----"));
		guard(BATCH4).totals();
		assertThat(PosixFilePermissions.toString(Files.getPosixFilePermissions(lock))).isEqualTo("rw-r-----");
	}

	@Test
	void costIsRoundedUpToWholeMicroDollars() {
		assertThat(LedgerBudgetGuard.costMicroUsd(PRICES.get("embed-model"), 1, 0)).isEqualTo(1);
		assertThat(LedgerBudgetGuard.costMicroUsd(PRICES.get("embed-model"), 50_000, 0)).isEqualTo(1000);
	}

}
