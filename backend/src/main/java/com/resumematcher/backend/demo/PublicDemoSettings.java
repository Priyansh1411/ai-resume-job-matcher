package com.resumematcher.backend.demo;

import java.time.Duration;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The public demo mode ({@code public-demo.enabled}, off by default): accounts
 * expire seven days after registration and are then deleted with their data,
 * and resumes and job descriptions can only be chosen from synthetic samples
 * (see docs/privacy.md, "Public demo mode").
 *
 * <p>The mode refuses to start together with anything that sends text to an
 * external AI provider, or with the live-evaluation environment: a public
 * demo runs keyword matching only.
 */
@Component
public class PublicDemoSettings {

	/** How long an account registered in the demo lasts. Fixed, not configurable. */
	public static final Duration RETENTION = Duration.ofDays(7);

	private final boolean enabled;

	public PublicDemoSettings(
			@Value("${public-demo.enabled:false}") boolean enabled,
			@Value("${analysis.enabled:false}") boolean analysisEnabled,
			@Value("${matching.semantic.enabled:false}") boolean semanticMatchingEnabled,
			@Value("${ai.live-evaluation:false}") boolean liveEvaluation) {
		if (enabled && (analysisEnabled || semanticMatchingEnabled || liveEvaluation)) {
			throw new IllegalStateException("public-demo.enabled=true requires analysis.enabled, "
					+ "matching.semantic.enabled and ai.live-evaluation to be false: the public demo never "
					+ "sends text to an AI provider");
		}
		this.enabled = enabled;
	}

	public boolean isEnabled() {
		return enabled;
	}

}
