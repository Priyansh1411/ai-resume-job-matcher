package com.resumematcher.backend.service;

import java.io.IOException;
import java.time.Duration;
import java.time.Instant;
import java.util.Set;

import com.resumematcher.backend.demo.DemoInputPolicy;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.extraction.DocumentContent;
import com.resumematcher.backend.extraction.DocumentRejectedException;
import com.resumematcher.backend.extraction.ParseDeadline;
import com.resumematcher.backend.extraction.ResumeTextExtractionService;
import com.resumematcher.backend.extraction.TextExtractionException;
import com.resumematcher.backend.observability.ResumeProcessingMetrics;
import com.resumematcher.backend.profile.ResumeProfileExtractionService;
import com.resumematcher.backend.profile.ResumeProfileExtractionService.ProfileOutcome;
import com.resumematcher.backend.security.CurrentUserProvider;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import org.springframework.web.multipart.MultipartFile;

/**
 * An upload in three steps, so nothing is stored for a document that fails
 * part-way:
 *
 * <ol>
 * <li>the request is checked (filename, declared type, size);</li>
 * <li>the document is parsed, with a parsing permit and a deadline
 * ({@link DocumentParsingGate}): its bytes are read, checked against the
 * declared type ({@link DocumentContent}), its text extracted within
 * {@link com.resumematcher.backend.extraction.ExtractionLimits}, and its
 * profile computed - all in memory, with nothing written;</li>
 * <li>everything is written in one transaction ({@link ResumeUploadWriter}).</li>
 * </ol>
 *
 * <p>Outcomes: 201 COMPLETED; 201 FAILED for a document of the right type
 * whose text can't be read (damaged, or a scan with no text layer), stored
 * without a profile; 400 with nothing stored for a document that must not be
 * processed (wrong content for its type, encrypted, over a limit, too slow);
 * 503 when every parsing permit stays busy; 401 if the account was deleted
 * meanwhile.
 */
@Service
public class ResumeUploadService {

	private static final long MAX_FILE_SIZE_BYTES = 10L * 1024 * 1024;

	// resumes.original_filename is VARCHAR(255) (V1 migration).
	private static final int MAX_FILENAME_LENGTH = 255;

	private static final Set<String> ALLOWED_CONTENT_TYPES = Set.of(DocumentContent.PDF, DocumentContent.DOCX);

	private final ResumeTextExtractionService resumeTextExtractionService;
	private final ResumeProfileExtractionService resumeProfileExtractionService;
	private final DocumentParsingGate documentParsingGate;
	private final ResumeUploadWriter resumeUploadWriter;
	private final CurrentUserProvider currentUserProvider;
	private final ResumeProcessingMetrics resumeProcessingMetrics;
	private final DemoInputPolicy demoInputPolicy;

	/** What parsing produced: the text (null if unreadable) and its profile. */
	private record ParsedDocument(String text, ProfileOutcome profile) {
	}

	public ResumeUploadService(ResumeTextExtractionService resumeTextExtractionService,
			ResumeProfileExtractionService resumeProfileExtractionService,
			DocumentParsingGate documentParsingGate,
			ResumeUploadWriter resumeUploadWriter,
			CurrentUserProvider currentUserProvider,
			ResumeProcessingMetrics resumeProcessingMetrics,
			DemoInputPolicy demoInputPolicy) {
		this.demoInputPolicy = demoInputPolicy;
		this.resumeTextExtractionService = resumeTextExtractionService;
		this.resumeProfileExtractionService = resumeProfileExtractionService;
		this.documentParsingGate = documentParsingGate;
		this.resumeUploadWriter = resumeUploadWriter;
		this.currentUserProvider = currentUserProvider;
		this.resumeProcessingMetrics = resumeProcessingMetrics;
	}

	public Resume upload(MultipartFile file) {
		// The public demo takes no uploads (DemoUploadFilter refuses them before
		// the body is parsed; this is the second line).
		demoInputPolicy.requireUploadsAllowed();
		Instant start = Instant.now();
		try {
			if (file == null || file.isEmpty()) {
				throw new InvalidResumeUploadException("Uploaded file must not be empty");
			}

			String originalFilename = file.getOriginalFilename();
			if (!StringUtils.hasText(originalFilename)) {
				throw new InvalidResumeUploadException("Uploaded file must have a filename");
			}

			String cleanedFilename = StringUtils.cleanPath(originalFilename);
			if (cleanedFilename.contains("..")) {
				throw new InvalidResumeUploadException("Uploaded filename is not valid");
			}
			// Counted in code points, like MySQL counts characters for VARCHAR(255)
			// under utf8mb4 - String.length() would wrongly reject names that fit
			// (an emoji is two UTF-16 units but one character in the column).
			if (cleanedFilename.codePointCount(0, cleanedFilename.length()) > MAX_FILENAME_LENGTH) {
				throw new InvalidResumeUploadException("Uploaded filename is too long");
			}

			String contentType = file.getContentType();
			if (contentType == null || !ALLOWED_CONTENT_TYPES.contains(contentType)) {
				throw new InvalidResumeUploadException("Unsupported file type");
			}

			if (file.getSize() > MAX_FILE_SIZE_BYTES) {
				throw new InvalidResumeUploadException("Uploaded file exceeds the maximum allowed size");
			}

			// /api/resumes/upload requires authentication, so a missing user id here
			// means the security configuration let an unauthenticated request through -
			// a bug worth failing loudly on, not a case to degrade gracefully for.
			String ownerId = currentUserProvider.getCurrentUserId()
					.orElseThrow(() -> new IllegalStateException("Authenticated user id was not available during upload"));

			ParsedDocument parsed;
			try {
				parsed = documentParsingGate.parse(deadline -> parse(file, contentType, deadline));
			} catch (DocumentRejectedException e) {
				resumeProcessingMetrics.recordUploadRejected(e.reason());
				throw new InvalidResumeUploadException(e.getMessage());
			} catch (ParsingCapacityExceededException e) {
				resumeProcessingMetrics.recordUploadRejected("busy");
				throw e;
			}

			return resumeUploadWriter.store(ownerId, cleanedFilename, contentType, file.getSize(), parsed.text(),
					parsed.profile());
		} finally {
			resumeProcessingMetrics.recordUploadDuration(Duration.between(start, Instant.now()));
		}
	}

	/**
	 * Runs on a parser thread, holding a parsing permit. Writes nothing. The
	 * bytes are read here, not before the permit is taken, so only parses in
	 * progress hold a document in memory, not every upload waiting for one;
	 * the request thread is waiting on this parse while it reads them (a parse
	 * given up on before it started never runs).
	 */
	private ParsedDocument parse(MultipartFile file, String contentType, ParseDeadline deadline) {
		byte[] bytes;
		try {
			bytes = file.getBytes();
		} catch (IOException e) {
			throw new IllegalStateException("The uploaded file could not be read", e);
		}
		DocumentContent.verify(bytes, contentType);
		String text;
		try {
			text = resumeTextExtractionService.extractText(bytes, contentType, deadline);
		} catch (TextExtractionException e) {
			return new ParsedDocument(null, null); // stored as FAILED
		}
		deadline.check();
		return new ParsedDocument(text, resumeProfileExtractionService.extract(text));
	}

}
