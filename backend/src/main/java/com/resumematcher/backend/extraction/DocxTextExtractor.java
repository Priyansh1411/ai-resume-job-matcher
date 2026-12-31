package com.resumematcher.backend.extraction;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;

import org.apache.commons.compress.archivers.zip.ZipArchiveEntry;
import org.apache.commons.compress.archivers.zip.ZipArchiveInputStream;
import org.apache.poi.openxml4j.util.ZipSecureFile;
import org.apache.poi.xwpf.extractor.XWPFWordExtractor;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.springframework.stereotype.Component;

/**
 * Text of a DOCX, within {@link ExtractionLimits}.
 *
 * <p>Before POI opens it, the archive is scanned once, decompressing every
 * part but keeping none of it, and counting the bytes actually produced -
 * not the sizes the archive claims - so a decompression bomb is rejected
 * after at most {@link ExtractionLimits#DOCX_MAX_UNCOMPRESSED_BYTES} of work.
 * The scan reads the archive with the same parser, configured the same way,
 * that POI then reads it with (commons-compress's streaming reader, as in
 * POI's {@code ZipHelper.openZipStream}), so the two can't see different
 * entries. It also requires the Word document part. POI's own archive limits
 * ({@link ZipSecureFile}) are set to the same values as a second line.
 */
@Component
public class DocxTextExtractor implements TextExtractor {

	private static final String MAIN_DOCUMENT_PART = "word/document.xml";
	private static final String CONTENT_TYPES_PART = "[Content_Types].xml";

	static {
		// Process-wide POI settings. This application reads Office files only here.
		ZipSecureFile.setMaxEntrySize(ExtractionLimits.DOCX_MAX_ENTRY_BYTES);
		ZipSecureFile.setMaxFileCount(ExtractionLimits.DOCX_MAX_ENTRIES);
	}

	@Override
	public String extract(byte[] fileBytes, ParseDeadline deadline) {
		scanArchive(fileBytes, deadline);
		deadline.check();
		String text;
		try (XWPFDocument document = new XWPFDocument(new ByteArrayInputStream(fileBytes));
				XWPFWordExtractor extractor = new XWPFWordExtractor(document)) {
			text = extractor.getText();
		} catch (DocumentRejectedException e) {
			throw e;
		} catch (Exception e) {
			throw new TextExtractionException("Unable to read DOCX document", e);
		}
		deadline.check();
		if (text != null && text.length() > ExtractionLimits.MAX_TEXT_CHARACTERS) {
			throw new DocumentRejectedException("too_much_text", ExtractionLimits.TOO_MUCH_TEXT);
		}
		return text;
	}

	private static void scanArchive(byte[] fileBytes, ParseDeadline deadline) {
		boolean hasMainDocument = false;
		boolean hasContentTypes = false;
		int entries = 0;
		long total = 0;
		long xmlTotal = 0;
		byte[] buffer = new byte[64 * 1024];
		try (ZipArchiveInputStream zip = new ZipArchiveInputStream(new ByteArrayInputStream(fileBytes),
				StandardCharsets.UTF_8.name(), false, true)) {
			ZipArchiveEntry entry;
			while ((entry = zip.getNextEntry()) != null) {
				deadline.check();
				if (++entries > ExtractionLimits.DOCX_MAX_ENTRIES) {
					throw tooLarge();
				}
				String name = entry.getName();
				boolean xml = isXml(name);
				long entryLimit = xml ? ExtractionLimits.DOCX_MAX_XML_ENTRY_BYTES : ExtractionLimits.DOCX_MAX_ENTRY_BYTES;
				long entryBytes = 0;
				int read;
				while ((read = zip.read(buffer)) > 0) {
					entryBytes += read;
					total += read;
					if (xml) {
						xmlTotal += read;
					}
					if (entryBytes > entryLimit || total > ExtractionLimits.DOCX_MAX_UNCOMPRESSED_BYTES
							|| xmlTotal > ExtractionLimits.DOCX_MAX_XML_TOTAL_BYTES) {
						throw tooLarge();
					}
					deadline.check();
				}
				hasMainDocument |= MAIN_DOCUMENT_PART.equals(name);
				hasContentTypes |= CONTENT_TYPES_PART.equals(name);
			}
		} catch (DocumentRejectedException e) {
			throw e;
		} catch (IOException | RuntimeException e) {
			// A ZIP signature but an unreadable archive: a damaged document.
			throw new TextExtractionException("Unable to read DOCX document", e);
		}
		if (entries == 0) {
			throw new TextExtractionException("Unable to read DOCX document");
		}
		if (!hasMainDocument || !hasContentTypes) {
			// A readable ZIP archive, but not a Word document (another archive or
			// Office format renamed).
			throw new DocumentRejectedException("content_mismatch", ExtractionLimits.CONTENT_MISMATCH);
		}
	}

	private static boolean isXml(String name) {
		String lower = name.toLowerCase(Locale.ROOT);
		return lower.endsWith(".xml") || lower.endsWith(".rels");
	}

	private static DocumentRejectedException tooLarge() {
		return new DocumentRejectedException("too_large_unpacked", ExtractionLimits.TOO_LARGE_UNPACKED);
	}

}
