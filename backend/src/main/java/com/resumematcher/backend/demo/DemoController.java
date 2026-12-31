package com.resumematcher.backend.demo;

import java.util.List;
import java.util.Map;

import com.resumematcher.backend.dto.ResumeUploadResponse;
import com.resumematcher.backend.entity.Resume;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /api/demo} (public): whether this server is a public demo, and
 * if so its retention and samples, so the frontend can show the demo's
 * notices and inputs. {@code POST /api/resumes/samples/{id}} (signed in, demo
 * only): adds a sample resume to the caller's account.
 */
@RestController
public class DemoController {

	public record SampleResumeView(String id, String title) {
	}

	public record SampleJobDescriptionView(String id, String title, String text) {
	}

	public record DemoView(boolean enabled, Long retentionDays, List<SampleResumeView> sampleResumes,
			List<SampleJobDescriptionView> sampleJobDescriptions) {
	}

	private final PublicDemoSettings settings;
	private final DemoSamples samples;
	private final DemoSampleService demoSampleService;

	public DemoController(PublicDemoSettings settings, DemoSamples samples, DemoSampleService demoSampleService) {
		this.settings = settings;
		this.samples = samples;
		this.demoSampleService = demoSampleService;
	}

	@GetMapping("/api/demo")
	public DemoView demo() {
		if (!settings.isEnabled()) {
			return new DemoView(false, null, List.of(), List.of());
		}
		return new DemoView(true, PublicDemoSettings.RETENTION.toDays(),
				samples.resumes().stream().map(sample -> new SampleResumeView(sample.id(), sample.title())).toList(),
				samples.jobDescriptions().stream()
						.map(sample -> new SampleJobDescriptionView(sample.id(), sample.title(), sample.text()))
						.toList());
	}

	@PostMapping("/api/resumes/samples/{sampleId}")
	public ResponseEntity<ResumeUploadResponse> addSampleResume(@PathVariable String sampleId) {
		Resume resume = demoSampleService.addSampleResume(sampleId);
		return ResponseEntity.status(HttpStatus.CREATED).body(new ResumeUploadResponse(resume.getId(),
				resume.getOriginalFilename(), resume.getContentType(), resume.getFileSizeBytes(),
				resume.getProcessingStatus()));
	}

	@ExceptionHandler(SampleNotFoundException.class)
	public ResponseEntity<Map<String, String>> handleNotFound(SampleNotFoundException ex) {
		return ResponseEntity.status(HttpStatus.NOT_FOUND).body(Map.of("error", "Not found"));
	}

}
