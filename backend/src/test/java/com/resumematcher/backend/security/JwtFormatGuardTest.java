package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The shape checks alone. Signatures are irrelevant here: the guard runs
 * before any verification, so the tokens below carry placeholder signatures.
 */
class JwtFormatGuardTest {

	private static final String PAYLOAD = b64("{\"sub\":\"user-1\",\"jti\":\"t-1\",\"exp\":4102444800}");
	private static final String SIGNATURE = "c2lnbmF0dXJl";

	private static String b64(String json) {
		return Base64.getUrlEncoder().withoutPadding().encodeToString(json.getBytes(StandardCharsets.UTF_8));
	}

	private static String token(String headerJson) {
		return b64(headerJson) + "." + PAYLOAD + "." + SIGNATURE;
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"{\"alg\":\"HS256\"}",
			"{\"alg\":\"HS384\"}",
			"{\"alg\":\"HS512\"}",
			"{\"typ\":\"JWT\",\"alg\":\"HS512\"}",
			"{ \"alg\" : \"HS512\" , \"typ\" : \"JWT\" }",
	})
	void acceptsTheHeadersThisServiceIssuesOrCouldIssue(String header) {
		assertThat(JwtFormatGuard.isAcceptable(token(header))).isTrue();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			// compression, encryption, critical extensions, other keys
			"{\"alg\":\"HS512\",\"zip\":\"DEF\"}",
			"{\"alg\":\"HS512\",\"enc\":\"A256GCM\"}",
			"{\"alg\":\"dir\",\"enc\":\"A256GCM\"}",
			"{\"alg\":\"HS512\",\"crit\":[\"exp\"]}",
			"{\"alg\":\"HS512\",\"kid\":\"other\"}",
			"{\"alg\":\"HS512\",\"jku\":\"https://attacker.test/keys\"}",
			"{\"alg\":\"HS512\",\"jwk\":{\"kty\":\"oct\",\"k\":\"AA\"}}",
			"{\"alg\":\"HS512\",\"x5u\":\"https://attacker.test/cert\"}",
			"{\"alg\":\"HS512\",\"x5c\":[\"MIIB\"]}",
			"{\"alg\":\"HS512\",\"b64\":false}",
			"{\"alg\":\"HS512\",\"cty\":\"JWT\"}",
			// algorithms this service never uses
			"{\"alg\":\"none\"}",
			"{\"alg\":\"RS256\"}",
			"{\"alg\":\"ES256\"}",
			"{\"alg\":\"hs512\"}",
			"{\"alg\":\"\"}",
			"{\"typ\":\"JWT\"}",
			"{\"alg\":512}",
			"{\"alg\":[\"HS512\"]}",
			"{\"alg\":null}",
			// unexpected types and malformed JSON
			"{\"alg\":\"HS512\",\"typ\":\"JOSE+JSON\"}",
			"{\"alg\":\"HS512\",\"typ\":7}",
			"{\"alg\":\"HS512\",\"alg\":\"none\"}",
			"{\"alg\":\"HS256\",\"alg\":\"HS512\"}",
			"[\"alg\",\"HS512\"]",
			"\"HS512\"",
			"{\"alg\":\"HS512\"",
			"{\"alg\":\"HS512\"} trailing",
			"{}",
			"",
	})
	void rejectsEverythingElseInTheHeader(String header) {
		assertThat(JwtFormatGuard.isAcceptable(token(header))).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {
			"",
			".",
			"..",
			"abc",
			"abc.def",
			"a.b.c.d",
			"a.b.c.d.e",
			".payload.signature",
	})
	void rejectsTokensWithoutExactlyThreeNonEmptySegments(String raw) {
		assertThat(JwtFormatGuard.isAcceptable(raw)).isFalse();
	}

	@Test
	void rejectsAFiveSegmentJweEvenWithAnAcceptableLookingHeader() {
		String header = b64("{\"alg\":\"HS512\"}");
		assertThat(JwtFormatGuard.isAcceptable(header + ".key.iv." + PAYLOAD + ".tag")).isFalse();
	}

	@Test
	void rejectsAnUnsecuredTokenWithAnEmptySignature() {
		assertThat(JwtFormatGuard.isAcceptable(b64("{\"alg\":\"HS512\"}") + "." + PAYLOAD + ".")).isFalse();
	}

	@Test
	void rejectsAnEmptyPayload() {
		assertThat(JwtFormatGuard.isAcceptable(b64("{\"alg\":\"HS512\"}") + ".." + SIGNATURE)).isFalse();
	}

	@ParameterizedTest
	@ValueSource(strings = {"=", "+", "/", " ", "\t", "\n", "%", "é", "\u0000"})
	void rejectsCharactersOutsideTheBase64UrlAlphabet(String bad) {
		String header = b64("{\"alg\":\"HS512\"}");
		assertThat(JwtFormatGuard.isAcceptable(header + bad + "." + PAYLOAD + "." + SIGNATURE)).isFalse();
		assertThat(JwtFormatGuard.isAcceptable(header + "." + PAYLOAD + bad + "." + SIGNATURE)).isFalse();
		assertThat(JwtFormatGuard.isAcceptable(header + "." + PAYLOAD + "." + SIGNATURE + bad)).isFalse();
	}

	@Test
	void rejectsAHeaderSegmentThatIsNotBase64UrlDecodable() {
		// One leftover character can't encode a whole byte.
		assertThat(JwtFormatGuard.isAcceptable(b64("{\"alg\":\"HS512\"}") + "A." + PAYLOAD + "." + SIGNATURE))
				.isFalse();
	}

	@Test
	void rejectsNullAndOversizedTokensWithoutLookingFurther() {
		assertThat(JwtFormatGuard.isAcceptable(null)).isFalse();

		String header = b64("{\"alg\":\"HS512\"}");
		String atLimit = header + "." + "A".repeat(JwtFormatGuard.MAX_TOKEN_LENGTH - header.length() - 2 - 4)
				+ "." + "AAAA";
		assertThat(atLimit).hasSize(JwtFormatGuard.MAX_TOKEN_LENGTH);
		assertThat(JwtFormatGuard.isAcceptable(atLimit)).isTrue();
		assertThat(JwtFormatGuard.isAcceptable(atLimit + "A")).isFalse();
		assertThat(JwtFormatGuard.isAcceptable("A".repeat(1_000_000) + "." + PAYLOAD + "." + SIGNATURE)).isFalse();
	}

	@Test
	void rejectsAnOversizedOrDeeplyNestedHeader() {
		String padded = "{\"alg\":\"HS512\",\"typ\":\"" + "J".repeat(JwtFormatGuard.MAX_HEADER_SEGMENT_LENGTH) + "\"}";
		assertThat(JwtFormatGuard.isAcceptable(token(padded))).isFalse();
		assertThat(JwtFormatGuard.isAcceptable(token("{\"alg\":\"HS512\",\"typ\":{\"a\":{\"b\":{}}}}"))).isFalse();
	}

}
