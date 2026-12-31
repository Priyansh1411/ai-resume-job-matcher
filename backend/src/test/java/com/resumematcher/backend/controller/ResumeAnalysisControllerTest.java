package com.resumematcher.backend.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;

import com.resumematcher.backend.analysis.AnalysisDisabledException;
import com.resumematcher.backend.analysis.AnalysisUnavailableException;
import com.resumematcher.backend.analysis.ResumeAnalysisService;
import com.resumematcher.backend.demo.DemoInputPolicy;
import com.resumematcher.backend.demo.DemoSamples;
import com.resumematcher.backend.demo.PublicDemoSettings;
import com.resumematcher.backend.dto.ResumeAnalysisResponse;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.matching.ResumeNotReadyException;
import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

@WebMvcTest(ResumeAnalysisController.class)
// The real demo input policy, with the public demo off (the default): no restriction.
@Import({DemoInputPolicy.class, PublicDemoSettings.class, DemoSamples.class})
class ResumeAnalysisControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ResumeAnalysisService resumeAnalysisService;

	private static final String VALID_JOB_DESCRIPTION =
			"We are looking for a backend engineer experienced with Java, Spring Boot, Docker, "
					+ "and MySQL to join our growing platform team and help build scalable APIs.";

	@Test
	void returnsAnalysisResultWhenSuccessful() throws Exception {
		when(resumeAnalysisService.analyze("resume-1", VALID_JOB_DESCRIPTION, true))
				.thenReturn(new ResumeAnalysisResponse(
						List.of("Strong Java background"),
						List.of("No AWS experience listed"),
						List.of("Highlight cloud experience if any")));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.strengths")
						.value(Matchers.contains("Strong Java background")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.gaps")
						.value(Matchers.contains("No AWS experience listed")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.suggestions")
						.value(Matchers.contains("Highlight cloud experience if any")));
	}

	@Test
	void returnsBadRequestWhenJobDescriptionTooShort() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"too short\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").exists());
	}

	@Test
	void returnsNotFoundWhenResumeMissing() throws Exception {
		when(resumeAnalysisService.analyze("missing-id", VALID_JOB_DESCRIPTION, true))
				.thenThrow(new ResumeNotFoundException("No resume found with id: missing-id"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/missing-id/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
	}

	@Test
	void returnsBadRequestWhenResumeNotReady() throws Exception {
		when(resumeAnalysisService.analyze("resume-2", VALID_JOB_DESCRIPTION, true))
				.thenThrow(new ResumeNotReadyException("Resume has not finished processing yet"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-2/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest());
	}

	@Test
	void returnsServiceUnavailableWhenAnalysisIsDisabledOrProviderFails() throws Exception {
		when(resumeAnalysisService.analyze("resume-3", VALID_JOB_DESCRIPTION, true))
				.thenThrow(new AnalysisUnavailableException("AI analysis is not enabled"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-3/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable());
	}

	@Test
	void aProviderFailureReturnsAGenericMessageInsteadOfTheInternalReason() throws Exception {
		when(resumeAnalysisService.analyze("resume-4", VALID_JOB_DESCRIPTION, true))
				.thenThrow(new AnalysisUnavailableException("Chat completion API returned status 429"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-4/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("AI analysis is temporarily unavailable. Please try again later."))
				.andExpect(MockMvcResultMatchers.content().string(Matchers.not(Matchers.containsString("429"))))
				.andExpect(MockMvcResultMatchers.content().string(
						Matchers.not(Matchers.containsStringIgnoringCase("chat completion"))));
	}

	@Test
	void disabledAnalysisReturnsItsOwnGenericMessage() throws Exception {
		when(resumeAnalysisService.analyze("resume-5", VALID_JOB_DESCRIPTION, true))
				.thenThrow(new AnalysisDisabledException());

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-5/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isServiceUnavailable())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("AI analysis is not available on this server."));
	}

	@Test
	void rejectsAJobDescriptionOverTheFrontendsLimitWithAStructured400() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + "a".repeat(5001) + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Job description must be at most 5000 characters"));

		verifyNoInteractions(resumeAnalysisService);
	}

	@Test
	void acceptsAJobDescriptionOfExactlyTheFrontendsLimit() throws Exception {
		// Reaching the service (here: a stubbed 404) proves validation let it through.
		when(resumeAnalysisService.analyze("resume-1", "a".repeat(5000), true))
				.thenThrow(new ResumeNotFoundException("Resume not found"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + "a".repeat(5000) + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
	}

	@Test
	void rejectsAJobDescriptionThatIsOnlyLongEnoughBecauseOfPadding() throws Exception {
		String padded = "   " + "a".repeat(99) + "\\n\\n\\t   ";
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + padded + "\",\"externalAiConsent\":true}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Job description must be at least 100 characters"));
	}

	@Test
	void rejectsAMissingJobDescriptionAsBlank() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/analysis")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Job description must not be blank"));
	}

}
