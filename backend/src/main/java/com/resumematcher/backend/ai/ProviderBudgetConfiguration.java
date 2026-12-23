package com.resumematcher.backend.ai;

import java.math.BigDecimal;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.stream.Collectors;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;

/**
 * Builds the provider budget guard. Off by default ({@code ai.budget.enabled}),
 * which leaves ordinary deployments unchanged; the isolated live-evaluation
 * environment turns it on with explicit limits, a ledger path, the allowed
 * provider base URLs and a verified price for every model it may call. Any
 * missing piece fails application startup rather than running unaccounted.
 * {@code ai.live-evaluation=true} marks such an environment and makes the
 * guard mandatory: without it, startup fails.
 */
@Configuration
public class ProviderBudgetConfiguration {

	private static final Logger log = LoggerFactory.getLogger(ProviderBudgetConfiguration.class);

	@Bean
	public ProviderBudgetGuard providerBudgetGuard(Environment env) {
		boolean liveEvaluation = env.getProperty("ai.live-evaluation", Boolean.class, false);
		if (!env.getProperty("ai.budget.enabled", Boolean.class, false)) {
			if (liveEvaluation) {
				// A live evaluation must never run unaccounted.
				throw new IllegalStateException("ai.live-evaluation=true requires ai.budget.enabled=true");
			}
			return ProviderBudgetGuard.UNLIMITED;
		}
		String ledger = require(env, "ai.budget.ledger-path");
		LedgerBudgetGuard.Limits limits = new LedgerBudgetGuard.Limits(
				requireLong(env, "ai.budget.max-embedding-requests"),
				requireLong(env, "ai.budget.max-embedding-input-tokens"),
				requireLong(env, "ai.budget.max-chat-requests"),
				requireLong(env, "ai.budget.max-chat-input-tokens"),
				requireLong(env, "ai.budget.max-chat-output-tokens"),
				requireLong(env, "ai.budget.max-total-requests"),
				new BigDecimal(require(env, "ai.budget.max-cost-usd")).movePointRight(6).longValueExact());
		Set<String> allowed = Arrays.stream(require(env, "ai.budget.allowed-base-urls").split(","))
				.map(String::strip).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
		Map<String, LedgerBudgetGuard.Price> prices = new LinkedHashMap<>();
		for (String model : require(env, "ai.budget.priced-models").split(",")) {
			String id = model.strip();
			prices.put(id, new LedgerBudgetGuard.Price(
					new BigDecimal(require(env, "ai.budget.price." + id + ".input-usd-per-million")),
					new BigDecimal(env.getProperty("ai.budget.price." + id + ".output-usd-per-million", "0"))));
		}
		log.info("Provider budget guard enabled: ledger={}, limits={}, models={}", ledger, limits, prices.keySet());
		return new LedgerBudgetGuard(Path.of(ledger), limits, prices, allowed);
	}

	private static String require(Environment env, String key) {
		String value = env.getProperty(key);
		if (value == null || value.isBlank()) {
			throw new IllegalStateException("ai.budget.enabled=true requires " + key);
		}
		return value.strip();
	}

	private static long requireLong(Environment env, String key) {
		return Long.parseLong(require(env, key));
	}

}
