package com.resumematcher.backend.extraction;

public interface TextExtractor {

	/**
	 * @throws DocumentRejectedException if the document must not be processed
	 *         at all (wrong content, encrypted, over a limit, too slow)
	 * @throws TextExtractionException if it is of the right kind but can't be read
	 */
	String extract(byte[] fileBytes, ParseDeadline deadline);

	default String extract(byte[] fileBytes) {
		return extract(fileBytes, ParseDeadline.none());
	}

}
