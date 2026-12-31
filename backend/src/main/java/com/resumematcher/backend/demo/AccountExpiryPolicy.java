package com.resumematcher.backend.demo;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.time.temporal.ChronoUnit;

import com.resumematcher.backend.entity.User;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Component;

/**
 * When accounts expire. All instants are UTC, truncated to microseconds - the
 * precision of {@code users.expires_at} - so what is compared in Java and in
 * SQL is exactly what is stored. An account is expired from its
 * {@code expires_at} instant on: at {@code expires_at - 1µs} it is active, at
 * {@code expires_at} it is not.
 */
@Component
public class AccountExpiryPolicy {

	private final PublicDemoSettings settings;
	private final Clock clock;

	@Autowired
	public AccountExpiryPolicy(PublicDemoSettings settings) {
		this(settings, Clock.systemUTC());
	}

	public AccountExpiryPolicy(PublicDemoSettings settings, Clock clock) {
		this.settings = settings;
		this.clock = clock;
	}

	/** Now, as stored in {@code users.expires_at}. */
	public LocalDateTime now() {
		return toStored(clock.instant());
	}

	/**
	 * The expiry for an account registered now: {@link PublicDemoSettings#RETENTION}
	 * from now in the public demo, otherwise none (null). Never extended later.
	 */
	public LocalDateTime expiryForNewAccount() {
		return settings.isEnabled() ? toStored(clock.instant().plus(PublicDemoSettings.RETENTION)) : null;
	}

	public boolean isExpired(User user) {
		return isExpiredAt(user, now());
	}

	public static boolean isExpiredAt(User user, LocalDateTime now) {
		return user.getExpiresAt() != null && !now.isBefore(user.getExpiresAt());
	}

	/** A stored expiry as an instant, for API responses. */
	public static Instant toInstant(LocalDateTime stored) {
		return stored == null ? null : stored.toInstant(ZoneOffset.UTC);
	}

	private static LocalDateTime toStored(Instant instant) {
		return LocalDateTime.ofInstant(instant.truncatedTo(ChronoUnit.MICROS), ZoneOffset.UTC);
	}

}
