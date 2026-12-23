package com.resumematcher.backend;

import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.boot.security.autoconfigure.UserDetailsServiceAutoConfiguration;

/**
 * {@link UserDetailsServiceAutoConfiguration} is excluded: with no
 * UserDetailsService of its own, Spring Boot would otherwise create an
 * in-memory "user" account with a random password and log that password at
 * startup ("Using generated security password"). Nothing here could ever use
 * it - authentication is JWT-only (JwtAuthenticationFilter), with no form
 * login or HTTP Basic configured - so it was just an unused credential sitting
 * in memory and in the logs.
 */
@SpringBootApplication(exclude = UserDetailsServiceAutoConfiguration.class)
public class ResumeMatcherBackendApplication {

	public static void main(String[] args) {
		SpringApplication.run(ResumeMatcherBackendApplication.class, args);
	}

}
