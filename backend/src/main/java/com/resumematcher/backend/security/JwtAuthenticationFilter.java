package com.resumematcher.backend.security;

import java.io.IOException;
import java.util.List;
import java.util.Map;
import java.util.Optional;

import com.fasterxml.jackson.databind.ObjectMapper;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Parses a Bearer JWT if present and populates the SecurityContext with the
 * authenticated user id - unless the token has been logged out, or its
 * account has been deleted or has expired (public demo), in which case it's
 * treated exactly like an
 * expired or malformed one (SecurityContext left empty). Otherwise never
 * rejects a request itself - which endpoints require authentication is
 * SecurityConfiguration's job, not this filter's.
 *
 * <p>The account check is what ends every session of a deleted account at
 * once: there is no list of a user's tokens to revoke, so each request asks
 * whether the token's account still exists ({@link AccountExistenceCheck}).
 *
 * <p>The one exception: if a validly signed token's revocation status, or
 * whether its account still exists, can't be determined (the database is
 * unreachable), the request is answered with 503 right here. Failing closed -
 * a token that might have been logged out, or whose account might be gone, is
 * never treated as valid - but as 503 rather than 401, so the client sees a
 * temporary outage instead of being told its session ended.
 *
 * <p>Not a {@code @Component}: registered explicitly inside SecurityConfiguration's
 * filter chain instead, matching how RateLimitingFilter avoids @WebMvcTest slice
 * auto-discovery pulling in a dependency the slice doesn't provide.
 */
public class JwtAuthenticationFilter extends OncePerRequestFilter {

	private static final Logger log = LoggerFactory.getLogger(JwtAuthenticationFilter.class);

	private static final String BEARER_PREFIX = "Bearer ";
	private static final String UNAVAILABLE_MESSAGE =
			"Authentication is temporarily unavailable. Please try again shortly.";

	private final ObjectMapper objectMapper = new ObjectMapper();

	private final JwtService jwtService;
	private final TokenRevocationService tokenRevocationService;
	private final AccountExistenceCheck accountExistenceCheck;

	public JwtAuthenticationFilter(JwtService jwtService, TokenRevocationService tokenRevocationService,
			AccountExistenceCheck accountExistenceCheck) {
		this.jwtService = jwtService;
		this.tokenRevocationService = tokenRevocationService;
		this.accountExistenceCheck = accountExistenceCheck;
	}

	@Override
	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response,
			FilterChain filterChain) throws ServletException, IOException {
		String header = request.getHeader("Authorization");

		if (header != null && header.startsWith(BEARER_PREFIX)) {
			String token = header.substring(BEARER_PREFIX.length());
			Optional<JwtClaims> claims = jwtService.validateAndGetClaims(token);
			if (claims.isPresent()) {
				boolean revoked;
				try {
					revoked = tokenRevocationService.isRevoked(claims.get());
				} catch (RevocationStatusUnavailableException e) {
					// Cause class only: never the token, and no SQL or stack trace.
					log.warn("Rejecting request: token revocation status could not be determined ({})",
							e.getCause() != null ? e.getCause().getClass().getSimpleName() : "unknown");
					writeUnavailable(response);
					return;
				}
				if (!revoked) {
					boolean accountActive;
					try {
						accountActive = accountExistenceCheck.isActive(claims.get().userId());
					} catch (AccountStatusUnavailableException e) {
						// Cause class only, as above.
						log.warn("Rejecting request: whether the token's account exists could not be determined ({})",
								e.getCause() != null ? e.getCause().getClass().getSimpleName() : "unknown");
						writeUnavailable(response);
						return;
					}
					if (accountActive) {
						SecurityContextHolder.getContext().setAuthentication(
								new UsernamePasswordAuthenticationToken(claims.get().userId(), null, List.of()));
					}
				}
			}
		}

		filterChain.doFilter(request, response);
	}

	private void writeUnavailable(HttpServletResponse response) throws IOException {
		response.setStatus(HttpStatus.SERVICE_UNAVAILABLE.value());
		response.setContentType(MediaType.APPLICATION_JSON_VALUE);
		response.getWriter().write(objectMapper.writeValueAsString(Map.of("error", UNAVAILABLE_MESSAGE)));
	}

}
