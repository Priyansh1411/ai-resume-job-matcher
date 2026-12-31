package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.time.ZoneOffset;

import com.resumematcher.backend.entity.User;
import org.junit.jupiter.api.Test;

class AccountExpiryPolicyTest {

	private static final Instant NOW = Instant.parse("2026-12-31T23:59:59.999999999Z");

	private static AccountExpiryPolicy policy(boolean demo, Instant now) {
		return new AccountExpiryPolicy(new PublicDemoSettings(demo, false, false, false), Clock.fixed(now, ZoneOffset.UTC));
	}

	private static User expiringAt(LocalDateTime expiresAt) {
		User user = new User();
		user.setExpiresAt(expiresAt);
		return user;
	}

	@Test
	void aDemoAccountExpiresSevenDaysAfterRegistrationTruncatedToTheStoredMicrosecond() {
		assertThat(policy(true, NOW).expiryForNewAccount()).isEqualTo(LocalDateTime.parse("2027-01-07T23:59:59.999999"));
	}

	@Test
	void anAccountOutsideTheDemoNeverExpires() {
		assertThat(policy(false, NOW).expiryForNewAccount()).isNull();
		assertThat(policy(false, NOW).isExpired(expiringAt(null))).isFalse();
	}

	@Test
	void expiryIsExactAtTheMicrosecond() {
		LocalDateTime expiresAt = LocalDateTime.parse("2027-01-07T12:00:00");
		Instant at = expiresAt.toInstant(ZoneOffset.UTC);

		assertThat(policy(true, at.minusNanos(1_000)).isExpired(expiringAt(expiresAt))).isFalse();
		assertThat(policy(true, at.minusNanos(1)).isExpired(expiringAt(expiresAt)))
				.as("under a microsecond before: truncated to the previous one, still active").isFalse();
		assertThat(policy(true, at).isExpired(expiringAt(expiresAt))).isTrue();
		assertThat(policy(true, at.plusSeconds(86_400)).isExpired(expiringAt(expiresAt))).isTrue();
	}

	@Test
	void anAccountRegisteredInTheDemoStillExpiresAfterTheDemoIsSwitchedOff() {
		assertThat(policy(false, NOW).isExpired(expiringAt(LocalDateTime.parse("2026-12-01T00:00:00")))).isTrue();
	}

	@Test
	void isUtcWhateverTheClocksZone() {
		Clock tokyo = Clock.fixed(NOW, ZoneId.of("Asia/Tokyo"));
		AccountExpiryPolicy policy = new AccountExpiryPolicy(new PublicDemoSettings(true, false, false, false), tokyo);
		assertThat(policy.now()).isEqualTo(LocalDateTime.parse("2026-12-31T23:59:59.999999"));
		assertThat(AccountExpiryPolicy.toInstant(policy.now())).isEqualTo(Instant.parse("2026-12-31T23:59:59.999999Z"));
	}

}
