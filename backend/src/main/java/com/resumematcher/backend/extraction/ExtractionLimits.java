package com.resumematcher.backend.extraction;

/**
 * The resource limits applied to every uploaded document, and the fixed
 * messages a rejected document gets. docs/deployment.md explains each value.
 *
 * <p>All limits are far above what a resume needs (typically 1 to 3 pages,
 * 3,000 to 10,000 characters, a DOCX of a few dozen parts) and far below what
 * would strain a small single VM.
 */
public final class ExtractionLimits {

	/** About five times a long resume; text extraction cost grows with pages. */
	public static final int MAX_PDF_PAGES = 20;

	/** About 15,000 words; also bounds the work of profile extraction and matching. */
	public static final int MAX_TEXT_CHARACTERS = 100_000;

	/**
	 * Memory PDFBox may use for decoded and scratch streams while reading one
	 * PDF. A compressed stream that decodes to more fails the document instead
	 * of exhausting the heap.
	 */
	public static final long PDF_MAX_STREAM_CACHE_BYTES = 32L * 1024 * 1024;

	/**
	 * Objects in one PDF. A resume has tens to a few thousand; checking every
	 * stream (below) parses each object, so their number is bounded first.
	 */
	public static final int PDF_MAX_OBJECTS = 20_000;

	/**
	 * Decoded bytes of any one non-image stream of a PDF (content, form, font,
	 * metadata). PDFBox reads some streams, such as embedded fonts, wholly into
	 * memory, so a small compressed stream that decodes to gigabytes would
	 * otherwise exhaust the heap.
	 */
	public static final long PDF_MAX_STREAM_BYTES = 16L * 1024 * 1024;

	/** Decoded bytes of all non-image streams of a PDF together. */
	public static final long PDF_MAX_TOTAL_STREAM_BYTES = 48L * 1024 * 1024;

	/** A DOCX resume has a few dozen parts; this allows many embedded images. */
	public static final int DOCX_MAX_ENTRIES = 300;

	/** All parts together, once decompressed (embedded images dominate). */
	public static final long DOCX_MAX_UNCOMPRESSED_BYTES = 30L * 1024 * 1024;

	/** One part, once decompressed. */
	public static final long DOCX_MAX_ENTRY_BYTES = 20L * 1024 * 1024;

	/**
	 * One XML part, once decompressed. POI parses XML into an in-memory tree
	 * that, measured for markup made of tiny elements, takes about 58 bytes
	 * of heap per byte of XML (about 290 MiB for 5 MiB), so XML is limited much
	 * more tightly than images. A resume's main part is typically well under
	 * 1 MiB; 100,000 characters of heavily formatted text fit in about 3 MiB.
	 */
	public static final long DOCX_MAX_XML_ENTRY_BYTES = 3L * 1024 * 1024;

	/**
	 * All XML parts together, once decompressed - what bounds the parse's
	 * memory: about 300 MiB of heap at worst (see above).
	 */
	public static final long DOCX_MAX_XML_TOTAL_BYTES = 5L * 1024 * 1024;

	/** How far into a PDF its header may start (as PDF readers tolerate). */
	static final int PDF_HEADER_SEARCH_BYTES = 1024;

	public static final String CONTENT_MISMATCH = "The file's content does not match its type. "
			+ "Upload a PDF or DOCX document.";
	public static final String ENCRYPTED = "Password-protected or encrypted documents are not supported. "
			+ "Remove the protection and upload it again.";
	public static final String LEGACY_OR_PROTECTED_WORD = "Password-protected Word documents and the old .doc "
			+ "format are not supported. Save it as an unprotected .docx file and upload it again.";
	public static final String TOO_MANY_PAGES = "The document has more than " + MAX_PDF_PAGES
			+ " pages, which is more than a resume needs.";
	public static final String TOO_MUCH_TEXT = "The document contains more than 100,000 characters of text, "
			+ "which is more than a resume needs.";
	public static final String TOO_LARGE_UNPACKED = "The document is too large once unpacked.";
	public static final String TOO_COMPLEX = "The document is too complex to process.";
	public static final String TOO_SLOW = "The document took too long to process.";

	private ExtractionLimits() {
	}

}
