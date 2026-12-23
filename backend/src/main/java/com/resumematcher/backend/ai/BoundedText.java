package com.resumematcher.backend.ai;

import java.nio.charset.StandardCharsets;

/**
 * A document cut down, if necessary, to fit a provider input limit.
 *
 * <p>Selection is deterministic and documented: whole lines are kept from the
 * start of the document, in order, until the next line would not fit; a line
 * that alone exceeds the limit is cut at a character boundary. When anything
 * is left out, an explicit marker saying how much was omitted is appended, so
 * neither the model nor the user is led to believe the omitted part was read.
 * The stored document itself is never modified.
 *
 * @param text           what may be sent (including the omission marker)
 * @param truncated      whether anything was left out
 * @param originalChars  length of the document before bounding
 * @param includedChars  how many of its characters were kept
 */
public record BoundedText(String text, boolean truncated, int originalChars, int includedChars) {

	static final String MARKER_TEMPLATE = "\n[Truncated: the remaining %d characters were not included.]";

	/** Largest marker ever appended, in bytes (with a 10-digit count). */
	private static final int MARKER_RESERVE = MARKER_TEMPLATE.formatted(Integer.MAX_VALUE)
			.getBytes(StandardCharsets.UTF_8).length;

	public static BoundedText of(String text, long maxBytes) {
		String source = text == null ? "" : text;
		if (TokenEstimates.upperBound(source) <= maxBytes) {
			return new BoundedText(source, false, source.length(), source.length());
		}
		long available = Math.max(0, maxBytes - MARKER_RESERVE);
		StringBuilder kept = new StringBuilder();
		long usedBytes = 0;
		int index = 0;
		while (index < source.length()) {
			int lineEnd = source.indexOf('\n', index);
			int next = lineEnd < 0 ? source.length() : lineEnd + 1;
			String line = source.substring(index, next);
			long lineBytes = TokenEstimates.upperBound(line);
			if (usedBytes + lineBytes <= available) {
				kept.append(line);
				usedBytes += lineBytes;
				index = next;
				continue;
			}
			if (kept.isEmpty()) {
				// Nothing kept yet: cut the first line itself rather than send nothing.
				int offset = index;
				while (offset < next) {
					int codePoint = source.codePointAt(offset);
					long cpBytes = TokenEstimates.upperBound(new String(Character.toChars(codePoint)));
					if (usedBytes + cpBytes > available) {
						break;
					}
					kept.appendCodePoint(codePoint);
					usedBytes += cpBytes;
					offset += Character.charCount(codePoint);
				}
				index = offset;
			}
			break;
		}
		int includedChars = kept.length();
		String withMarker = kept + MARKER_TEMPLATE.formatted(source.length() - includedChars);
		return new BoundedText(withMarker, true, source.length(), includedChars);
	}

}
