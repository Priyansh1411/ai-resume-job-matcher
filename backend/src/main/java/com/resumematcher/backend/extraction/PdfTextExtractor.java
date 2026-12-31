package com.resumematcher.backend.extraction;

import java.io.IOException;
import java.io.InputStream;
import java.io.Writer;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.apache.pdfbox.Loader;
import org.apache.pdfbox.contentstream.operator.Operator;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSBase;
import org.apache.pdfbox.cos.COSDocument;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.cos.COSObjectKey;
import org.apache.pdfbox.cos.COSStream;
import org.apache.pdfbox.io.MemoryUsageSetting;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.encryption.InvalidPasswordException;
import org.apache.pdfbox.text.PDFTextStripper;
import org.springframework.stereotype.Component;

/**
 * Text of a PDF, within {@link ExtractionLimits}. Before any text is
 * extracted, a document is rejected if it is encrypted, has too many pages or
 * objects, or if any of its non-image streams decodes to more than the
 * limits - checked by decoding each through a small buffer, keeping nothing,
 * so a compression bomb costs at most the limit's worth of work. Extraction
 * then stops as soon as the text exceeds
 * {@link ExtractionLimits#MAX_TEXT_CHARACTERS}, and at the deadline.
 */
@Component
public class PdfTextExtractor implements TextExtractor {

	/** How many content-stream operators run between two deadline checks. */
	private static final int OPERATORS_PER_DEADLINE_CHECK = 256;

	// Filters meant only for images. Text extraction never decodes an image
	// XObject (it draws nothing), so the stream check skips those; any other
	// stream - page content, a form - that declares one of these filters would
	// be decoded as an image when its content is read, which the byte count
	// can't bound (a small JPEG can declare a gigapixel raster), so such a
	// document is refused. Legitimate resumes don't have them.
	private static final Set<COSName> IMAGE_ONLY_FILTERS = Set.of(COSName.DCT_DECODE, COSName.DCT_DECODE_ABBREVIATION,
			COSName.JPX_DECODE, COSName.JBIG2_DECODE, COSName.CCITTFAX_DECODE,
			COSName.CCITTFAX_DECODE_ABBREVIATION);

	@Override
	public String extract(byte[] fileBytes, ParseDeadline deadline) {
		deadline.check();
		try (PDDocument document = Loader.loadPDF(fileBytes, "", null, null,
				MemoryUsageSetting.setupMainMemoryOnly(ExtractionLimits.PDF_MAX_STREAM_CACHE_BYTES).streamCache)) {
			if (document.isEncrypted()) {
				throw new DocumentRejectedException("encrypted", ExtractionLimits.ENCRYPTED);
			}
			if (document.getNumberOfPages() > ExtractionLimits.MAX_PDF_PAGES) {
				throw new DocumentRejectedException("too_many_pages", ExtractionLimits.TOO_MANY_PAGES);
			}
			checkStreams(document.getDocument(), deadline);
			deadline.check();
			BoundedTextWriter text = new BoundedTextWriter(ExtractionLimits.MAX_TEXT_CHARACTERS);
			new BoundedTextStripper(deadline).writeText(document, text);
			return text.toString();
		} catch (InvalidPasswordException e) {
			throw new DocumentRejectedException("encrypted", ExtractionLimits.ENCRYPTED);
		} catch (IOException e) {
			// Including PDFBox's "maximum allowed memory exceeded": a document
			// whose streams decode to more than the cache allows can't be read.
			throw new TextExtractionException("Unable to read PDF document", e);
		}
	}

	/**
	 * Decodes every stream the text extraction could decode, counting the
	 * bytes and keeping none of them, and rejects the document once one
	 * stream, or all together, exceed the limits.
	 */
	private static void checkStreams(COSDocument cosDocument, ParseDeadline deadline) throws IOException {
		Map<COSObjectKey, Long> xref = cosDocument.getXrefTable();
		if (xref.size() > ExtractionLimits.PDF_MAX_OBJECTS) {
			throw new DocumentRejectedException("too_complex", ExtractionLimits.TOO_COMPLEX);
		}
		byte[] buffer = new byte[64 * 1024];
		long total = 0;
		for (COSObjectKey key : xref.keySet()) {
			deadline.check();
			var object = cosDocument.getObjectFromPool(key);
			COSBase base = object == null ? null : object.getObject();
			if (!(base instanceof COSStream stream)
					|| COSName.IMAGE.equals(stream.getCOSName(COSName.SUBTYPE))) {
				continue;
			}
			if (hasImageOnlyFilter(stream)) {
				throw new DocumentRejectedException("too_complex", ExtractionLimits.TOO_COMPLEX);
			}
			long streamBytes = 0;
			try (InputStream decoded = stream.createInputStream()) {
				int read;
				while ((read = decoded.read(buffer)) > 0) {
					streamBytes += read;
					total += read;
					if (streamBytes > ExtractionLimits.PDF_MAX_STREAM_BYTES
							|| total > ExtractionLimits.PDF_MAX_TOTAL_STREAM_BYTES) {
						throw new DocumentRejectedException("too_large_unpacked",
								ExtractionLimits.TOO_LARGE_UNPACKED);
					}
					deadline.check();
				}
			}
		}
	}

	private static boolean hasImageOnlyFilter(COSStream stream) {
		COSBase filters = stream.getFilters();
		if (filters instanceof COSName name) {
			return IMAGE_ONLY_FILTERS.contains(name);
		}
		if (filters instanceof COSArray array) {
			for (COSBase filter : array) {
				if (filter instanceof COSName name && IMAGE_ONLY_FILTERS.contains(name)) {
					return true;
				}
			}
		}
		return false;
	}

	private static final class BoundedTextStripper extends PDFTextStripper {

		private final ParseDeadline deadline;
		private int operatorsSinceCheck;

		private BoundedTextStripper(ParseDeadline deadline) {
			this.deadline = deadline;
			setEndPage(ExtractionLimits.MAX_PDF_PAGES);
		}

		@Override
		protected void startPage(PDPage page) throws IOException {
			deadline.check();
			super.startPage(page);
		}

		@Override
		protected void processOperator(Operator operator, List<COSBase> operands) throws IOException {
			if (++operatorsSinceCheck >= OPERATORS_PER_DEADLINE_CHECK) {
				operatorsSinceCheck = 0;
				deadline.check();
			}
			super.processOperator(operator, operands);
		}

	}

	/**
	 * Collects the text and rejects the document as soon as it is over the
	 * limit, rather than after building all of it.
	 */
	static final class BoundedTextWriter extends Writer {

		private final StringBuilder text = new StringBuilder();
		private final int maxCharacters;

		BoundedTextWriter(int maxCharacters) {
			this.maxCharacters = maxCharacters;
		}

		@Override
		public void write(char[] buffer, int offset, int length) {
			if ((long) text.length() + length > maxCharacters) {
				throw new DocumentRejectedException("too_much_text", ExtractionLimits.TOO_MUCH_TEXT);
			}
			text.append(buffer, offset, length);
		}

		@Override
		public void write(String string, int offset, int length) {
			if ((long) text.length() + length > maxCharacters) {
				throw new DocumentRejectedException("too_much_text", ExtractionLimits.TOO_MUCH_TEXT);
			}
			text.append(string, offset, offset + length);
		}

		@Override
		public void flush() {
		}

		@Override
		public void close() {
		}

		@Override
		public String toString() {
			return text.toString();
		}

	}

}
