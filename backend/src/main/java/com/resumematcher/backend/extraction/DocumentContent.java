package com.resumematcher.backend.extraction;

import java.nio.charset.StandardCharsets;

/**
 * Checks that a file's bytes are of the type its upload declared, before any
 * parser sees them. The declared content type comes from the client and
 * proves nothing; these are the formats' own signatures.
 *
 * <ul>
 * <li>PDF: the {@code %PDF-} header within the first 1,024 bytes (where PDF
 * readers accept it).</li>
 * <li>DOCX: a ZIP archive ({@code PK\x03\x04}). That it really is a Word
 * document (its {@code word/document.xml} part) is checked while
 * {@link DocxTextExtractor} scans the archive.</li>
 * </ul>
 */
public final class DocumentContent {

	public static final String PDF = "application/pdf";
	public static final String DOCX = "application/vnd.openxmlformats-officedocument.wordprocessingml.document";

	private static final byte[] PDF_HEADER = "%PDF-".getBytes(StandardCharsets.US_ASCII);
	private static final byte[] ZIP_LOCAL_FILE_HEADER = {0x50, 0x4B, 0x03, 0x04};
	// Compound File Binary (OLE2): legacy .doc, and password-protected .docx.
	private static final byte[] OLE2_HEADER = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1,
			0x1A, (byte) 0xE1};

	private DocumentContent() {
	}

	/**
	 * @throws DocumentRejectedException if the content isn't of the declared type
	 */
	public static void verify(byte[] bytes, String declaredContentType) {
		if (PDF.equals(declaredContentType)) {
			if (!containsWithin(bytes, PDF_HEADER, ExtractionLimits.PDF_HEADER_SEARCH_BYTES)) {
				throw new DocumentRejectedException("content_mismatch", ExtractionLimits.CONTENT_MISMATCH);
			}
			return;
		}
		if (DOCX.equals(declaredContentType)) {
			if (startsWith(bytes, OLE2_HEADER)) {
				throw new DocumentRejectedException("legacy_or_protected", ExtractionLimits.LEGACY_OR_PROTECTED_WORD);
			}
			if (!startsWith(bytes, ZIP_LOCAL_FILE_HEADER)) {
				throw new DocumentRejectedException("content_mismatch", ExtractionLimits.CONTENT_MISMATCH);
			}
			return;
		}
		throw new DocumentRejectedException("content_mismatch", ExtractionLimits.CONTENT_MISMATCH);
	}

	private static boolean startsWith(byte[] bytes, byte[] prefix) {
		if (bytes.length < prefix.length) {
			return false;
		}
		for (int i = 0; i < prefix.length; i++) {
			if (bytes[i] != prefix[i]) {
				return false;
			}
		}
		return true;
	}

	private static boolean containsWithin(byte[] bytes, byte[] needle, int window) {
		int last = Math.min(bytes.length, window) - needle.length;
		outer:
		for (int start = 0; start <= last; start++) {
			for (int i = 0; i < needle.length; i++) {
				if (bytes[start + i] != needle[i]) {
					continue outer;
				}
			}
			return true;
		}
		return false;
	}

}
