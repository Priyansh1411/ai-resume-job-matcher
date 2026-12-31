package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Date;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.security.Keys;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.springframework.dao.DataAccessResourceFailureException;
import org.springframework.mock.web.MockFilterChain;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.security.core.context.SecurityContextHolder;

class JwtAuthenticationFilterTest {

	private final JwtService jwtService = new JwtService("test-only-jwt-signing-secret-must-be-at-least-32-bytes", 24);
	private final InMemoryRevokedTokenStore revokedTokenStore = new InMemoryRevokedTokenStore();
	private final TokenRevocationService tokenRevocationService = InMemoryRevokedTokenStore.service(revokedTokenStore);
	// Accounts deleted so far; every other account exists. Set to fail when
	// accountCheckFailure is non-null, as an unreachable database would.
	private final Set<String> deletedAccounts = new HashSet<>();
	private RuntimeException accountCheckFailure;
	private int accountChecks;
	private final AccountExistenceCheck accountExistenceCheck = userId -> {
		accountChecks++;
		if (accountCheckFailure != null) {
			throw accountCheckFailure;
		}
		return !deletedAccounts.contains(userId);
	};
	private final JwtAuthenticationFilter filter =
			new JwtAuthenticationFilter(jwtService, tokenRevocationService, accountExistenceCheck);

	@AfterEach
	void clearSecurityContext() {
		SecurityContextHolder.clearContext();
	}

	@Test
	void populatesTheSecurityContextWhenTheBearerTokenIsValid() throws Exception {
		String token = jwtService.generateToken("user-1");
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + token);

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo("user-1");
	}

	@Test
	void leavesTheSecurityContextEmptyWhenNoAuthorizationHeaderIsPresent() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void leavesTheSecurityContextEmptyWhenTheTokenIsInvalid() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer not-a-real-token");

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void doesNotRejectTheRequestEvenWithAnInvalidToken() throws Exception {
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer not-a-real-token");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		// This filter only ever populates the context; it never blocks a request
		// itself, so an untouched default response status proves the chain
		// continued normally.
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@Test
	void leavesTheSecurityContextEmptyWhenTheTokenHasBeenRevoked() throws Exception {
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();
		tokenRevocationService.revoke(claims);

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + token);

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void doesNotRejectTheRequestEvenWithARevokedToken() throws Exception {
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();
		tokenRevocationService.revoke(claims);

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + token);
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		// Same reasoning as the invalid-token case above: this filter never blocks a
		// request itself - a revoked token just leaves the context unauthenticated,
		// same as an expired or malformed one, and SecurityConfiguration is what
		// actually turns that into a 401 for endpoints that require it.
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@Test
	void populatesTheSecurityContextForATokenThatHasNotBeenRevoked() throws Exception {
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();

		// A different token's id is revoked - must not affect this one.
		tokenRevocationService.revoke(
				new JwtClaims(claims.userId(), "some-other-token-id", claims.issuer(), claims.expiresAt()));

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + token);

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo("user-1");
	}

	@Test
	void rejectsADifferentlyEncodedCopyOfARevokedToken() throws Exception {
		// Revocation is keyed on the verified jti, not on the serialized token:
		// re-signing the very same claims with a different (equally valid) header
		// produces a different token string, which must be rejected all the same.
		// (This used to add a "kid" header as well; JwtFormatGuard now refuses
		// any header but alg and typ before revocation is even consulted - see
		// aKidHeaderIsRefusedBeforeTheRevocationCheck - so "typ" alone is the
		// re-encoding that still reaches the revocation check.)
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();
		tokenRevocationService.revoke(claims);

		String reEncoded = Jwts.builder()
				.header().add(Map.of("typ", "JWT")).and()
				.issuer(claims.issuer())
				.subject(claims.userId())
				.id(claims.tokenId())
				.issuedAt(new Date())
				.expiration(Date.from(claims.expiresAt()))
				.signWith(Keys.hmacShaKeyFor(
						"test-only-jwt-signing-secret-must-be-at-least-32-bytes".getBytes(StandardCharsets.UTF_8)))
				.compact();
		assertThat(reEncoded).isNotEqualTo(token);
		assertThat(jwtService.validateAndGetClaims(reEncoded)).isPresent();

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + reEncoded);

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void aKidHeaderIsRefusedBeforeTheRevocationCheck() throws Exception {
		// The variant the test above used to send: validly signed, but with a
		// header this service never issues. It is now turned away by the format
		// guard, without a revocation lookup, whether or not it was revoked.
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();
		String withKid = Jwts.builder()
				.header().add(Map.of("typ", "JWT", "kid", "re-encoded")).and()
				.issuer(claims.issuer())
				.subject(claims.userId())
				.id(claims.tokenId())
				.issuedAt(new Date())
				.expiration(Date.from(claims.expiresAt()))
				.signWith(Keys.hmacShaKeyFor(
						"test-only-jwt-signing-secret-must-be-at-least-32-bytes".getBytes(StandardCharsets.UTF_8)))
				.compact();
		assertThat(jwtService.validateAndGetClaims(withKid)).isEmpty();

		// A store lookup would now fail the request with 503; a 200 with an
		// empty security context shows none happened.
		revokedTokenStore.failWith(new DataAccessResourceFailureException("database unreachable"));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + withKid);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(chain.getRequest()).isNotNull();
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		assertThat(accountChecks).isZero();
	}

	@Test
	void answers503AndStopsTheChainWhenTheRevocationStatusCannotBeDetermined() throws Exception {
		String token = jwtService.generateToken("user-1");
		revokedTokenStore.failWith(new DataAccessResourceFailureException("database unreachable"));

		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer " + token);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		// Fails closed: never authenticated, the request goes no further, and the
		// client is told it's a temporary outage - not that its session ended.
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(503);
		assertThat(response.getContentType()).startsWith("application/json");
		assertThat(response.getContentAsString())
				.isEqualTo("{\"error\":\"Authentication is temporarily unavailable. Please try again shortly.\"}");
		assertThat(response.getContentAsString()).doesNotContain("database unreachable");
	}

	@Test
	void anInvalidTokenIsRejectedWithoutConsultingTheRevocationStore() throws Exception {
		revokedTokenStore.failWith(new DataAccessResourceFailureException("database unreachable"));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes/r1/profile");
		request.addHeader("Authorization", "Bearer not-a-real-token");
		MockHttpServletResponse response = new MockHttpServletResponse();

		filter.doFilter(request, response, new MockFilterChain());

		// Only validly signed tokens ever reach the store, so an outage can't be
		// triggered (or probed) with garbage tokens: the chain just continues
		// unauthenticated, as for any invalid token.
		assertThat(response.getStatus()).isEqualTo(200);
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
	}

	@Test
	void leavesTheSecurityContextEmptyWhenTheTokensAccountHasBeenDeleted() throws Exception {
		String token = jwtService.generateToken("user-1");
		deletedAccounts.add("user-1");
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes");
		request.addHeader("Authorization", "Bearer " + token);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		// Treated exactly like a revoked token: unauthenticated, and the chain
		// continues, so SecurityConfiguration answers 401 where it's required.
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		assertThat(chain.getRequest()).isNotNull();
		assertThat(response.getStatus()).isEqualTo(200);
	}

	@Test
	void anotherAccountsDeletionDoesNotAffectThisToken() throws Exception {
		String token = jwtService.generateToken("user-1");
		deletedAccounts.add("user-2");
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes");
		request.addHeader("Authorization", "Bearer " + token);

		filter.doFilter(request, new MockHttpServletResponse(), new MockFilterChain());

		assertThat(SecurityContextHolder.getContext().getAuthentication().getPrincipal()).isEqualTo("user-1");
	}

	@Test
	void answers503AndStopsTheChainWhenWhetherTheAccountExistsCannotBeDetermined() throws Exception {
		String token = jwtService.generateToken("user-1");
		accountCheckFailure = new AccountStatusUnavailableException("lookup failed",
				new DataAccessResourceFailureException("database unreachable"));
		MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes");
		request.addHeader("Authorization", "Bearer " + token);
		MockHttpServletResponse response = new MockHttpServletResponse();
		MockFilterChain chain = new MockFilterChain();

		filter.doFilter(request, response, chain);

		// Fails closed, as for an unknown revocation status: a token whose account
		// may be gone is never treated as valid.
		assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		assertThat(chain.getRequest()).isNull();
		assertThat(response.getStatus()).isEqualTo(503);
		assertThat(response.getContentAsString())
				.isEqualTo("{\"error\":\"Authentication is temporarily unavailable. Please try again shortly.\"}");
		assertThat(response.getContentAsString()).doesNotContain("database unreachable");
	}

	@Test
	void aRevokedOrInvalidTokenNeverReachesTheAccountCheck() throws Exception {
		String revoked = jwtService.generateToken("user-1");
		tokenRevocationService.revoke(jwtService.validateAndGetClaims(revoked).orElseThrow());
		accountCheckFailure = new AccountStatusUnavailableException("lookup failed",
				new DataAccessResourceFailureException("database unreachable"));

		for (String token : new String[] { revoked, "not-a-real-token" }) {
			MockHttpServletRequest request = new MockHttpServletRequest("GET", "/api/resumes");
			request.addHeader("Authorization", "Bearer " + token);
			MockHttpServletResponse response = new MockHttpServletResponse();

			filter.doFilter(request, response, new MockFilterChain());

			assertThat(response.getStatus()).isEqualTo(200);
			assertThat(SecurityContextHolder.getContext().getAuthentication()).isNull();
		}
		assertThat(accountChecks).isZero();
	}

}
