package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.io.Reader;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermission;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.Set;

import com.resumematcher.backend.ai.ProviderBudgetConfiguration;
import com.resumematcher.backend.ai.ProviderBudgetGuard;
import org.springframework.core.env.PropertiesPropertySource;
import org.springframework.core.env.StandardEnvironment;

/**
 * Configuration for a live (paid) evaluation run, read from one properties
 * file named on the command line. Fails closed: the run needs
 * {@code ai.live-evaluation=true}, an enforcing budget ledger, a dedicated key
 * file readable only by its owner and kept outside the repository, and a
 * cache outside the repository. The key is read only from that file, never
 * from the environment or a {@code .env} file, and is never logged or written
 * to a report. See docs/ai-safeguards.md, "Unblocking a live run".
 */
final class LiveEvaluationConfig {

	private static final Set<PosixFilePermission> NOT_ALLOWED = Set.of(PosixFilePermission.GROUP_READ,
			PosixFilePermission.GROUP_WRITE, PosixFilePermission.GROUP_EXECUTE, PosixFilePermission.OTHERS_READ,
			PosixFilePermission.OTHERS_WRITE, PosixFilePermission.OTHERS_EXECUTE);

	private final Properties properties;
	private final Path keyFile;
	private final Path cacheDir;
	private final Path repositoryRoot;

	private LiveEvaluationConfig(Properties properties, Path keyFile, Path cacheDir, Path repositoryRoot) {
		this.properties = properties;
		this.keyFile = keyFile;
		this.cacheDir = cacheDir;
		this.repositoryRoot = repositoryRoot;
	}

	/** For the embedding evaluation: also needs the embedding endpoint, model and dimensions. */
	static LiveEvaluationConfig load(Path propertiesFile, Path repositoryRoot) {
		LiveEvaluationConfig config = loadCommon(propertiesFile, repositoryRoot);
		for (String required : new String[] {"embedding.api.base-url", "embedding.api.model"}) {
			if (config.properties.getProperty(required, "").isBlank()) {
				throw new IllegalStateException("A live evaluation needs " + required);
			}
		}
		if (dimensions(config.properties) <= 0) {
			throw new IllegalStateException("A live evaluation needs embedding.api.dimensions > 0");
		}
		return config;
	}

	/** For the analysis evaluation: also needs the chat endpoint and model. */
	static LiveEvaluationConfig loadForAnalysis(Path propertiesFile, Path repositoryRoot) {
		LiveEvaluationConfig config = loadCommon(propertiesFile, repositoryRoot);
		for (String required : new String[] {"chat.api.base-url", "chat.api.model"}) {
			if (config.properties.getProperty(required, "").isBlank()) {
				throw new IllegalStateException("A live evaluation needs " + required);
			}
		}
		return config;
	}

	private static LiveEvaluationConfig loadCommon(Path propertiesFile, Path repositoryRoot) {
		Properties properties = new Properties();
		try (Reader reader = Files.newBufferedReader(propertiesFile)) {
			properties.load(reader);
		} catch (IOException e) {
			throw new IllegalStateException("Could not read the live evaluation properties file", e);
		}
		if (!"true".equals(properties.getProperty("ai.live-evaluation"))) {
			throw new IllegalStateException("A live evaluation needs ai.live-evaluation=true");
		}
		if (!"true".equals(properties.getProperty("ai.budget.enabled"))) {
			throw new IllegalStateException("A live evaluation needs ai.budget.enabled=true");
		}
		if (properties.stringPropertyNames().stream().anyMatch(k -> k.endsWith(".api.key"))) {
			throw new IllegalStateException("Put the key in ai.live.key-file, not in the properties file");
		}
		Path root = repositoryRoot.toAbsolutePath().normalize();
		Path key = absolute(properties, "ai.live.key-file");
		if (key.startsWith(root)) {
			throw new IllegalStateException("The key file must be outside the repository");
		}
		if (!Files.isRegularFile(key, LinkOption.NOFOLLOW_LINKS)) {
			throw new IllegalStateException("The key file must be a regular file (not a link)");
		}
		try {
			Set<PosixFilePermission> permissions = Files.getPosixFilePermissions(key, LinkOption.NOFOLLOW_LINKS);
			if (permissions.stream().anyMatch(NOT_ALLOWED::contains)) {
				throw new IllegalStateException("The key file must be readable only by its owner (chmod 600)");
			}
		} catch (IOException | UnsupportedOperationException e) {
			throw new IllegalStateException("Could not check the key file's permissions", e);
		}
		Path cache = absolute(properties, "ai.live.cache-dir");
		if (cache.startsWith(root)) {
			throw new IllegalStateException("The cache must be outside the repository");
		}
		return new LiveEvaluationConfig(properties, key, cache, root);
	}

	/** The enforcing ledger guard - built by the production configuration, so its checks apply unchanged. */
	ProviderBudgetGuard budgetGuard() {
		StandardEnvironment environment = new StandardEnvironment();
		environment.getPropertySources().addFirst(new PropertiesPropertySource("live-evaluation", properties));
		ProviderBudgetGuard guard = new ProviderBudgetConfiguration().providerBudgetGuard(environment);
		if (!guard.enforcing()) {
			throw new IllegalStateException("The budget guard is not enforcing");
		}
		return guard;
	}

	String readKey() {
		try {
			String key = Files.readString(keyFile).strip();
			if (key.isEmpty() || key.contains("\n") || key.contains(" ")) {
				throw new IllegalStateException("The key file must hold exactly one key");
			}
			return key;
		} catch (IOException e) {
			throw new IllegalStateException("Could not read the key file", e);
		}
	}

	String baseUrl() {
		return properties.getProperty("embedding.api.base-url").strip();
	}

	String model() {
		return properties.getProperty("embedding.api.model").strip();
	}

	int dimensions() {
		return dimensions(properties);
	}

	long maxInputTokens() {
		return Long.parseLong(properties.getProperty("embedding.api.max-input-tokens", "4000").strip());
	}

	int batchSize() {
		return Integer.parseInt(properties.getProperty("ai.live.embedding-batch-size", "16").strip());
	}

	/** One attempt per request unless the file says otherwise: a retry spends budget. */
	int maxAttempts() {
		return Integer.parseInt(properties.getProperty("ai.provider.max-attempts", "1").strip());
	}

	Path cacheDir() {
		return cacheDir;
	}

	String chatBaseUrl() {
		return properties.getProperty("chat.api.base-url").strip();
	}

	String chatModel() {
		return properties.getProperty("chat.api.model").strip();
	}

	/** Blank (not sent) unless the run sets it; see docs/model-migration.md. */
	String chatReasoningEffort() {
		return properties.getProperty("chat.api.reasoning-effort", "").strip();
	}

	String chatInstructionRole() {
		return properties.getProperty("chat.api.instruction-role", "system").strip();
	}

	/** The non-default chat request settings, for reports and cache keys; blank when none. */
	String chatSettings() {
		List<String> parts = new ArrayList<>();
		if (!chatReasoningEffort().isEmpty()) {
			parts.add("reasoning_effort=" + chatReasoningEffort());
		}
		if (!"system".equals(chatInstructionRole())) {
			parts.add("role=" + chatInstructionRole());
		}
		return String.join(",", parts);
	}

	String chatOutputTokenParameter() {
		return properties.getProperty("chat.api.output-token-parameter", "max_completion_tokens").strip();
	}

	long chatMaxInputTokens() {
		return Long.parseLong(properties.getProperty("chat.api.max-input-tokens", "6000").strip());
	}

	int chatMaxOutputTokens() {
		return Integer.parseInt(properties.getProperty("chat.api.max-output-tokens", "800").strip());
	}

	/**
	 * For the Batch 4B tools: a file written for a later protocol is refused,
	 * so it cannot be run without that protocol's checks.
	 */
	LiveEvaluationConfig withoutProtocol() {
		if (!property("ai.live.protocol").isEmpty()) {
			throw new IllegalStateException("This file is for the " + property("ai.live.protocol")
					+ " protocol: run it with that protocol's runner (Batch5bLiveRun); nothing was sent");
		}
		return this;
	}

	/** A raw property, stripped; blank when absent. For protocol checks. */
	String property(String key) {
		return properties.getProperty(key, "").strip();
	}

	/** The repository root this configuration was checked against. */
	Path repositoryRoot() {
		return repositoryRoot;
	}

	/**
	 * Where private reports go ({@code ai.live.report-dir}): absolute, outside
	 * the repository. Reports hold model output, so they never go under the
	 * repository's target directory when this is set.
	 */
	Path reportDir() {
		Path dir = absolute(properties, "ai.live.report-dir");
		if (dir.startsWith(repositoryRoot)) {
			throw new IllegalStateException("The report directory must be outside the repository");
		}
		return dir;
	}

	/** json_object unless the file says json_schema. */
	String analysisResponseFormat() {
		return properties.getProperty("analysis.response-format", "json_object").strip();
	}

	private static int dimensions(Properties properties) {
		try {
			return Integer.parseInt(properties.getProperty("embedding.api.dimensions", "0").strip());
		} catch (NumberFormatException e) {
			return 0;
		}
	}

	private static Path absolute(Properties properties, String key) {
		String value = properties.getProperty(key, "").strip();
		if (value.isEmpty() || !Path.of(value).isAbsolute()) {
			throw new IllegalStateException(key + " must be an absolute path");
		}
		return Path.of(value).normalize();
	}

}
