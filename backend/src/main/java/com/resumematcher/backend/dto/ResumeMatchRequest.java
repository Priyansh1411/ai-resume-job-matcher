package com.resumematcher.backend.dto;

public record ResumeMatchRequest(
		@JobDescriptionText
		String jobDescription
) {
}
