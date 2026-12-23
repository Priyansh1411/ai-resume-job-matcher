package com.resumematcher.backend.matching;

/** Which scoring path produced a match result - reported to the user as-is. */
public enum MatchingMode {

	/** Deterministic keyword/skill matching only; nothing left the server. */
	KEYWORD,

	/** Embedding similarity from the external AI provider was calculated. */
	SEMANTIC,

	/** Semantic matching was requested but unavailable, so the keyword result is shown. */
	KEYWORD_FALLBACK

}
