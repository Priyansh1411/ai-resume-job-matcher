package com.resumematcher.backend.dto;

public record AnalysisRequest(
		@JobDescriptionText
		String jobDescription
) {
}
