package com.resumematcher.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.junit.jupiter.api.Test;

class AiCapabilitiesControllerTest {

	@Test
	void reportsExactlyTheTwoSwitches() {
		assertThat(new AiCapabilitiesController(false, false).capabilities().getBody())
				.isEqualTo(Map.of("semanticMatchingAvailable", false, "aiAnalysisAvailable", false));
		assertThat(new AiCapabilitiesController(true, false).capabilities().getBody())
				.isEqualTo(Map.of("semanticMatchingAvailable", true, "aiAnalysisAvailable", false));
	}

}
