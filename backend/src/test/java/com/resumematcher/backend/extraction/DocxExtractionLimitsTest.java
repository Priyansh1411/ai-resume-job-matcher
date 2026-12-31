package com.resumematcher.backend.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.junit.jupiter.api.Test;

/** The limits of {@link DocxTextExtractor}, each against a crafted synthetic archive. */
class DocxExtractionLimitsTest {

	private static final String CONTENT_TYPES = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
			+ "<Types xmlns=\"http://schemas.openxmlformats.org/package/2006/content-types\">"
			+ "<Default Extension=\"rels\" ContentType=\"application/vnd.openxmlformats-package.relationships+xml\"/>"
			+ "<Default Extension=\"xml\" ContentType=\"application/xml\"/>"
			+ "<Default Extension=\"bin\" ContentType=\"application/octet-stream\"/>"
			+ "<Override PartName=\"/word/document.xml\" ContentType=\"application/vnd.openxmlformats-officedocument."
			+ "wordprocessingml.document.main+xml\"/></Types>";
	private static final String RELS = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
			+ "<Relationships xmlns=\"http://schemas.openxmlformats.org/package/2006/relationships\">"
			+ "<Relationship Id=\"rId1\" Type=\"http://schemas.openxmlformats.org/officeDocument/2006/relationships/"
			+ "officeDocument\" Target=\"word/document.xml\"/></Relationships>";

	private final DocxTextExtractor extractor = new DocxTextExtractor();

	private static ParseDeadline generous() {
		return ParseDeadline.at(System.nanoTime() + 60_000_000_000L);
	}

	private static String document(String bodyText) {
		return "<?xml version=\"1.0\" encoding=\"UTF-8\"?>"
				+ "<w:document xmlns:w=\"http://schemas.openxmlformats.org/wordprocessingml/2006/main\"><w:body>"
				+ "<w:p><w:r><w:t>" + bodyText + "</w:t></w:r></w:p></w:body></w:document>";
	}

	private static byte[] zip(Map<String, byte[]> entries) throws IOException {
		ByteArrayOutputStream out = new ByteArrayOutputStream();
		try (ZipOutputStream zip = new ZipOutputStream(out)) {
			for (Map.Entry<String, byte[]> entry : entries.entrySet()) {
				zip.putNextEntry(new ZipEntry(entry.getKey()));
				zip.write(entry.getValue());
				zip.closeEntry();
			}
		}
		return out.toByteArray();
	}

	private static Map<String, byte[]> minimal(String documentXml) {
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("[Content_Types].xml", CONTENT_TYPES.getBytes(StandardCharsets.UTF_8));
		entries.put("_rels/.rels", RELS.getBytes(StandardCharsets.UTF_8));
		entries.put("word/document.xml", documentXml.getBytes(StandardCharsets.UTF_8));
		return entries;
	}

	private static byte[] filled(long size, byte value) {
		byte[] bytes = new byte[Math.toIntExact(size)];
		Arrays.fill(bytes, value);
		return bytes;
	}

	@Test
	void readsAMinimalHandBuiltDocx() throws Exception {
		assertThat(extractor.extract(zip(minimal(document("Jane Doe, Java developer"))), generous()))
				.contains("Jane Doe, Java developer");
	}

	@Test
	void rejectsAnXmlPartThatDecompressesPastItsLimit() throws Exception {
		// 6 MiB of whitespace inside the document: a few KiB compressed.
		String padded = document("Jane Doe" + " ".repeat((int) ExtractionLimits.DOCX_MAX_XML_ENTRY_BYTES + (1 << 20)));
		byte[] bomb = zip(minimal(padded));
		assertThat(bomb.length).isLessThan(100_000);

		assertThatThrownBy(() -> extractor.extract(bomb, generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
	}

	@Test
	void rejectsPartsThatTogetherDecompressPastTheTotalLimit() throws Exception {
		Map<String, byte[]> entries = minimal(document("Jane Doe"));
		// Each under the per-part limit, together over the total.
		entries.put("word/media/a.bin", filled(16L << 20, (byte) 0));
		entries.put("word/media/b.bin", filled(16L << 20, (byte) 0));
		byte[] archive = zip(entries);
		assertThat(archive.length).isLessThan(200_000);

		assertThatThrownBy(() -> extractor.extract(archive, generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
	}

	@Test
	void rejectsXmlPartsThatTogetherDecompressPastTheXmlLimit() throws Exception {
		// Each XML part under its own limit; together over the XML total.
		int each = (int) (ExtractionLimits.DOCX_MAX_XML_TOTAL_BYTES / 2) + 1024;
		Map<String, byte[]> entries = minimal(document("Jane Doe" + " ".repeat(each)));
		entries.put("word/header1.xml", ("<w:hdr>" + " ".repeat(each) + "</w:hdr>").getBytes(StandardCharsets.UTF_8));
		assertThat((long) each).isLessThan(ExtractionLimits.DOCX_MAX_XML_ENTRY_BYTES);

		assertThatThrownBy(() -> extractor.extract(zip(entries), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
	}

	@Test
	void rejectsOnePartOverThePerPartLimit() throws Exception {
		Map<String, byte[]> entries = minimal(document("Jane Doe"));
		entries.put("word/media/huge.bin", filled(ExtractionLimits.DOCX_MAX_ENTRY_BYTES + 1, (byte) 0));

		assertThatThrownBy(() -> extractor.extract(zip(entries), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
	}

	@Test
	void acceptsAnEmbeddedImageWellWithinTheLimits() throws Exception {
		Map<String, byte[]> entries = minimal(document("Jane Doe with a photo"));
		byte[] photo = new byte[3 << 20];
		new Random(7).nextBytes(photo); // incompressible, like a real image
		entries.put("word/media/photo.bin", photo);

		assertThat(extractor.extract(zip(entries), generous())).contains("Jane Doe with a photo");
	}

	@Test
	void rejectsAnArchiveWithTooManyParts() throws Exception {
		Map<String, byte[]> entries = minimal(document("Jane Doe"));
		for (int i = 0; i < ExtractionLimits.DOCX_MAX_ENTRIES; i++) {
			entries.put("word/media/p" + i + ".bin", new byte[] {1});
		}

		assertThatThrownBy(() -> extractor.extract(zip(entries), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_LARGE_UNPACKED);
	}

	@Test
	void rejectsAZipArchiveThatIsNotAWordDocument() throws Exception {
		Map<String, byte[]> entries = new LinkedHashMap<>();
		entries.put("[Content_Types].xml", CONTENT_TYPES.getBytes(StandardCharsets.UTF_8));
		entries.put("xl/workbook.xml", "<workbook/>".getBytes(StandardCharsets.UTF_8));

		assertThatThrownBy(() -> extractor.extract(zip(entries), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.CONTENT_MISMATCH);
		assertThatThrownBy(() -> extractor.extract(zip(Map.of("notes.txt", new byte[] {1})), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.CONTENT_MISMATCH);
	}

	@Test
	void rejectsMoreTextThanTheLimit() throws Exception {
		String words = "word ".repeat(ExtractionLimits.MAX_TEXT_CHARACTERS / 5 + 10);

		assertThatThrownBy(() -> extractor.extract(zip(minimal(document(words))), generous()))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_MUCH_TEXT);
		assertThat(extractor.extract(zip(minimal(document("word ".repeat(19_000)))), generous()))
				.hasSizeLessThanOrEqualTo(ExtractionLimits.MAX_TEXT_CHARACTERS);
	}

	@Test
	void aDamagedArchiveIsUnreadableRatherThanRejected() {
		assertThatThrownBy(() -> extractor.extract(SyntheticDocuments.createDamagedDocx(), generous()))
				.isInstanceOf(TextExtractionException.class);
	}

	@Test
	void stopsAtAnExpiredDeadline() throws Exception {
		byte[] docx = SyntheticDocuments.createSampleDocx("Jane Doe");
		assertThatThrownBy(() -> extractor.extract(docx, ParseDeadline.at(System.nanoTime() - 1)))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.TOO_SLOW);
	}

}
