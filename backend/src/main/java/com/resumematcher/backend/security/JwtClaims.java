package com.resumematcher.backend.security;

import java.time.Instant;

/**
 * Everything callers need out of a validated token in one parse.
 * {@code issuer}, {@code tokenId} and {@code expiresAt} exist to support
 * revocation: {@link JwtAuthenticationFilter} checks
 * {@link TokenRevocationService#isRevoked} by (issuer, tokenId), and
 * {@link AuthService#logout} records how long a revocation needs to matter.
 *
 * <p>{@code issuer} is always this deployment's configured issuer: tokens
 * carrying a different {@code iss} are rejected by {@link JwtService}, and
 * legacy tokens issued before the claim existed are attributed to it.
 */
public record JwtClaims(String userId, String tokenId, String issuer, Instant expiresAt) {
}
