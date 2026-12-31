package com.resumematcher.backend.security;

import java.util.Base64;
import java.util.Map;
import java.util.Set;

import com.fasterxml.jackson.core.JsonFactory;
import com.fasterxml.jackson.core.StreamReadConstraints;
import com.fasterxml.jackson.core.StreamReadFeature;
import com.fasterxml.jackson.databind.DeserializationFeature;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.json.JsonMapper;

/**
 * Cheap checks on a bearer token's shape, run before the JWT library parses
 * it. Only a token of the one form this application issues passes: a compact
 * JWS ({@code header.payload.signature}) whose header holds an HMAC
 * {@code alg} and nothing else but an optional {@code typ}.
 *
 * <p>So a token asking for compression ({@code zip}) or encryption
 * ({@code enc}, five segments), naming another key ({@code kid}, {@code jku},
 * {@code jwk}, {@code x5u}, {@code x5c}), marking parameters critical
 * ({@code crit}), unsigned ({@code alg: none}) or simply oversized never
 * reaches the library at all. This is defence in depth for Dependabot alert #9
 * (unbounded decompression in JJWT &lt;= 0.13.0, see docs/deployment.md); the
 * parser itself is also configured without compression or decryption
 * ({@link JwtService}). Passing this guard proves nothing about the token:
 * the signature, issuer, expiry, revocation and account checks all still
 * follow.
 */
final class JwtFormatGuard {

	/**
	 * Tokens this service signs are about 250 to 450 characters (a 100-character
	 * issuer, a UUID subject and id, HS512's 86-character signature at most).
	 */
	static final int MAX_TOKEN_LENGTH = 1024;

	/** {"typ":"JWT","alg":"HS512"} is 36 characters encoded; this leaves room, not much more. */
	static final int MAX_HEADER_SEGMENT_LENGTH = 128;

	private static final Set<String> ALLOWED_ALGORITHMS = Set.of("HS256", "HS384", "HS512");
	private static final Set<String> ALLOWED_HEADER_NAMES = Set.of("alg", "typ");

	// Strict about duplicate names (which value would the library see?) and
	// trailing content, and bounded: the header can't be nested or hold long
	// strings.
	private static final ObjectMapper HEADER_READER = JsonMapper.builder(JsonFactory.builder()
					.streamReadConstraints(StreamReadConstraints.builder()
							.maxNestingDepth(2)
							.maxStringLength(MAX_HEADER_SEGMENT_LENGTH)
							.build())
					.build())
			.enable(StreamReadFeature.STRICT_DUPLICATE_DETECTION)
			.enable(DeserializationFeature.FAIL_ON_TRAILING_TOKENS)
			.build();

	private JwtFormatGuard() {
	}

	static boolean isAcceptable(String token) {
		if (token == null || token.isEmpty() || token.length() > MAX_TOKEN_LENGTH) {
			return false;
		}
		int firstDot = token.indexOf('.');
		int secondDot = firstDot < 0 ? -1 : token.indexOf('.', firstDot + 1);
		if (firstDot <= 0 || secondDot < 0 || token.indexOf('.', secondDot + 1) >= 0) {
			return false; // not exactly three segments: a JWE has five
		}
		String header = token.substring(0, firstDot);
		String payload = token.substring(firstDot + 1, secondDot);
		String signature = token.substring(secondDot + 1);
		if (payload.isEmpty() || signature.isEmpty() // an empty signature is an unsecured JWT
				|| !isBase64Url(header) || !isBase64Url(payload) || !isBase64Url(signature)
				|| header.length() > MAX_HEADER_SEGMENT_LENGTH) {
			return false;
		}
		return isAcceptableHeader(header);
	}

	private static boolean isAcceptableHeader(String encodedHeader) {
		JsonNode header;
		try {
			byte[] json = Base64.getUrlDecoder().decode(encodedHeader);
			header = HEADER_READER.readTree(json);
		} catch (Exception e) {
			return false; // not base64url-decodable, not JSON, a duplicate name, too deep
		}
		if (header == null || !header.isObject()) {
			return false;
		}
		for (Map.Entry<String, JsonNode> field : header.properties()) {
			if (!ALLOWED_HEADER_NAMES.contains(field.getKey()) || !field.getValue().isTextual()) {
				return false;
			}
		}
		JsonNode alg = header.get("alg");
		if (alg == null || !ALLOWED_ALGORITHMS.contains(alg.asText())) {
			return false;
		}
		JsonNode typ = header.get("typ");
		return typ == null || "JWT".equals(typ.asText());
	}

	private static boolean isBase64Url(String segment) {
		for (int i = 0; i < segment.length(); i++) {
			char c = segment.charAt(i);
			boolean allowed = (c >= 'A' && c <= 'Z') || (c >= 'a' && c <= 'z') || (c >= '0' && c <= '9')
					|| c == '-' || c == '_';
			if (!allowed) {
				return false; // includes '=' padding, '+', '/', whitespace
			}
		}
		return true;
	}

}
