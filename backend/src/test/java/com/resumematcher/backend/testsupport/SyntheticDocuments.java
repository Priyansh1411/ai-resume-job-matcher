package com.resumematcher.backend.testsupport;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDPage;
import org.apache.pdfbox.pdmodel.PDPageContentStream;
import org.apache.pdfbox.pdmodel.font.PDType1Font;
import org.apache.pdfbox.pdmodel.font.Standard14Fonts;
import org.apache.poi.xwpf.usermodel.XWPFDocument;
import org.apache.poi.xwpf.usermodel.XWPFParagraph;
import org.apache.poi.xwpf.usermodel.XWPFRun;

public final class SyntheticDocuments {

	private SyntheticDocuments() {
	}

	public static byte[] createSamplePdf(String text) throws IOException {
		try (PDDocument document = new PDDocument()) {
			PDPage page = new PDPage();
			document.addPage(page);
			try (PDPageContentStream contentStream = new PDPageContentStream(document, page)) {
				contentStream.beginText();
				contentStream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
				contentStream.newLineAtOffset(50, 700);
				for (String line : text.split("\n")) {
					contentStream.showText(line);
					contentStream.newLineAtOffset(0, -14);
				}
				contentStream.endText();
			}
			ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
			document.save(outputStream);
			return outputStream.toByteArray();
		}
	}

	public static byte[] createSampleDocx(String text) throws IOException {
		try (XWPFDocument document = new XWPFDocument()) {
			XWPFParagraph paragraph = document.createParagraph();
			XWPFRun run = paragraph.createRun();
			run.setText(text);
			ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
			document.write(outputStream);
			return outputStream.toByteArray();
		}
	}


	/**
	 * A PDF cut off after its first bytes: the right signature, so it is
	 * accepted as a PDF, but unreadable - stored as FAILED.
	 */
	public static byte[] createTruncatedPdf() throws IOException {
		byte[] whole = createSamplePdf("Jane Doe\njane.doe@example.com\nSkilled in Java.");
		return java.util.Arrays.copyOf(whole, 300);
	}

	/**
	 * A ZIP signature followed by garbage: accepted as a DOCX by its
	 * signature, but not a readable archive - stored as FAILED.
	 */
	public static byte[] createDamagedDocx() {
		byte[] bytes = new byte[512];
		new java.util.Random(42).nextBytes(bytes);
		bytes[0] = 0x50;
		bytes[1] = 0x4B;
		bytes[2] = 0x03;
		bytes[3] = 0x04;
		return bytes;
	}


	/** A valid PDF of {@code pages} pages, each with one line of text. */
	public static byte[] createPdfWithPages(int pages) throws IOException {
		try (PDDocument document = new PDDocument()) {
			for (int p = 1; p <= pages; p++) {
				PDPage page = new PDPage();
				document.addPage(page);
				try (PDPageContentStream contentStream = new PDPageContentStream(document, page)) {
					contentStream.beginText();
					contentStream.setFont(new PDType1Font(Standard14Fonts.FontName.HELVETICA), 12);
					contentStream.newLineAtOffset(50, 700);
					contentStream.showText("Synthetic page " + p);
					contentStream.endText();
				}
			}
			ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
			document.save(outputStream);
			return outputStream.toByteArray();
		}
	}

	/** A sample PDF encrypted with a user password (synthetic, not a secret). */
	public static byte[] createEncryptedPdf() throws IOException {
		try (PDDocument document = org.apache.pdfbox.Loader.loadPDF(createSamplePdf("Jane Doe\nSkilled in Java."))) {
			org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy policy =
					new org.apache.pdfbox.pdmodel.encryption.StandardProtectionPolicy("synthetic-owner",
							"synthetic-user", new org.apache.pdfbox.pdmodel.encryption.AccessPermission());
			policy.setEncryptionKeyLength(128);
			document.protect(policy);
			ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
			document.save(outputStream);
			return outputStream.toByteArray();
		}
	}

	/**
	 * A DOCX whose main part decompresses to 4 MiB of whitespace - past the
	 * XML limit - from an upload of a few KiB.
	 */
	public static byte[] createDocxDecompressionBomb() throws IOException {
		byte[] sample = createSampleDocx("Jane Doe");
		ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
		try (java.util.zip.ZipInputStream in = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(sample));
				java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(outputStream)) {
			java.util.zip.ZipEntry entry;
			while ((entry = in.getNextEntry()) != null) {
				byte[] content = in.readAllBytes();
				out.putNextEntry(new java.util.zip.ZipEntry(entry.getName()));
				if (entry.getName().equals("word/document.xml")) {
					String xml = new String(content, java.nio.charset.StandardCharsets.UTF_8);
					int body = xml.indexOf("<w:body>") + "<w:body>".length();
					content = (xml.substring(0, body) + " ".repeat(4 << 20) + xml.substring(body))
							.getBytes(java.nio.charset.StandardCharsets.UTF_8);
				}
				out.write(content);
				out.closeEntry();
			}
		}
		return outputStream.toByteArray();
	}

	/** A ZIP archive with no Word document in it. */
	public static byte[] createNonWordZip() throws IOException {
		ByteArrayOutputStream outputStream = new ByteArrayOutputStream();
		try (java.util.zip.ZipOutputStream out = new java.util.zip.ZipOutputStream(outputStream)) {
			out.putNextEntry(new java.util.zip.ZipEntry("notes.txt"));
			out.write("synthetic".getBytes(java.nio.charset.StandardCharsets.UTF_8));
			out.closeEntry();
		}
		return outputStream.toByteArray();
	}

	/** The start of an OLE2 file: a legacy .doc, or a password-protected .docx. */
	public static byte[] createOle2Header() {
		byte[] bytes = new byte[512];
		byte[] magic = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1};
		System.arraycopy(magic, 0, bytes, 0, magic.length);
		return bytes;
	}

}
