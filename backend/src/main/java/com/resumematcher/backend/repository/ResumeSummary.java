package com.resumematcher.backend.repository;

import java.time.LocalDateTime;

import com.resumematcher.backend.entity.ProcessingStatus;

/**
 * The listing columns of a resume - deliberately without the extracted text,
 * so listing never loads (or could leak) resume contents, and without the
 * owner id, which callers already know.
 */
public record ResumeSummary(
		String id,
		String originalFilename,
		String contentType,
		Long fileSizeBytes,
		ProcessingStatus processingStatus,
		LocalDateTime createdAt
) {
}
