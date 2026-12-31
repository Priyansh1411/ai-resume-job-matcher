package com.resumematcher.backend.demo;

import java.nio.charset.StandardCharsets;

import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.profile.ResumeProfileExtractionService;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.service.ResumeUploadWriter;
import org.springframework.stereotype.Service;

/**
 * Adds one of the sample resumes to the caller's account, in the public demo
 * only: the stand-in for an upload. Stored exactly as an uploaded resume
 * would be - same profile extraction, same single transaction with the
 * owner check ({@link ResumeUploadWriter}) - with the sample's text as the
 * extracted text.
 */
@Service
public class DemoSampleService {

	static final String SAMPLE_CONTENT_TYPE = "text/plain";

	private final PublicDemoSettings settings;
	private final DemoSamples samples;
	private final ResumeProfileExtractionService resumeProfileExtractionService;
	private final ResumeUploadWriter resumeUploadWriter;
	private final CurrentUserProvider currentUserProvider;

	public DemoSampleService(PublicDemoSettings settings, DemoSamples samples,
			ResumeProfileExtractionService resumeProfileExtractionService, ResumeUploadWriter resumeUploadWriter,
			CurrentUserProvider currentUserProvider) {
		this.settings = settings;
		this.samples = samples;
		this.resumeProfileExtractionService = resumeProfileExtractionService;
		this.resumeUploadWriter = resumeUploadWriter;
		this.currentUserProvider = currentUserProvider;
	}

	public Resume addSampleResume(String sampleId) {
		if (!settings.isEnabled()) {
			throw new SampleNotFoundException();
		}
		DemoSamples.SampleResume sample = samples.resume(sampleId).orElseThrow(SampleNotFoundException::new);
		String ownerId = currentUserProvider.getCurrentUserId()
				.orElseThrow(() -> new IllegalStateException("Authenticated user id was not available"));
		return resumeUploadWriter.store(ownerId, sample.filename(), SAMPLE_CONTENT_TYPE,
				sample.text().getBytes(StandardCharsets.UTF_8).length, sample.text(),
				resumeProfileExtractionService.extract(sample.text()));
	}

}
