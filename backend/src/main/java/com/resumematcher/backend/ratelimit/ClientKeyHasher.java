package com.resumematcher.backend.ratelimit;

import java.nio.charset.StandardCharsets;
import java.security.GeneralSecurityException;
import java.security.SecureRandom;
import java.util.Base64;

import javax.crypto.Mac;
import javax.crypto.spec.SecretKeySpec;

/**
 * Turns a client identifier (an IP address, account id or normalised email,
 * with its prefix) into the opaque key the rate limiter stores instead.
 *
 * <p>An HMAC-SHA256 under a random key generated when the backend starts and
 * never stored or logged. So the limiter's memory holds no email address, IP
 * address or account id. A stored key can't be reversed, and without the
 * process's own key it can't even be confirmed by guessing candidates (as a
 * plain hash of an email or IPv4 address could be). The key, and with it
 * every stored value, is gone when the process stops.
 *
 * <p>Truncated to 128 bits: collisions between distinct clients are
 * negligible at the at most tens of thousands of entries a tier holds, and a
 * collision could only make two clients share a budget, never exceed one.
 */
final class ClientKeyHasher {

	private static final String ALGORITHM = "HmacSHA256";
	private static final int OUTPUT_BYTES = 16;

	private final SecretKeySpec key;
	private final ThreadLocal<Mac> macs;

	ClientKeyHasher() {
		byte[] secret = new byte[32];
		new SecureRandom().nextBytes(secret);
		this.key = new SecretKeySpec(secret, ALGORITHM);
		this.macs = ThreadLocal.withInitial(this::newMac);
	}

	String hash(String clientIdentifier) {
		byte[] digest = macs.get().doFinal(clientIdentifier.getBytes(StandardCharsets.UTF_8));
		return Base64.getUrlEncoder().withoutPadding().encodeToString(java.util.Arrays.copyOf(digest, OUTPUT_BYTES));
	}

	private Mac newMac() {
		try {
			Mac mac = Mac.getInstance(ALGORITHM);
			mac.init(key);
			return mac;
		} catch (GeneralSecurityException e) {
			throw new IllegalStateException("HmacSHA256 is unavailable", e);
		}
	}

}
