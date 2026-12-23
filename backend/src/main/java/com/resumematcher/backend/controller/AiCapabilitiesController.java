package com.resumematcher.backend.controller;

import java.util.Map;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Tells the frontend which optional external-AI features this server has
 * turned on, so it can ask for consent only where it matters and otherwise
 * offer keyword matching alone. Discloses nothing beyond the two switches.
 */
@RestController
public class AiCapabilitiesController {

	private final boolean semanticMatchingEnabled;
	private final boolean analysisEnabled;

	public AiCapabilitiesController(
			@Value("${matching.semantic.enabled:false}") boolean semanticMatchingEnabled,
			@Value("${analysis.enabled:false}") boolean analysisEnabled) {
		this.semanticMatchingEnabled = semanticMatchingEnabled;
		this.analysisEnabled = analysisEnabled;
	}

	@GetMapping("/api/ai/capabilities")
	public ResponseEntity<Map<String, Boolean>> capabilities() {
		return ResponseEntity.ok(Map.of(
				"semanticMatchingAvailable", semanticMatchingEnabled,
				"aiAnalysisAvailable", analysisEnabled));
	}

}
