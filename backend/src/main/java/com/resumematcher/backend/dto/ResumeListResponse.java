package com.resumematcher.backend.dto;

import java.util.List;

/**
 * The caller's resumes, newest first: at most {@code limit} of them, out of
 * {@code totalCount} in all.
 */
public record ResumeListResponse(
		List<ResumeListItemResponse> resumes,
		long totalCount,
		int limit
) {
}
