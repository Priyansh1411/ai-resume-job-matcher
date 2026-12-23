package com.resumematcher.backend.ai;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.mock.env.MockEnvironment;

class ProviderBudgetConfigurationTest {

	@TempDir
	Path dir;

	private MockEnvironment complete() {
		return new MockEnvironment()
				.withProperty("ai.budget.enabled", "true")
				.withProperty("ai.budget.ledger-path", dir.resolve("ledger.json").toString())
				.withProperty("ai.budget.max-embedding-requests", "100")
				.withProperty("ai.budget.max-embedding-input-tokens", "50000")
				.withProperty("ai.budget.max-chat-requests", "30")
				.withProperty("ai.budget.max-chat-input-tokens", "60000")
				.withProperty("ai.budget.max-chat-output-tokens", "30000")
				.withProperty("ai.budget.max-total-requests", "130")
				.withProperty("ai.budget.max-cost-usd", "0.10")
				.withProperty("ai.budget.allowed-base-urls", "https://api.example.test/v1")
				.withProperty("ai.budget.priced-models", "embed-model, chat-model")
				.withProperty("ai.budget.price.embed-model.input-usd-per-million", "0.02")
				.withProperty("ai.budget.price.chat-model.input-usd-per-million", "0.15")
				.withProperty("ai.budget.price.chat-model.output-usd-per-million", "0.60");
	}

	@Test
	void isAnUnlimitedNoOpUnlessExplicitlyEnabled() {
		assertThat(new ProviderBudgetConfiguration().providerBudgetGuard(new MockEnvironment()))
				.isSameAs(ProviderBudgetGuard.UNLIMITED);
		assertThat(ProviderBudgetGuard.UNLIMITED.enforcing()).isFalse();
	}

	@Test
	void makesTheGuardMandatoryForLiveEvaluation() {
		MockEnvironment env = new MockEnvironment().withProperty("ai.live-evaluation", "true");
		assertThatThrownBy(() -> new ProviderBudgetConfiguration().providerBudgetGuard(env))
				.isInstanceOf(IllegalStateException.class).hasMessageContaining("ai.budget.enabled=true");

		MockEnvironment incomplete = complete().withProperty("ai.live-evaluation", "true");
		incomplete.setProperty("ai.budget.max-cost-usd", "");
		assertThatThrownBy(() -> new ProviderBudgetConfiguration().providerBudgetGuard(incomplete))
				.hasMessageContaining("ai.budget.max-cost-usd");

		assertThat(new ProviderBudgetConfiguration()
				.providerBudgetGuard(complete().withProperty("ai.live-evaluation", "true")).enforcing()).isTrue();
	}

	@Test
	void buildsTheLedgerGuardFromCompleteSettings() {
		ProviderBudgetGuard guard = new ProviderBudgetConfiguration().providerBudgetGuard(complete());
		assertThat(guard).isInstanceOf(LedgerBudgetGuard.class);
		assertThat(guard.enforcing()).isTrue();
		LedgerBudgetGuard.Limits limits = ((LedgerBudgetGuard) guard).limits();
		assertThat(limits.maxCostMicroUsd()).isEqualTo(100_000);
		assertThat(limits.maxTotalRequests()).isEqualTo(130);
	}

	@Test
	void refusesToStartWithAnyRequiredSettingMissing() {
		for (String key : new String[] { "ai.budget.ledger-path", "ai.budget.max-chat-requests",
				"ai.budget.max-cost-usd", "ai.budget.allowed-base-urls", "ai.budget.priced-models",
				"ai.budget.price.chat-model.input-usd-per-million" }) {
			MockEnvironment env = complete();
			env.setProperty(key, " ");
			assertThatThrownBy(() -> new ProviderBudgetConfiguration().providerBudgetGuard(env)).as(key)
					.isInstanceOf(IllegalStateException.class).hasMessageContaining(key);
		}
	}

}
