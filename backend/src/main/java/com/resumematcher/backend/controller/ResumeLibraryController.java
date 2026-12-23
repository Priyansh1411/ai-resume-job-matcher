package com.resumematcher.backend.controller;

import java.util.Map;

import com.resumematcher.backend.dto.ResumeListResponse;
import com.resumematcher.backend.library.ResumeLibraryService;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

@RestController
public class ResumeLibraryController {

	private final ResumeLibraryService resumeLibraryService;

	public ResumeLibraryController(ResumeLibraryService resumeLibraryService) {
		this.resumeLibraryService = resumeLibraryService;
	}

	@GetMapping("/api/resumes")
	public ResponseEntity<ResumeListResponse> listResumes() {
		return ResponseEntity.ok(resumeLibraryService.listOwnResumes());
	}

	@DeleteMapping("/api/resumes/{resumeId}")
	public ResponseEntity<Void> deleteResume(@PathVariable String resumeId) {
		resumeLibraryService.deleteOwnResume(resumeId);
		return ResponseEntity.noContent().build();
	}

	@ExceptionHandler(ResumeNotFoundException.class)
	public ResponseEntity<Map<String, String>> handleNotFound(ResumeNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", ex.getMessage()));
	}

	@ExceptionHandler(ResumeAccessDeniedException.class)
	public ResponseEntity<Map<String, String>> handleAccessDenied(ResumeAccessDeniedException ex) {
		return ResponseEntity.status(HttpStatus.FORBIDDEN).body(Map.of("error", ex.getMessage()));
	}

}
