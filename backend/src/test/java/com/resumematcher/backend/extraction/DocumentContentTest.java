package com.resumematcher.backend.extraction;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;

import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.junit.jupiter.api.Test;

class DocumentContentTest {

	private static byte[] withPrefix(int junkBytes, byte[] document) {
		byte[] result = new byte[junkBytes + document.length];
		java.util.Arrays.fill(result, 0, junkBytes, (byte) ' ');
		System.arraycopy(document, 0, result, junkBytes, document.length);
		return result;
	}

	@Test
	void acceptsRealDocumentsOfTheirDeclaredType() throws Exception {
		assertThatCode(() -> DocumentContent.verify(SyntheticDocuments.createSamplePdf("x"), DocumentContent.PDF))
				.doesNotThrowAnyException();
		assertThatCode(() -> DocumentContent.verify(SyntheticDocuments.createSampleDocx("x"), DocumentContent.DOCX))
				.doesNotThrowAnyException();
	}

	@Test
	void acceptsAPdfHeaderWithinTheFirst1024BytesOnly() throws Exception {
		byte[] pdf = SyntheticDocuments.createSamplePdf("x");
		assertThatCode(() -> DocumentContent.verify(withPrefix(1019, pdf), DocumentContent.PDF))
				.doesNotThrowAnyException();
		assertThatThrownBy(() -> DocumentContent.verify(withPrefix(1020, pdf), DocumentContent.PDF))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.CONTENT_MISMATCH);
	}

	@Test
	void rejectsContentOfAnotherTypeWhateverTheClientDeclared() throws Exception {
		byte[] text = "Jane Doe, Java developer".getBytes(StandardCharsets.UTF_8);
		byte[] png = {(byte) 0x89, 'P', 'N', 'G', 0x0D, 0x0A, 0x1A, 0x0A, 0, 0};
		for (byte[] bytes : new byte[][] {text, png, new byte[0], SyntheticDocuments.createSampleDocx("x")}) {
			assertThatThrownBy(() -> DocumentContent.verify(bytes, DocumentContent.PDF))
					.isInstanceOf(DocumentRejectedException.class)
					.hasMessage(ExtractionLimits.CONTENT_MISMATCH);
		}
		for (byte[] bytes : new byte[][] {text, png, new byte[0], SyntheticDocuments.createSamplePdf("x")}) {
			assertThatThrownBy(() -> DocumentContent.verify(bytes, DocumentContent.DOCX))
					.isInstanceOf(DocumentRejectedException.class)
					.hasMessage(ExtractionLimits.CONTENT_MISMATCH);
		}
	}

	@Test
	void explainsLegacyOrProtectedWordDocuments() {
		// OLE2: what a .doc and a password-protected .docx both start with.
		byte[] ole2 = {(byte) 0xD0, (byte) 0xCF, 0x11, (byte) 0xE0, (byte) 0xA1, (byte) 0xB1, 0x1A, (byte) 0xE1, 0, 0};
		assertThatThrownBy(() -> DocumentContent.verify(ole2, DocumentContent.DOCX))
				.isInstanceOf(DocumentRejectedException.class)
				.hasMessage(ExtractionLimits.LEGACY_OR_PROTECTED_WORD);
	}

	@Test
	void rejectsAnyOtherDeclaredType() {
		assertThatThrownBy(() -> DocumentContent.verify(new byte[] {1}, "text/plain"))
				.isInstanceOf(DocumentRejectedException.class);
	}

}
