package com.resumematcher.backend.security;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Date;
import java.util.Optional;
import java.util.UUID;

import io.jsonwebtoken.Claims;
import io.jsonwebtoken.JwtException;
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

	public Optional<JwtClaims> validateAndGetClaims(String token) {
		try {
			Claims claims = Jwts.parser()
					.verifyWith(signingKey)
					.build()
					.parseSignedClaims(token)
					.getPayload();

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
		}
	}

}
