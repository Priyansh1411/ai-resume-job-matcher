package com.resumematcher.backend.ai;

import java.net.URI;
import java.util.Locale;
import java.util.Optional;

/**
 * Checks the configured provider key and base URL before anything is built
 * from them, so a bad value is refused with a fixed diagnostic instead of
 * reaching code whose own errors would quote it: the JDK's HTTP client, for
 * one, rejects a header value containing CR, LF or NUL with an exception
 * whose message contains the whole value - "Bearer " plus the key.
 *
 * <p>A key is surrounding whitespace (stripped, so a trailing newline from a
 * secret file or an environment variable is harmless) around one token of
 * printable, non-space ASCII. Anything else is malformed and never sent.
 */
public final class ProviderCredentials {

	/** Far longer than any provider key; a longer value is a configuration mistake. */
	static final int MAX_KEY_LENGTH = 4096;

	public enum Problem {
		MISSING, MALFORMED
	}

	private ProviderCredentials() {
	}

	/** The key exactly as it would be sent: surrounding whitespace removed. */
	public static String normalise(String raw) {
		return raw == null ? "" : raw.strip();
	}

	public static Optional<Problem> check(String raw) {
		String key = normalise(raw);
		if (key.isEmpty()) {
			return Optional.of(Problem.MISSING);
		}
		if (key.length() > MAX_KEY_LENGTH) {
			return Optional.of(Problem.MALFORMED);
		}
		for (int i = 0; i < key.length(); i++) {
			char c = key.charAt(i);
			if (c < 0x21 || c > 0x7E) {
				return Optional.of(Problem.MALFORMED);
			}
		}
		return Optional.empty();
	}

	/**
	 * Whether {@code baseUrl} is an absolute http(s) URL with a host, parsed
	 * here so that a malformed value never reaches {@link URI#create} later,
	 * whose exception would quote it.
	 */
	public static boolean isValidBaseUrl(String baseUrl) {
		try {
			URI uri = new URI(baseUrl);
			String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
			return (scheme.equals("http") || scheme.equals("https")) && uri.getHost() != null
					&& uri.getRawUserInfo() == null;
		} catch (java.net.URISyntaxException e) {
			return false;
		}
	}

}
