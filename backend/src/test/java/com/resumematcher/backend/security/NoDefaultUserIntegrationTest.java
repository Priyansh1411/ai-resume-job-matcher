package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Base64;

import com.resumematcher.backend.ResumeMatcherBackendApplication;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.RealHttpTestClient;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.system.CapturedOutput;
import org.springframework.boot.test.system.OutputCaptureExtension;
import org.springframework.context.ConfigurableApplicationContext;
import org.springframework.security.core.userdetails.UserDetailsService;

/**
 * Spring Boot's fallback in-memory user (random password, logged at startup)
 * is not created, and nothing accepts username/password credentials outside
 * the JSON login endpoint. Starts its own application instance so the
 * startup log can be checked.
 */
@ExtendWith(OutputCaptureExtension.class)
class NoDefaultUserIntegrationTest extends AbstractMySqlIntegrationTest {

	@Test
	void noGeneratedUserOrPasswordAndBasicAuthIsNotAccepted(CapturedOutput output) {
		String[] args = datasourceProperties().entrySet().stream()
				.map(entry -> "--" + entry.getKey() + "=" + entry.getValue())
				.toArray(String[]::new);
		String[] allArgs = java.util.stream.Stream.concat(java.util.Arrays.stream(args),
				java.util.stream.Stream.of("--server.port=0")).toArray(String[]::new);

		try (ConfigurableApplicationContext context =
				new SpringApplicationBuilder(ResumeMatcherBackendApplication.class).run(allArgs)) {
			assertThat(context.getBeansOfType(UserDetailsService.class)).isEmpty();
			assertThat(output.getAll()).doesNotContain("Using generated security password");

			RealHttpTestClient client = new RealHttpTestClient(
					Integer.parseInt(context.getEnvironment().getProperty("local.server.port")));
			String basic = "Basic " + Base64.getEncoder()
					.encodeToString("user:not-a-real-password".getBytes(StandardCharsets.UTF_8));
			assertThat(client.get("/api/resumes/any-id/profile", "Authorization", basic).status()).isEqualTo(401);
			assertThat(client.get("/actuator/prometheus", "Authorization", basic).status()).isEqualTo(401);
		}
	}

}
