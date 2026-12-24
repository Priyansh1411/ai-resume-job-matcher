package com.resumematcher.backend.ai;

import java.io.IOException;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.nio.channels.FileChannel;
import java.nio.channels.FileLock;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.FileAttribute;
import java.nio.file.attribute.PosixFileAttributeView;
import java.nio.file.attribute.PosixFilePermission;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.function.UnaryOperator;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.SerializationFeature;

/**
 * Enforcing {@link ProviderBudgetGuard} backed by a JSON ledger file, so the
 * spend survives restarts of the application and of any test harness that
 * shares the same file. Each attempt is written to the ledger as RESERVED at
 * its worst case before it may be dispatched - a crash after dispatch leaves
 * it counted at that worst case. Afterwards it becomes SETTLED (provider
 * usage recorded, which may release the unused part of the reservation) or
 * UNKNOWN (kept at the worst case). Attempts are never released.
 *
 * <p>It refuses, without reserving, whenever accounting can't be trusted: an
 * unknown model price, a base URL that isn't explicitly allowed, or a ledger
 * that can't be read. Access is serialised within the JVM and, through an OS
 * file lock, between processes on the same host.
 */
public class LedgerBudgetGuard implements ProviderBudgetGuard {

	/** All limits are inclusive maxima; cost is in micro-USD (1 USD = 1,000,000). */
	public record Limits(long maxEmbeddingRequests, long maxEmbeddingInputTokens, long maxChatRequests,
			long maxChatInputTokens, long maxChatOutputTokens, long maxTotalRequests, long maxCostMicroUsd) {
	}

	/** USD per one million tokens, as published by the provider. */
	public record Price(BigDecimal inputPerMillion, BigDecimal outputPerMillion) {
	}

	/** One attempt. Token and cost fields of an unsettled entry hold the reservation. */
	public record Entry(String id, Kind kind, String model, String state, long reservedInputTokens,
			long reservedOutputTokens, long reservedCostMicroUsd, Long actualInputTokens, Long actualOutputTokens,
			Long actualCostMicroUsd, String reservedAt) {

		long effectiveInput() {
			return actualInputTokens != null ? actualInputTokens : reservedInputTokens;
		}

		long effectiveOutput() {
			return actualOutputTokens != null ? actualOutputTokens : reservedOutputTokens;
		}

		long effectiveCost() {
			return actualCostMicroUsd != null ? actualCostMicroUsd : reservedCostMicroUsd;
		}
	}

	public record Ledger(int version, List<Entry> entries) {
	}

	/** Totals counted against the limits. */
	public record Totals(long embeddingRequests, long embeddingInputTokens, long chatRequests, long chatInputTokens,
			long chatOutputTokens, long totalRequests, long costMicroUsd, long unsettledRequests) {
	}

	private static final FileAttribute<Set<PosixFilePermission>> OWNER_ONLY_FILE = PosixFilePermissions
			.asFileAttribute(PosixFilePermissions.fromString("rw-------"));

	private final Path ledgerPath;
	private final Path lockPath;
	private final Limits limits;
	private final Map<String, Price> pricesByModel;
	private final Set<String> allowedBaseUrls;
	private final ObjectMapper mapper = new ObjectMapper().enable(SerializationFeature.INDENT_OUTPUT);

	public LedgerBudgetGuard(Path ledgerPath, Limits limits, Map<String, Price> pricesByModel,
			Set<String> allowedBaseUrls) {
		this.ledgerPath = ledgerPath.toAbsolutePath();
		this.lockPath = Path.of(this.ledgerPath + ".lock");
		this.limits = limits;
		this.pricesByModel = Map.copyOf(pricesByModel);
		this.allowedBaseUrls = allowedBaseUrls.stream().map(LedgerBudgetGuard::normalise)
				.collect(java.util.stream.Collectors.toUnmodifiableSet());
	}

	@Override
	public boolean enforcing() {
		return true;
	}

	@Override
	public synchronized Reservation reserve(Call call) {
		if (!allowedBaseUrls.contains(normalise(call.baseUrl()))) {
			throw new BudgetExceededException("Provider base URL is not on the budget allow-list");
		}
		Price price = pricesByModel.get(call.model());
		if (price == null) {
			throw new BudgetExceededException("No verified price is configured for model " + call.model());
		}
		long outputTokens = call.kind() == Kind.CHAT ? call.maxOutputTokens() : 0;
		long cost = costMicroUsd(price, call.inputTokenUpperBound(), outputTokens);
		Entry entry = new Entry(UUID.randomUUID().toString(), call.kind(), call.model(), "RESERVED",
				call.inputTokenUpperBound(), outputTokens, cost, null, null, null, Instant.now().toString());
		update(ledger -> {
			Totals after = totals(ledger, entry);
			String exceeded = firstExceededLimit(after);
			if (exceeded != null) {
				throw new BudgetExceededException("Request refused: it would exceed the " + exceeded + " limit");
			}
			List<Entry> entries = new ArrayList<>(ledger.entries());
			entries.add(entry);
			return new Ledger(ledger.version(), entries);
		});
		return new Reservation() {
			@Override
			public void settle(long inputTokens, long outputTokens) {
				long actualCost = costMicroUsd(price, inputTokens, outputTokens);
				replace(entry.id(), e -> new Entry(e.id(), e.kind(), e.model(), "SETTLED", e.reservedInputTokens(),
						e.reservedOutputTokens(), e.reservedCostMicroUsd(), inputTokens, outputTokens, actualCost,
						e.reservedAt()));
			}

			@Override
			public void settleUnknown() {
				replace(entry.id(), e -> new Entry(e.id(), e.kind(), e.model(), "UNKNOWN", e.reservedInputTokens(),
						e.reservedOutputTokens(), e.reservedCostMicroUsd(), null, null, null, e.reservedAt()));
			}
		};
	}

	/** Current totals, for reports and tests. */
	public synchronized Totals totals() {
		Totals[] result = new Totals[1];
		update(ledger -> {
			result[0] = totals(ledger, null);
			return ledger;
		});
		return result[0];
	}

	public Limits limits() {
		return limits;
	}

	static long costMicroUsd(Price price, long inputTokens, long outputTokens) {
		// USD per 1M tokens is exactly micro-USD per token.
		BigDecimal cost = price.inputPerMillion().multiply(BigDecimal.valueOf(inputTokens))
				.add(price.outputPerMillion().multiply(BigDecimal.valueOf(outputTokens)));
		return cost.setScale(0, RoundingMode.CEILING).longValueExact();
	}

	private synchronized void replace(String id, UnaryOperator<Entry> change) {
		update(ledger -> new Ledger(ledger.version(), ledger.entries().stream()
				.map(e -> e.id().equals(id) ? change.apply(e) : e).toList()));
	}

	private static Totals totals(Ledger ledger, Entry extra) {
		List<Entry> entries = new ArrayList<>(ledger.entries());
		if (extra != null) {
			entries.add(extra);
		}
		long embeddingRequests = 0, embeddingInput = 0, chatRequests = 0, chatInput = 0, chatOutput = 0, cost = 0;
		long unsettled = 0;
		for (Entry e : entries) {
			if (e.kind() == Kind.EMBEDDING) {
				embeddingRequests++;
				embeddingInput += e.effectiveInput();
			} else {
				chatRequests++;
				chatInput += e.effectiveInput();
				chatOutput += e.effectiveOutput();
			}
			cost += e.effectiveCost();
			if (!"SETTLED".equals(e.state())) {
				unsettled++;
			}
		}
		return new Totals(embeddingRequests, embeddingInput, chatRequests, chatInput, chatOutput,
				embeddingRequests + chatRequests, cost, unsettled);
	}

	private String firstExceededLimit(Totals t) {
		if (t.embeddingRequests() > limits.maxEmbeddingRequests()) {
			return "embedding request";
		}
		if (t.embeddingInputTokens() > limits.maxEmbeddingInputTokens()) {
			return "embedding input token";
		}
		if (t.chatRequests() > limits.maxChatRequests()) {
			return "chat request";
		}
		if (t.chatInputTokens() > limits.maxChatInputTokens()) {
			return "chat input token";
		}
		if (t.chatOutputTokens() > limits.maxChatOutputTokens()) {
			return "chat output token";
		}
		if (t.totalRequests() > limits.maxTotalRequests()) {
			return "total request";
		}
		if (t.costMicroUsd() > limits.maxCostMicroUsd()) {
			return "cost";
		}
		return null;
	}

	/** Read-modify-write under the JVM monitor and an inter-process file lock. */
	private void update(UnaryOperator<Ledger> change) {
		try {
			Files.createDirectories(ledgerPath.getParent());
			try (FileChannel channel = openLock(); FileLock ignored = channel.lock()) {
				Ledger current = read();
				Ledger next = change.apply(current);
				if (next != current) {
					write(next);
				}
			}
		} catch (IOException e) {
			throw new BudgetExceededException("Budget ledger is not usable; refusing provider requests", e);
		}
	}

	/**
	 * Opens the lock file, creating it owner-only (0600) where the file system
	 * supports POSIX permissions, like the ledger itself. An existing lock
	 * file keeps its permissions.
	 */
	private FileChannel openLock() throws IOException {
		Set<StandardOpenOption> options = Set.of(StandardOpenOption.CREATE, StandardOpenOption.WRITE);
		if (Files.getFileStore(ledgerPath.getParent()).supportsFileAttributeView(PosixFileAttributeView.class)) {
			return FileChannel.open(lockPath, options, OWNER_ONLY_FILE);
		}
		return FileChannel.open(lockPath, options);
	}

	private Ledger read() throws IOException {
		if (!Files.exists(ledgerPath)) {
			return new Ledger(1, List.of());
		}
		try {
			Ledger ledger = mapper.readValue(ledgerPath.toFile(), Ledger.class);
			if (ledger.entries() == null) {
				throw new IOException("Ledger has no entries array");
			}
			return ledger;
		} catch (IOException | RuntimeException e) {
			throw new IOException("Budget ledger is unreadable", e);
		}
	}

	private void write(Ledger ledger) throws IOException {
		Path temp = Files.createTempFile(ledgerPath.getParent(), ".ledger", ".tmp");
		try {
			mapper.writeValue(temp.toFile(), ledger);
			Files.move(temp, ledgerPath, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
		} finally {
			Files.deleteIfExists(temp);
		}
	}

	private static String normalise(String baseUrl) {
		String value = baseUrl == null ? "" : baseUrl.strip();
		while (value.endsWith("/")) {
			value = value.substring(0, value.length() - 1);
		}
		return value;
	}

}
