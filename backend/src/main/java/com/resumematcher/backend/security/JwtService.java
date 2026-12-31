package com.resumematcher.backend.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.JwtParser;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import javax.crypto.SecretKey;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

@Component
public class JwtService {

	public static final String DEFAULT_ISSUER = "resume-matcher-backend";

	// Bounds of the revoked_tokens columns (V6 migration). Tokens this service
	// signs always use a UUID jti and a UUID subject, so these only matter for a
	// token signed with a leaked key; rejecting it beats a failed revocation.
	private static final int MAX_TOKEN_ID_LENGTH = 64;
	private static final int MAX_SUBJECT_LENGTH = 64;

	private final SecretKey signingKey;
	private final JwtParser parser;
	private final Duration expiration;
	private final String issuer;

	public JwtService(String secret, long expirationHours) {
		this(secret, expirationHours, DEFAULT_ISSUER);
	}

	@Autowired
	public JwtService(
			@Value("${jwt.secret}") String secret,
			@Value("${jwt.expiration-hours:24}") long expirationHours,
			@Value("${jwt.issuer:" + DEFAULT_ISSUER + "}") String issuer) {
		if (issuer == null || issuer.isBlank() || issuer.length() > 100) {
			throw new IllegalArgumentException("jwt.issuer must be between 1 and 100 characters");
		}
		this.signingKey = Keys.hmacShaKeyFor(secret.getBytes(StandardCharsets.UTF_8));
		// Only what this service issues: an HMAC-signed JWS. No compression
		// (the code path of Dependabot alert #9, unbounded decompression in
		// JJWT <= 0.13.0, see docs/deployment.md), no encrypted JWE, no
		// unsecured tokens (off by default), no critical extensions (none
		// supported by default). JwtFormatGuard turns such tokens away before
		// they reach the parser at all; this is the second line.
		this.parser = Jwts.parser()
				.verifyWith(signingKey)
				.zip().clear().and()
				.enc().clear().and()
				.key().clear().and()
				.sig().clear().add(Jwts.SIG.HS256).add(Jwts.SIG.HS384).add(Jwts.SIG.HS512).and()
				.build();
		this.expiration = Duration.ofHours(expirationHours);
		this.issuer = issuer;
	}

	public String generateToken(String userId) {
		Date issuedAt = new Date();
		Date expiresAt = new Date(issuedAt.getTime() + expiration.toMillis());

		return Jwts.builder()
				.issuer(issuer)
				.subject(userId)
				.id(UUID.randomUUID().toString())
				.issuedAt(issuedAt)
				.expiration(expiresAt)
				.signWith(signingKey)
				.compact();
	}

	/**
	 * @return the claims of a token this service issued that is still valid, or
	 *         empty for anything else - including a token that is oversized,
	 *         malformed, compressed, encrypted or of an unexpected algorithm;
	 *         never an exception
	 */
	public Optional<JwtClaims> validateAndGetClaims(String token) {
		if (!JwtFormatGuard.isAcceptable(token)) {
			return Optional.empty();
		}
		return parseVerified(token);
	}

	/**
	 * The parser and claim checks alone, without {@link JwtFormatGuard} in
	 * front - package-private so tests can show the parser itself also refuses
	 * what the guard already turns away.
	 */
	Optional<JwtClaims> parseVerified(String token) {
		try {
			Claims claims = parser.parseSignedClaims(token).getPayload();

			String userId = claims.getSubject();
			String tokenId = claims.getId();
			if (userId == null || tokenId == null || userId.length() > MAX_SUBJECT_LENGTH
					|| tokenId.isBlank() || tokenId.length() > MAX_TOKEN_ID_LENGTH) {
				return Optional.empty();
			}

			// Tokens issued before the "iss" claim was added (it was introduced
			// together with durable revocation) carry none. They were signed with
			// this deployment's own key, so they are still accepted - attributed to
			// this issuer - until their natural expiry, rather than logging every
			// existing session out on upgrade. A token naming any other issuer is
			// rejected outright.
			String tokenIssuer = claims.getIssuer();
			if (tokenIssuer != null && !tokenIssuer.equals(issuer)) {
				return Optional.empty();
			}

			return Optional.of(new JwtClaims(userId, tokenId, issuer, claims.getExpiration().toInstant()));
		} catch (JwtException | IllegalArgumentException e) {
			return Optional.empty();
		} catch (RuntimeException e) {
			// Whatever else the library might throw for input it doesn't expect
			// is still a rejected token - an unauthenticated request, not a 500.
			return Optional.empty();
		}
	}

}
