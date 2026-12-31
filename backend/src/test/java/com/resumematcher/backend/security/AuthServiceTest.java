package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import java.time.Clock;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.Optional;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.demo.ExpiredAccountService;
import com.resumematcher.backend.demo.PublicDemoSettings;
import com.resumematcher.backend.dto.AuthResponse;
import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.observability.RateLimitMetrics;
import com.resumematcher.backend.ratelimit.RateLimiterService;
import com.resumematcher.backend.repository.UserRepository;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;

@ExtendWith(MockitoExtension.class)
class AuthServiceTest {

	@Mock
	private UserRepository userRepository;

	private final PasswordEncoder passwordEncoder = new BCryptPasswordEncoder();
	private final JwtService jwtService = new JwtService("test-only-jwt-signing-secret-must-be-at-least-32-bytes", 24);
	private final TokenRevocationService tokenRevocationService =
			InMemoryRevokedTokenStore.service(new InMemoryRevokedTokenStore());
	// Generous enough that no existing test below (each logs in at most once or
	// twice for a given email) can ever collide with the per-account budget -
	// the dedicated throttling tests further down build their own
	// AuthService/RateLimiterService with a deliberately tight limit instead.
	private final RateLimiterService rateLimiterService =
			new RateLimiterService(true, 100, 100, 100, 100, 100, new RateLimitMetrics(new SimpleMeterRegistry()));

	@Mock
	private ExpiredAccountService expiredAccountService;

	// Fixed, so expiry boundaries are exact. Demo mode off unless a test says so.
	private static final Instant NOW = Instant.parse("2026-12-31T10:15:30.123456Z");
	private final AccountExpiryPolicy accountExpiryPolicy =
			new AccountExpiryPolicy(new PublicDemoSettings(false, false, false, false), Clock.fixed(NOW, ZoneOffset.UTC));

	private AuthService authService;

	@BeforeEach
	void setUp() {
		// Constructed here, not as a field initializer: @Mock fields are injected by
		// MockitoExtension after the test instance is created, so building authService
		// as a field initializer would capture a still-null userRepository.
		authService = new AuthService(userRepository, passwordEncoder, jwtService, tokenRevocationService,
				rateLimiterService, accountExpiryPolicy, expiredAccountService);
	}

	@Test
	void registersANewUserWithAHashedPasswordAndReturnsAToken() {
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
			User user = invocation.getArgument(0);
			user.setId("user-1");
			return user;
		});

		AuthResponse response = authService.register("jane@example.com", "correct-horse");

		assertThat(response.token()).isNotBlank();
		assertThat(jwtService.validateAndGetClaims(response.token()).map(JwtClaims::userId)).contains("user-1");

		ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
		verify(userRepository).save(savedUser.capture());
		assertThat(savedUser.getValue().getEmail()).isEqualTo("jane@example.com");
		assertThat(savedUser.getValue().getPasswordHash()).isNotEqualTo("correct-horse");
		assertThat(passwordEncoder.matches("correct-horse", savedUser.getValue().getPasswordHash())).isTrue();
	}

	@Test
	void rejectsRegistrationWhenTheEmailIsAlreadyTaken() {
		User existing = new User();
		existing.setEmail("jane@example.com");
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(existing));

		assertThatThrownBy(() -> authService.register("jane@example.com", "correct-horse"))
				.isInstanceOf(DuplicateEmailException.class);
	}

	@Test
	void reportsADuplicateEmailWhenAConcurrentRegistrationWinsTheUniqueConstraint() {
		// Both requests pass the up-front findByEmail check; the other one commits
		// first, so this save hits uq_users_email. Previously an unhandled 500.
		User winner = new User();
		winner.setEmail("jane@example.com");
		when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.empty())
				.thenReturn(Optional.of(winner));
		when(userRepository.save(any(User.class)))
				.thenThrow(new DataIntegrityViolationException("Duplicate entry for key 'users.uq_users_email'"));

		assertThatThrownBy(() -> authService.register("jane@example.com", "correct-horse"))
				.isInstanceOf(DuplicateEmailException.class)
				.hasMessage("An account with this email already exists");
	}

	@Test
	void rethrowsAnIntegrityViolationThatIsNotCausedByADuplicateEmail() {
		DataIntegrityViolationException unrelated = new DataIntegrityViolationException("some other constraint");
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.save(any(User.class))).thenThrow(unrelated);

		assertThatThrownBy(() -> authService.register("jane@example.com", "correct-horse"))
				.isSameAs(unrelated);
	}

	@Test
	void registersWithAPasswordOfExactlyTheBcrypt72ByteLimit() {
		// RegisterRequest rejects anything longer before it reaches here; this pins
		// the boundary itself, against the real encoder.
		String password = "p".repeat(72);
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
			User user = invocation.getArgument(0);
			user.setId("user-1");
			return user;
		});

		authService.register("jane@example.com", password);

		ArgumentCaptor<User> savedUser = ArgumentCaptor.forClass(User.class);
		verify(userRepository).save(savedUser.capture());
		assertThat(passwordEncoder.matches(password, savedUser.getValue().getPasswordHash())).isTrue();
	}

	@Test
	void logsInWithCorrectCredentialsAndReturnsAToken() {
		User user = new User();
		user.setId("user-1");
		user.setEmail("jane@example.com");
		user.setPasswordHash(passwordEncoder.encode("correct-horse"));
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(user));

		AuthResponse response = authService.login("jane@example.com", "correct-horse");

		assertThat(jwtService.validateAndGetClaims(response.token()).map(JwtClaims::userId)).contains("user-1");
	}

	@Test
	void rejectsLoginWithTheWrongPassword() {
		User user = new User();
		user.setId("user-1");
		user.setEmail("jane@example.com");
		user.setPasswordHash(passwordEncoder.encode("correct-horse"));
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.login("jane@example.com", "wrong-password"))
				.isInstanceOf(InvalidCredentialsException.class);
	}

	@Test
	void rejectsLoginWithAnUnknownEmailUsingTheSameErrorAsAWrongPassword() {
		when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> authService.login("nobody@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class)
				.hasMessage("Invalid email or password");
	}

	@Test
	void performsAPasswordComparisonEvenWhenTheEmailIsUnknown() {
		// Not a timing assertion (flaky in CI) - instead, a precise, non-flaky proof
		// of the actual guarantee the fix provides: a mocked encoder lets us verify
		// the comparison happens at all, rather than the unknown-email branch
		// returning immediately after the repository lookup with no comparable cost
		// paid. That's what closes the timing side-channel - see DUMMY_PASSWORD_HASH's
		// comment in AuthService.
		PasswordEncoder mockPasswordEncoder = mock(PasswordEncoder.class);
		AuthService serviceWithMockEncoder = new AuthService(userRepository, mockPasswordEncoder, jwtService,
				tokenRevocationService, rateLimiterService, accountExpiryPolicy,
				expiredAccountService);
		when(userRepository.findByEmail("nobody@example.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> serviceWithMockEncoder.login("nobody@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class);

		verify(mockPasswordEncoder).matches(eq("anything"), any());
	}

	@Test
	void theRealEncoderWouldAcceptALongerPasswordThatStartsWithTheRealOne() {
		// The behaviour login now guards against (next test): matches() compares
		// only the first 72 bytes, while encode() refuses anything longer.
		String password = "p".repeat(72);
		String hash = passwordEncoder.encode(password);

		assertThat(passwordEncoder.matches(password + "-anything-after-72-bytes", hash)).isTrue();
		assertThatThrownBy(() -> passwordEncoder.encode(password + "x"))
				.isInstanceOf(IllegalArgumentException.class);
	}

	@Test
	void rejectsALoginPasswordOverTheBcryptLimitEvenIfItsFirst72BytesAreCorrect() {
		String password = "p".repeat(72);
		User user = new User();
		user.setId("user-1");
		user.setEmail("jane@example.com");
		user.setPasswordHash(passwordEncoder.encode(password));
		org.mockito.Mockito.lenient().when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.of(user));

		assertThatThrownBy(() -> authService.login("jane@example.com", password + "x"))
				.isInstanceOf(InvalidCredentialsException.class)
				.hasMessage("Invalid email or password");
		// The exact-limit password still works.
		assertThat(authService.login("jane@example.com", password).token()).isNotBlank();
	}

	@Test
	void anOverLongLoginPasswordCostsOneComparisonAndThePerAccountBudgetWhetherOrNotTheAccountExists() {
		PasswordEncoder mockPasswordEncoder = mock(PasswordEncoder.class);
		AuthService serviceWithMockEncoder = new AuthService(userRepository, mockPasswordEncoder, jwtService,
				tokenRevocationService, rateLimiterService, accountExpiryPolicy,
				expiredAccountService);
		String tooLong = "é".repeat(37); // 74 bytes, 37 characters

		assertThatThrownBy(() -> serviceWithMockEncoder.login("nobody@example.com", tooLong))
				.isInstanceOf(InvalidCredentialsException.class)
				.hasMessage("Invalid email or password");

		verify(mockPasswordEncoder).matches(eq(""), any());
		org.mockito.Mockito.verifyNoInteractions(userRepository);

		AuthService throttled = authServiceWithLoginBudget(1);
		assertThatThrownBy(() -> throttled.login("jane@example.com", tooLong))
				.isInstanceOf(InvalidCredentialsException.class);
		assertThatThrownBy(() -> throttled.login("jane@example.com", "correct-horse"))
				.isInstanceOf(RateLimitExceededException.class);
	}

	@Test
	void logoutRevokesTheTokenSoItIsNoLongerValid() {
		String token = jwtService.generateToken("user-1");
		JwtClaims claims = jwtService.validateAndGetClaims(token).orElseThrow();
		assertThat(tokenRevocationService.isRevoked(claims)).isFalse();

		authService.logout(claims);

		assertThat(tokenRevocationService.isRevoked(claims)).isTrue();
	}

	@Test
	void exceedingThePerAccountLoginBudgetThrowsRateLimitExceeded() {
		AuthService throttledAuthService = authServiceWithLoginBudget(1);
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());

		// First attempt consumes the one-request budget - fails normally (unknown
		// email), not because of throttling.
		assertThatThrownBy(() -> throttledAuthService.login("jane@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class);

		// Second attempt against the same account, immediately after: the budget is
		// now exhausted, so this must be throttled before it ever reaches the
		// repository lookup - not just fail with the same "invalid credentials".
		assertThatThrownBy(() -> throttledAuthService.login("jane@example.com", "anything"))
				.isInstanceOf(RateLimitExceededException.class);
	}

	@Test
	void differentAccountsHaveIndependentPerAccountLoginBudgets() {
		AuthService throttledAuthService = authServiceWithLoginBudget(1);
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.findByEmail("nobody-else@example.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> throttledAuthService.login("jane@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class);

		// A different account's budget is untouched by the first account's use of
		// its own budget.
		assertThatThrownBy(() -> throttledAuthService.login("nobody-else@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class);
	}

	@Test
	void caseVariantEmailsShareTheSamePerAccountLoginBudget() {
		AuthService throttledAuthService = authServiceWithLoginBudget(1);
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());

		assertThatThrownBy(() -> throttledAuthService.login("jane@example.com", "anything"))
				.isInstanceOf(InvalidCredentialsException.class);

		// Same account, different capitalization - must not be treated as a fresh
		// budget, or the throttle would be trivially bypassable.
		assertThatThrownBy(() -> throttledAuthService.login("Jane@Example.com", "anything"))
				.isInstanceOf(RateLimitExceededException.class);
	}

	private AuthService demoAuthService(PasswordEncoder encoder) {
		AccountExpiryPolicy demoPolicy = new AccountExpiryPolicy(new PublicDemoSettings(true, false, false, false),
				Clock.fixed(NOW, ZoneOffset.UTC));
		return new AuthService(userRepository, encoder, jwtService, tokenRevocationService, rateLimiterService,
				demoPolicy, expiredAccountService);
	}

	private User existingUser(String email, LocalDateTime expiresAt) {
		User user = new User();
		user.setId("user-1");
		user.setEmail(email);
		user.setPasswordHash(passwordEncoder.encode("correct-horse-battery-staple"));
		user.setExpiresAt(expiresAt);
		return user;
	}

	private static LocalDateTime stored(Instant instant) {
		return LocalDateTime.ofInstant(instant, ZoneOffset.UTC);
	}

	@Test
	void aDemoRegistrationExpiresExactlySevenDaysLaterInUtc() {
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.save(any(User.class))).thenAnswer(invocation -> {
			User user = invocation.getArgument(0);
			user.setId("user-1");
			return user;
		});

		demoAuthService(passwordEncoder).register("jane@example.com", "correct-horse-battery-staple");

		ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
		verify(userRepository).save(saved.capture());
		assertThat(saved.getValue().getExpiresAt()).isEqualTo(stored(NOW.plus(PublicDemoSettings.RETENTION)));
		assertThat(saved.getValue().getExpiresAt()).isEqualTo(LocalDateTime.parse("2027-01-07T10:15:30.123456"));
	}

	@Test
	void aRegistrationOutsideTheDemoNeverExpires() {
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.empty());
		when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

		authService.register("jane@example.com", "correct-horse-battery-staple");

		ArgumentCaptor<User> saved = ArgumentCaptor.forClass(User.class);
		verify(userRepository).save(saved.capture());
		assertThat(saved.getValue().getExpiresAt()).isNull();
	}

	@Test
	void anAccountCanSignInUntilTheMicrosecondBeforeItExpiresAndNotFromThenOn() {
		when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.of(existingUser("jane@example.com", stored(NOW.plusNanos(1_000)))));
		String token = authService.login("jane@example.com", "correct-horse-battery-staple").token();
		assertThat(jwtService.validateAndGetClaims(token)).get().extracting(JwtClaims::userId).isEqualTo("user-1");

		when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.of(existingUser("jane@example.com", stored(NOW))));
		assertThatThrownBy(() -> authService.login("jane@example.com", "correct-horse-battery-staple"))
				.isInstanceOf(InvalidCredentialsException.class)
				.hasMessage("Invalid email or password");
	}

	@Test
	void anExpiredAccountCostsTheSameOneComparisonAsAWrongPassword() {
		PasswordEncoder mockPasswordEncoder = mock(PasswordEncoder.class);
		User expired = existingUser("jane@example.com", stored(NOW.minusSeconds(1)));
		when(userRepository.findByEmail("jane@example.com")).thenReturn(Optional.of(expired));
		when(mockPasswordEncoder.matches("correct-horse-battery-staple", expired.getPasswordHash())).thenReturn(true);

		assertThatThrownBy(() -> demoAuthService(mockPasswordEncoder).login("jane@example.com",
				"correct-horse-battery-staple"))
				.isInstanceOf(InvalidCredentialsException.class)
				.hasMessage("Invalid email or password");
		verify(mockPasswordEncoder).matches("correct-horse-battery-staple", expired.getPasswordHash());
	}

	@Test
	void registeringTheEmailOfAnExpiredAccountDeletesItFirst() {
		when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.of(existingUser("jane@example.com", stored(NOW))));
		when(expiredAccountService.releaseEmailOfExpiredHolder("jane@example.com")).thenReturn(true);
		when(userRepository.save(any(User.class))).thenAnswer(invocation -> invocation.getArgument(0));

		demoAuthService(passwordEncoder).register("jane@example.com", "another-password-entirely");

		verify(expiredAccountService).releaseEmailOfExpiredHolder("jane@example.com");
		verify(userRepository).save(any(User.class));
	}

	@Test
	void registeringTheEmailOfAnActiveAccountIsStillADuplicateAndDeletesNothing() {
		when(userRepository.findByEmail("jane@example.com"))
				.thenReturn(Optional.of(existingUser("jane@example.com", stored(NOW.plusSeconds(60)))));

		assertThatThrownBy(() -> demoAuthService(passwordEncoder).register("jane@example.com", "x".repeat(12)))
				.isInstanceOf(DuplicateEmailException.class);
		org.mockito.Mockito.verifyNoInteractions(expiredAccountService);
	}

	private AuthService authServiceWithLoginBudget(int perAccountRequestsPerMinute) {
		RateLimiterService throttledRateLimiterService = new RateLimiterService(true, 100, 100, 100, 100,
				perAccountRequestsPerMinute, new RateLimitMetrics(new SimpleMeterRegistry()));
		return new AuthService(userRepository, passwordEncoder, jwtService, tokenRevocationService,
				throttledRateLimiterService, accountExpiryPolicy, expiredAccountService);
	}

}
