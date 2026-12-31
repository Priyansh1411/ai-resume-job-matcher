package com.resumematcher.backend.controller;

import java.util.Map;

import com.resumematcher.backend.analysis.AnalysisDisabledException;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.ExternalAiConsentRequiredException;
import com.resumematcher.backend.analysis.ResumeAnalysisService;
import com.resumematcher.backend.demo.DemoInputPolicy;
import com.resumematcher.backend.dto.AnalysisRequest;
import com.resumematcher.backend.dto.ResumeAnalysisResponse;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.matching.ResumeNotReadyException;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import jakarta.validation.Valid;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.MethodArgumentNotValidException;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResumeAnalysisController {

	static final String DISABLED_MESSAGE = "AI analysis is not available on this server.";
	static final String CONSENT_REQUIRED_MESSAGE =
			"AI analysis sends your resume text to an external AI provider. Confirm that you agree first.";
	static final String UNAVAILABLE_MESSAGE = "AI analysis is temporarily unavailable. Please try again later.";

	private static final Logger log = LoggerFactory.getLogger(ResumeAnalysisController.class);

	private final ResumeAnalysisService resumeAnalysisService;
	private final DemoInputPolicy demoInputPolicy;

	public ResumeAnalysisController(ResumeAnalysisService resumeAnalysisService, DemoInputPolicy demoInputPolicy) {
		this.resumeAnalysisService = resumeAnalysisService;
		this.demoInputPolicy = demoInputPolicy;
	}

	@PostMapping("/api/resumes/{resumeId}/analysis")
	public ResponseEntity<ResumeAnalysisResponse> analyzeResume(@PathVariable String resumeId,
			@Valid @RequestBody AnalysisRequest request) {
		// The public demo refuses to start with analysis enabled; checked anyway.
		demoInputPolicy.requireAllowedJobDescription(request.jobDescription());
		ResumeAnalysisResponse response = resumeAnalysisService.analyze(resumeId, request.jobDescription(),
				request.consentGiven());
		return ResponseEntity.ok(response);
	}

	@ExceptionHandler(ResumeNotFoundException.class)
	public ResponseEntity<Map<String, String>> handleNotFound(ResumeNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
	}

	@ExceptionHandler(ResumeNotReadyException.class)
	public ResponseEntity<Map<String, String>> handleNotReady(ResumeNotReadyException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", ex.getMessage()));
	}

	// Both 503, but with fixed, generic messages: the exception's own message
	// is an internal diagnostic (which provider call failed, its HTTP status,
	// what was wrong with its response) that clients have no use for and that
	// would describe the AI integration to anyone probing it. The diagnostic is
	// logged instead, tagged with the request id (see RequestCorrelationFilter)
	// that the client also receives in X-Request-Id.
	@ExceptionHandler(AnalysisDisabledException.class)
	public ResponseEntity<Map<String, String>> handleDisabled(AnalysisDisabledException ex) {
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", DISABLED_MESSAGE));
	}

	@ExceptionHandler(ExternalAiConsentRequiredException.class)
	public ResponseEntity<Map<String, String>> handleConsentRequired(ExternalAiConsentRequiredException ex) {
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", CONSENT_REQUIRED_MESSAGE));
	}

	@ExceptionHandler(AnalysisUnavailableException.class)
	public ResponseEntity<Map<String, String>> handleUnavailable(AnalysisUnavailableException ex) {
		log.warn("AI analysis unavailable: {}", ex.getMessage());
		return ResponseEntity.status(HttpStatus.SERVICE_UNAVAILABLE).body(Map.of("error", UNAVAILABLE_MESSAGE));
	}

	@ExceptionHandler(ResumeAccessDeniedException.class)
	public ResponseEntity<Map<String, String>> handleAccessDenied(ResumeAccessDeniedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", ex.getMessage()));
	}

	@ExceptionHandler(MethodArgumentNotValidException.class)
	public ResponseEntity<Map<String, String>> handleValidationError(MethodArgumentNotValidException ex) {
		String message = ex.getBindingResult().getFieldErrors().stream()
				.findFirst()
				.map(error -> error.getDefaultMessage())
				.orElse("Invalid request");
		return ResponseEntity.status(HttpStatus.BAD_REQUEST).body(Map.of("error", message));
	}

}
