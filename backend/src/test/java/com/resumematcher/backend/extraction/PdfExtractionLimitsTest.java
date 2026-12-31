package com.resumematcher.backend.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.Arrays;

import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.apache.pdfbox.cos.COSArray;
import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.common.PDStream;
import org.apache.pdfbox.pdmodel.encryption.AccessPermission;
import org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.pdfbox.pdmodel.graphics.image.JPEGFactory;
import org.apache.pdfbox.pdmodel.graphics.image.PDImageXObject;
import org.junit.jupiter.api.Test;

/** The limits of {@link PdfTextExtractor}, each against a crafted synthetic PDF. */
class PdfExtractionLimitsTest {

	private final PdfTextExtractor extractor = new PdfTextExtractor();

	private static ParseDeadline generous() {
		return ParseDeadline.at(System.nanoTime() + 60_000_000_000L);
	}

	private static byte[] pdfWithPages(int pages, int linesPerPage, String line) throws IOException {
		try (PDDocument document = new PDDocument()) {
			for (int p = 0; p < pages; p++) {
				PDPage page = new PDPage();
				document.addPage(page);
				try (PDPageContentStream content = new PDPageContentStream(document, page)) {
					content.beginText();
					content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 6);
					content.newLineAtOffset(10, 780);
					for (int l = 0; l < linesPerPage; l++) {
						content.showText(line);
						content.newLineAtOffset(0, -7);
					}
					content.endText();
				}
			}
			return save(document);
		}
	}

	private static byte[] save(PDDocument document) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		document.save(out);
		return out.toByteArray();
	}

	private static byte[] encrypted(String userPassword) throws IOException {
		byte[] plain = SyntheticDocuments.createSamplePdf("Jane Doe\nSkilled in Java.");
		try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(plain)) {
			StandardProtectionPolicy policy = new StandardProtectionPolicy("owner-secret", userPassword,
					new AccessPermission());
			policy.setEncryptionKeyLength(128);
			document.protect(policy);
			return save(document);
		}
	}

	/** A page whose content stream is {@code decodedBytes} of one byte, Flate-compressed. */
	private static byte[] flateBomb(long decodedBytes) throws IOException {
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage();
			document.addPage(page);
			PDStream stream = new PDStream(document);
			byte[] chunk = new byte[1 << 20];
			Arrays.fill(chunk, (byte) ' ');
			try (OutputStream out = stream.createOutputStream(COSName.FLATE_DECODE)) {
				for (long written = 0; written < decodedBytes; written += chunk.length) {
					out.write(chunk);
				}
			}
			page.setContents(stream);
			return save(document);
		}
	}

	@Test
	void rejectsAPdfThatNeedsAPassword() throws Exception {
		assertThatThrownBy(() -> extractor.extract(encrypted("user-secret"), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.ENCRYPTED);
	}

	@Test
	void rejectsAPdfEncryptedWithOnlyAnOwnerPasswordToo() throws Exception {
		// Opens without a password, but is still encrypted: refused all the same.
		assertThatThrownBy(() -> extractor.extract(encrypted(""), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.ENCRYPTED);
	}

	@Test
	void acceptsTheMaximumNumberOfPagesAndRejectsOneMore() throws Exception {
		assertThat(extractor.extract(pdfWithPages(ExtractionLimits.MAX_PDF_PAGES, 2, "Page text"), generous()))
				.contains("Page text");
		assertThatThrownBy(() -> extractor.extract(
				pdfWithPages(ExtractionLimits.MAX_PDF_PAGES + 1, 2, "Page text"), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_MANY_PAGES);
	}

	@Test
	void rejectsADocumentWithMoreTextThanTheLimitAsSoonAsItIsReached() throws Exception {
		String line = "x".repeat(150);
		// 20 pages x 40 lines x 150 characters = 120,000 characters.
		byte[] wordy = pdfWithPages(20, 40, line);

		assertThatThrownBy(() -> extractor.extract(wordy, generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_MUCH_TEXT);
		// Just under the limit still works: 20 x 30 x 150 = 90,000.
		assertThat(extractor.extract(pdfWithPages(20, 30, line), generous()).length())
				.isBetween(90_000, ExtractionLimits.MAX_TEXT_CHARACTERS);
	}

	@Test
	void rejectsACompressionBombBeforeExtractingAnything() throws Exception {
		byte[] bomb = flateBomb(64L << 20); // 64 MiB of content in about 64 KiB
		assertThat(bomb.length).isLessThan(200_000);

		long start = System.nanoTime();
		assertThatThrownBy(() -> extractor.extract(bomb, generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
		// Only the limit's worth was decoded, not the whole stream.
		assertThat((System.nanoTime() - start) / 1_000_000).isLessThan(5_000);
	}

	@Test
	void acceptsAStreamJustUnderTheLimit() throws Exception {
		byte[] large = flateBomb(ExtractionLimits.PDF_MAX_STREAM_BYTES - (1 << 20));
		// Whitespace only: readable, but there is no text in it.
		assertThat(extractor.extract(large, generous()).trim()).isEmpty();
	}

	@Test
	void acceptsAResumeWithAJpegPhoto() throws Exception {
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage();
			document.addPage(page);
			BufferedImage photo = new BufferedImage(400, 400, BufferedImage.TYPE_INT_RGB);
			PDImageXObject image = JPEGFactory.createFromImage(document, photo);
			try (PDPageContentStream content = new PDPageContentStream(document, page)) {
				content.drawImage(image, 50, 300);
				content.beginText();
				content.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
				content.newLineAtOffset(50, 700);
				content.showText("Jane Doe with a photo");
				content.endText();
			}
			assertThat(extractor.extract(save(document), generous())).contains("Jane Doe with a photo");
		}
	}

	@Test
	void refusesPageContentThatDeclaresAnImageFilter() throws Exception {
		// Reading this page's content would decode it as a JPEG, of whatever
		// size it declares: refused before that can happen.
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage();
			document.addPage(page);
			PDStream content = new PDStream(document);
			try (OutputStream out = content.createOutputStream()) {
				out.write(new byte[] {(byte) 0xFF, (byte) 0xD8, (byte) 0xFF});
			}
			content.getCOSObject().setItem(COSName.FILTER, COSName.DCT_DECODE);
			page.setContents(content);
			byte[] pdf = save(document);

			assertThatThrownBy(() -> extractor.extract(pdf, generous()))
					.isInstanceOf(DocumentRejectedException.class)
					.hasMessage(ExtractionLimits.TOO_COMPLEX);
		}
	}

	@Test
	void refusesADocumentWithMoreObjectsThanTheLimit() throws Exception {
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage();
			document.addPage(page);
			COSArray filler = new COSArray();
			for (int i = 0; i <= ExtractionLimits.PDF_MAX_OBJECTS; i++) {
				COSDictionary object = new COSDictionary();
				object.setInt(COSName.N, i);
				object.setDirect(false);
				filler.add(object);
			}
			page.getCOSObject().setItem(COSName.getPDFName("Filler"), filler);
			byte[] pdf = save(document);

			assertThatThrownBy(() -> extractor.extract(pdf, generous()))
					.isInstanceOf(DocumentRejectedException.class)
					.hasMessage(ExtractionLimits.TOO_COMPLEX);
		}
	}

	@Test
	void stopsAtAnExpiredDeadline() throws Exception {
		byte[] pdf = SyntheticDocuments.createSamplePdf("Jane Doe");
		assertThatThrownBy(() -> extractor.extract(pdf, ParseDeadline.at(System.nanoTime() - 1)))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_SLOW);
	}

	@Test
	void stopsWhenItsThreadIsInterrupted() throws Exception {
		byte[] pdf = SyntheticDocuments.createSamplePdf("Jane Doe");
		Thread.currentThread().interrupt();
		try {
			assertThatThrownBy(() -> extractor.extract(pdf, generous()))
					.isInstanceOf(DocumentRejectedException.class)
					.hasMessage(ExtractionLimits.TOO_SLOW);
		} finally {
			Thread.interrupted();
		}
	}

	@Test
	void aTruncatedPdfIsUnreadableRatherThanRejected() throws Exception {
		assertThatThrownBy(() -> extractor.extract(SyntheticDocuments.createTruncatedPdf(), generous()))
				.isInstanceOf(TextExtractionException.class);
	}

	@Test
	void theTextWriterCountsEveryCharacterIncludingSeparators() {
		PdfTextExtractor.BoundedTextWriter writer = new PdfTextExtractor.BoundedTextWriter(5);
		writer.write("abc", 0, 3);
		writer.write(new char[] {'\n', 'd'}, 0, 2);
		assertThat(writer.toString()).isEqualTo("abc\nd");
		assertThatThrownBy(() -> writer.write("e", 0, 1))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_MUCH_TEXT);
	}

}
