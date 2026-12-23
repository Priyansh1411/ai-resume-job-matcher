package com.resumematcher.backend.testsupport;

import java.util.Map;

import jakarta.servlet.http.HttpServletRequest;
import org.springframework.boot.test.context.TestComponent;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Test-only endpoint reporting what the servlet container resolved for the
 * current request after Tomcat's valves ran - the same values
 * AuthRateLimitingFilter and the rest of the app see. Never part of the
 * application itself: only registered by tests that {@code @Import} it.
 */
@TestConfiguration(proxyBeanMethods = false)
public class RequestInfoEchoConfiguration {

	public static final String PATH = "/test-support/request-info";

	// Registered as a member class of this configuration when a test imports
	// it. @TestComponent keeps component scanning (this package is under the
	// application's base package) from also registering it in every context.
	@TestComponent
	@RestController
	static class RequestInfoEchoController {

		@GetMapping(PATH)
		Map<String, Object> requestInfo(HttpServletRequest request) {
			return Map.of(
					"remoteAddr", request.getRemoteAddr(),
					"serverName", request.getServerName(),
					"serverPort", request.getServerPort(),
					"scheme", request.getScheme(),
					"secure", request.isSecure());
		}

	}

}
