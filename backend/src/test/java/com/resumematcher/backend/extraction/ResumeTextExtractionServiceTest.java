package com.resumematcher.backend.extraction;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.when;

import com.resumematcher.backend.observability.ResumeProcessingMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ResumeTextExtractionServiceTest {

	@Mock
	private PdfTextExtractor pdfTextExtractor;

	@Mock
	private DocxTextExtractor docxTextExtractor;

	private final ResumeProcessingMetrics resumeProcessingMetrics =
			new ResumeProcessingMetrics(new SimpleMeterRegistry());

	@Test
	void normalizesLineEndingsAndTrimsWhitespace() {
		when(pdfTextExtractor.extract(any(), any())).thenReturn("  Line one\r\nLine two\r\n  ");

		ResumeTextExtractionService service =
				new ResumeTextExtractionService(pdfTextExtractor, docxTextExtractor, resumeProcessingMetrics);

		String result = service.extractText(new byte[] { 1, 2, 3 }, "application/pdf");

		assertThat(result).isEqualTo("Line one\nLine two");
	}

	@Test
	void rejectsBlankExtractedTextAsFailure() {
		when(pdfTextExtractor.extract(any(), any())).thenReturn("   ");

		ResumeTextExtractionService service =
				new ResumeTextExtractionService(pdfTextExtractor, docxTextExtractor, resumeProcessingMetrics);

		assertThatThrownBy(() -> service.extractText(new byte[] { 1, 2, 3 }, "application/pdf"))
				.isInstanceOf(TextExtractionException.class);
	}

	@Test
	void rejectsUnsupportedContentType() {
		ResumeTextExtractionService service =
				new ResumeTextExtractionService(pdfTextExtractor, docxTextExtractor, resumeProcessingMetrics);

		assertThatThrownBy(() -> service.extractText(new byte[] { 1, 2, 3 }, "text/plain"))
				.isInstanceOf(TextExtractionException.class);
	}


	@Test
	void passesARejectionThroughUnwrappedSoNothingIsRecordedForTheDocument() {
		DocumentRejectedException rejection = new DocumentRejectedException("encrypted", ExtractionLimits.ENCRYPTED);
		when(pdfTextExtractor.extract(any(), any())).thenThrow(rejection);

		ResumeTextExtractionService service =
				new ResumeTextExtractionService(pdfTextExtractor, docxTextExtractor, resumeProcessingMetrics);

		assertThatThrownBy(() -> service.extractText(new byte[] { 1, 2, 3 }, "application/pdf"))
				.isSameAs(rejection);
	}

	@Test
	void forwardsTheDeadlineToTheExtractor() {
		ParseDeadline deadline = ParseDeadline.at(System.nanoTime() + 1_000_000_000L);
		when(docxTextExtractor.extract(any(), org.mockito.ArgumentMatchers.same(deadline))).thenReturn("text");

		ResumeTextExtractionService service =
				new ResumeTextExtractionService(pdfTextExtractor, docxTextExtractor, resumeProcessingMetrics);

		assertThat(service.extractText(new byte[] { 1 }, DocumentContent.DOCX, deadline)).isEqualTo("text");
	}

}
