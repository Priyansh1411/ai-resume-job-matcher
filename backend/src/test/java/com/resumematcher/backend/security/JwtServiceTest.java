package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import javax.crypto.SecretKey;
import org.junit.jupiter.api.Test;

class JwtServiceTest {

	private static final String SECRET = "test-only-jwt-signing-secret-must-be-at-least-32-bytes";

	private final JwtService jwtService = new JwtService(SECRET, 24);

	@Test
	void generatesATokenThatValidatesBackToTheSameUserId() {
		String token = jwtService.generateToken("user-1");

		Optional<JwtClaims> claims = jwtService.validateAndGetClaims(token);

		assertThat(claims).isPresent();
		assertThat(claims.get().userId()).isEqualTo("user-1");
	}

	@Test
	void generatesADifferentTokenIdForEveryToken() {
		String first = jwtService.generateToken("user-1");
		String second = jwtService.generateToken("user-1");

		String firstTokenId = jwtService.validateAndGetClaims(first).get().tokenId();
		String secondTokenId = jwtService.validateAndGetClaims(second).get().tokenId();

		assertThat(firstTokenId).isNotBlank();
		assertThat(secondTokenId).isNotBlank();
		assertThat(firstTokenId).isNotEqualTo(secondTokenId);
	}

	@Test
	void claimsExpirationMatchesTheTokensActualExpiration() {
		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		Date issuedAt = new Date();
		Date expiration = new Date(issuedAt.getTime() + 60_000);
		String token = Jwts.builder()
				.subject("user-1")
				.id("fixed-token-id")
				.issuedAt(issuedAt)
				.expiration(expiration)
				.signWith(key)
				.compact();

		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();

		assertThat(claims.tokenId()).isEqualTo("fixed-token-id");
		// The JWT "exp" claim is a NumericDate (RFC 7519 §2) - whole seconds, no
		// milliseconds - so it round-trips through encode/decode truncated to the
		// second even though the Date built above still carries millisecond precision.
		assertThat(claims.expiresAt()).isEqualTo(expiration.toInstant().truncatedTo(ChronoUnit.SECONDS));
	}

	@Test
	void rejectsAMalformedToken() {
		Optional<JwtClaims> claims = jwtService.validateAndGetClaims("not-a-real-token");

		assertThat(claims).isEmpty();
	}

	@Test
	void rejectsATokenSignedWithADifferentSecret() {
		JwtService otherService = new JwtService("a-completely-different-signing-secret-32-bytes-plus", 24);
		String token = otherService.generateToken("user-1");

		Optional<JwtClaims> claims = jwtService.validateAndGetClaims(token);

		assertThat(claims).isEmpty();
	}

	@Test
	void rejectsAnExpiredToken() {
		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		Date past = new Date(System.currentTimeMillis() - 60_000);
		String expiredToken = Jwts.builder()
				.subject("user-1")
				.id("expired-token-id")
				.issuedAt(new Date(past.getTime() - 60_000))
				.expiration(past)
				.signWith(key)
				.compact();

		Optional<JwtClaims> claims = jwtService.validateAndGetClaims(expiredToken);

		assertThat(claims).isEmpty();
	}

	@Test
	void rejectsATokenWithNoTokenId() {
		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		Date issuedAt = new Date();
		String tokenWithoutId = Jwts.builder()
				.subject("user-1")
				.issuedAt(issuedAt)
				.expiration(new Date(issuedAt.getTime() + 60_000))
				.signWith(key)
				.compact();

		Optional<JwtClaims> claims = jwtService.validateAndGetClaims(tokenWithoutId);

		assertThat(claims).isEmpty();
	}

	@Test
	void signedTokensCarryTheConfiguredIssuer() {
		JwtService customIssuer = new JwtService(SECRET, 24, "custom-issuer");
		String token = customIssuer.generateToken("user-1");

		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		String issuerClaim = Jwts.parser().verifyWith(key).build().parseSignedClaims(token).getPayload().getIssuer();

		assertThat(issuerClaim).isEqualTo("custom-issuer");
		assertThat(customIssuer.validateAndGetClaims(token).orElseThrow().issuer()).isEqualTo("custom-issuer");
	}

	@Test
	void rejectsAValidlySignedTokenFromADifferentIssuer() {
		// Same signing key, different issuer - e.g. another environment that
		// (wrongly) shares the secret. Must not authenticate here.
		String token = new JwtService(SECRET, 24, "some-other-deployment").generateToken("user-1");

		assertThat(jwtService.validateAndGetClaims(token)).isEmpty();
	}

	@Test
	void acceptsALegacyTokenWithoutAnIssuerAndAttributesItToThisIssuer() {
		// Tokens signed before the "iss" claim was introduced stay valid until
		// their natural expiry instead of every session being logged out on upgrade.
		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		String legacyToken = Jwts.builder()
				.subject("user-1")
				.id("legacy-token-id")
				.issuedAt(new Date())
				.expiration(new Date(System.currentTimeMillis() + 60_000))
				.signWith(key)
				.compact();

		JwtClaims claims = jwtService.validateAndGetClaims(legacyToken).orElseThrow();

		assertThat(claims.issuer()).isEqualTo(JwtService.DEFAULT_ISSUER);
		assertThat(claims.tokenId()).isEqualTo("legacy-token-id");
	}

	@Test
	void rejectsATokenWhoseIdCouldNotBeStoredAsARevocation() {
		SecretKey key = Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
		String token = Jwts.builder()
				.issuer(JwtService.DEFAULT_ISSUER)
				.subject("user-1")
				.id("x".repeat(65))
				.expiration(new Date(System.currentTimeMillis() + 60_000))
				.signWith(key)
				.compact();

		assertThat(jwtService.validateAndGetClaims(token)).isEmpty();
	}


	// ---------------------------------------------------------------- P0-5 format and parser restrictions

	private static SecretKey key() {
		return Keys.hmacShaKeyFor(SECRET.getBytes(StandardCharsets.UTF_8));
	}

	private static io.jsonwebtoken.JwtBuilder validClaims() {
		Date now = new Date();
		return Jwts.builder()
				.issuer(JwtService.DEFAULT_ISSUER)
				.subject(UUID.randomUUID().toString())
				.id(UUID.randomUUID().toString())
				.issuedAt(now)
				.expiration(new Date(now.getTime() + 60_000));
	}

	@Test
	void aValidlySignedButCompressedTokenIsRejectedByTheGuardAndByTheParserAlone() {
		// Only the key holder can produce this; it shows the decompression path of
		// Dependabot alert #9 is closed even to them, by both layers.
		String compressed = validClaims().compressWith(Jwts.ZIP.DEF).signWith(key()).compact();
		assertThat(Jwts.parser().verifyWith(key()).build().parseSignedClaims(compressed).getPayload().getSubject())
				.as("the library's default parser would decompress and accept it")
				.isNotNull();

		assertThat(jwtService.validateAndGetClaims(compressed)).isEmpty();
		assertThat(jwtService.parseVerified(compressed)).isEmpty();
	}

	@Test
	void anEncryptedTokenIsRejectedByTheGuardAndByTheParserAlone() {
		SecretKey cek = Jwts.ENC.A256GCM.key().build();
		String jwe = validClaims().encryptWith(cek, Jwts.ENC.A256GCM).compact();
		assertThat(jwe.split("\\.")).hasSize(5);

		assertThat(jwtService.validateAndGetClaims(jwe)).isEmpty();
		assertThat(jwtService.parseVerified(jwe)).isEmpty();
	}

	@Test
	void anUnsecuredTokenIsRejected() {
		String unsecured = validClaims().compact();
		assertThat(unsecured).endsWith(".");

		assertThat(jwtService.validateAndGetClaims(unsecured)).isEmpty();
		assertThat(jwtService.parseVerified(unsecured)).isEmpty();
	}

	@Test
	void aCriticalHeaderIsRejectedByTheParserAlone() {
		String critical = validClaims().header().critical().add("exp").and().add("exp", 1).and()
				.signWith(key()).compact();

		assertThat(jwtService.validateAndGetClaims(critical)).isEmpty();
		assertThat(jwtService.parseVerified(critical)).isEmpty();
	}

	@Test
	void everyHmacAlgorithmTheKeyAllowsIsStillAccepted() {
		// Keys.hmacShaKeyFor picks the algorithm from the secret's length; the
		// restricted parser accepts all three so a longer or shorter configured
		// secret keeps working.
		String secret512 = "test-only-jwt-signing-secret-long-enough-for-hs512-at-64-bytes-x";
		assertThat(secret512.getBytes(StandardCharsets.UTF_8)).hasSize(64);
		JwtService service = new JwtService(secret512, 24);
		SecretKey key512 = Keys.hmacShaKeyFor(secret512.getBytes(StandardCharsets.UTF_8));
		for (var alg : java.util.List.of(Jwts.SIG.HS256, Jwts.SIG.HS384, Jwts.SIG.HS512)) {
			String token = validClaims().signWith(key512, alg).compact();
			assertThat(service.validateAndGetClaims(token)).as(alg.getId()).isPresent();
		}
		assertThat(jwtService.validateAndGetClaims(validClaims().signWith(key(), Jwts.SIG.HS256).compact()))
				.as("HS256 with the shorter test secret").isPresent();
	}

	@Test
	void theLargestTokenThisServiceCanIssueStaysWellWithinTheGuardsLengthLimit() {
		// The issuer may be up to 100 characters; each '€' takes 3 bytes in UTF-8.
		JwtService longestIssuer = new JwtService(SECRET, 24, "€".repeat(100));
		String token = longestIssuer.generateToken(UUID.randomUUID().toString());

		assertThat(token.length()).isLessThan(JwtFormatGuard.MAX_TOKEN_LENGTH * 3 / 4);
		assertThat(longestIssuer.validateAndGetClaims(token)).isPresent();
	}

	@Test
	void malformedInputOfAnyKindNeverThrows() {
		String[] inputs = {
				null, "", " ", ".", "..", "...", "Bearer x", "a.b.c", "\u0000.\u0000.\u0000",
				"eyJhbGciOiJIUzUxMiJ9.e30.", "eyJhbGciOiJIUzUxMiJ9.e30.AAAA",
				"eyJhbGciOiJIUzUxMiJ9.bm90LWpzb24.AAAA", "eyJhbGciOiJIUzUxMiJ9.W10.AAAA",
				"x".repeat(100_000)
		};
		for (String input : inputs) {
			assertThat(jwtService.validateAndGetClaims(input)).isEmpty();
		}
	}

}
