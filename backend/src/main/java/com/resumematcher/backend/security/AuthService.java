package com.resumematcher.backend.security;

import java.util.Locale;

import com.resumematcher.backend.demo.AccountExpiryPolicy;
import com.resumematcher.backend.demo.ExpiredAccountService;
import com.resumematcher.backend.dto.AuthResponse;
import com.resumematcher.backend.entity.User;
import com.resumematcher.backend.ratelimit.RateLimitDecision;
import com.resumematcher.backend.ratelimit.RateLimiterService;
import com.resumematcher.backend.ratelimit.RateLimitTier;
import com.resumematcher.backend.repository.UserRepository;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;

@Service
public class AuthService {

	private static final String ACCOUNT_KEY_PREFIX = "account:";

	// A BCrypt hash of an arbitrary fixed string - never a real password, never
	// used to authenticate anyone. Compared against on the "email not found" path
	// in login() purely to burn the same CPU cost paid by a real password check,
	// so response time can't be used to tell "no such account" apart from "wrong
	// password" the way the response body already deliberately can't (see the
	// comment below). Without this, BCrypt's own deliberate slowness becomes a
	// timing side-channel: a fast reply means the email doesn't exist, a slow one
	// means it does.
	private static final String DUMMY_PASSWORD_HASH =
			"$2a$10$acfQKQOtYKRa9awgqrtBTuxhwEfw1WJ/5sHtQqdBPLbk6lYZGydna";

	private final UserRepository userRepository;
	private final PasswordEncoder passwordEncoder;
	private final JwtService jwtService;
	private final TokenRevocationService tokenRevocationService;
	private final RateLimiterService rateLimiterService;
	private final AccountExpiryPolicy accountExpiryPolicy;
	private final ExpiredAccountService expiredAccountService;

	public AuthService(UserRepository userRepository, PasswordEncoder passwordEncoder, JwtService jwtService,
			TokenRevocationService tokenRevocationService, RateLimiterService rateLimiterService,
			AccountExpiryPolicy accountExpiryPolicy, ExpiredAccountService expiredAccountService) {
		this.userRepository = userRepository;
		this.passwordEncoder = passwordEncoder;
		this.jwtService = jwtService;
		this.tokenRevocationService = tokenRevocationService;
		this.rateLimiterService = rateLimiterService;
		this.accountExpiryPolicy = accountExpiryPolicy;
		this.expiredAccountService = expiredAccountService;
	}

	public AuthResponse register(String email, String password) {
		User existing = userRepository.findByEmail(email).orElse(null);
		// An expired account (public demo) is gone as far as anyone can tell -
		// it can't sign in - so its email is free again: the old account and its
		// data are deleted before the new one is created. If the cleanup deleted
		// it first, the email is just as free.
		if (existing != null && !(accountExpiryPolicy.isExpired(existing)
				&& expiredAccountService.releaseEmailOfExpiredHolder(email))) {
			throw new DuplicateEmailException("An account with this email already exists");
		}

		User user = new User();
		user.setEmail(email);
		user.setPasswordHash(passwordEncoder.encode(password));
		// Seven days from now in the public demo, never otherwise; never extended.
		user.setExpiresAt(accountExpiryPolicy.expiryForNewAccount());
		User saved;
		try {
			saved = userRepository.save(user);
		} catch (DataIntegrityViolationException e) {
			// The findByEmail check above can't stop two concurrent registrations for
			// the same email from both passing it; the database's unique constraint
			// (uq_users_email) is what actually decides, and the loser lands here.
			// Re-check rather than assume, so an unrelated integrity failure is never
			// misreported as a duplicate account.
			if (userRepository.findByEmail(email).isPresent()) {
				throw new DuplicateEmailException("An account with this email already exists");
			}
			throw e;
		}

		return new AuthResponse(jwtService.generateToken(saved.getId()));
	}

	public AuthResponse login(String email, String password) {
		// Runs before any DB lookup or password hashing, and independently of the
		// existing per-IP AuthRateLimitingFilter budget: that one stops a single
		// source from flooding any account, this one stops many sources (e.g.
		// distributed across IPs) from flooding one specific account. Keyed on the
		// normalized email rather than the (not-yet-looked-up) user id so a request
		// against an unknown email is throttled identically to one against a real
		// account - never leaking which is which.
		RateLimitDecision decision = rateLimiterService.tryConsume(accountRateLimitKey(email),
				RateLimitTier.AUTH_LOGIN_PER_ACCOUNT);
		if (!decision.allowed()) {
			throw new RateLimitExceededException(decision.retryAfterSeconds());
		}

		// No account has a password over BCrypt's 72 bytes (see PasswordLimits),
		// and matches() would compare only the first 72. Refused before the
		// account is looked up, so the outcome and the cost (one BCrypt
		// comparison) are the same whether the email has an account or not.
		if (PasswordLimits.exceedsMaximumLength(password)) {
			passwordEncoder.matches("", DUMMY_PASSWORD_HASH);
			throw new InvalidCredentialsException("Invalid email or password");
		}

		User user = userRepository.findByEmail(email).orElse(null);
		if (user == null) {
			// Discarded - see DUMMY_PASSWORD_HASH's comment. Same error message and
			// code path as the "wrong password" case below either way; distinguishing
			// them in the response (or, without this, in response time) would let a
			// caller enumerate which emails have accounts.
			passwordEncoder.matches(password, DUMMY_PASSWORD_HASH);
			throw new InvalidCredentialsException("Invalid email or password");
		}

		if (!passwordEncoder.matches(password, user.getPasswordHash())) {
			throw new InvalidCredentialsException("Invalid email or password");
		}

		// Checked after the password, so an expired account costs the same one
		// BCrypt comparison and gets the same answer as an unknown email or a
		// wrong password: nothing tells a caller the account ever existed.
		if (accountExpiryPolicy.isExpired(user)) {
			throw new InvalidCredentialsException("Invalid email or password");
		}

		return new AuthResponse(jwtService.generateToken(user.getId()));
	}

	public void logout(JwtClaims claims) {
		tokenRevocationService.revoke(claims);
	}

	/**
	 * The per-account password-attempt budget's key. Shared by login and
	 * account deletion's password confirmation, so a stolen token can't be
	 * used to guess the password faster than login allows.
	 */
	static String accountRateLimitKey(String email) {
		return ACCOUNT_KEY_PREFIX + email.trim().toLowerCase(Locale.ROOT);
	}

}
