package com.resumematcher.backend.dto;

import com.resumematcher.backend.entity.ProcessingStatus;

/**
 * One of the caller's resumes as listed: what identifies it to its owner, never
 * its contents. {@code uploadedAt} is an ISO-8601 instant in UTC.
 */
public record ResumeListItemResponse(
		String id,
		String originalFilename,
		String contentType,
		Long fileSizeBytes,
		ProcessingStatus processingStatus,
		String uploadedAt
) {
}
