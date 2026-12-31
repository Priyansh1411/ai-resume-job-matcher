package com.resumematcher.backend.controller;

import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.Set;

import com.resumematcher.backend.demo.DemoInputPolicy;
import com.resumematcher.backend.demo.DemoSamples;
import com.resumematcher.backend.demo.PublicDemoSettings;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.ResumeJobMatchService;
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

@WebMvcTest(ResumeMatchController.class)
// The real demo input policy, with the public demo off (the default): no restriction.
@Import({DemoInputPolicy.class, PublicDemoSettings.class, DemoSamples.class})
class ResumeMatchControllerTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private ResumeJobMatchService resumeJobMatchService;

	private static final String VALID_JOB_DESCRIPTION =
			"We are looking for a backend engineer experienced with Java, Spring Boot, Docker, "
					+ "and MySQL to join our growing platform team and help build scalable APIs.";

	@Test
	void returnsMatchResultWhenSuccessful() throws Exception {
		when(resumeJobMatchService.matchResumeToJobDescription("resume-1", VALID_JOB_DESCRIPTION, false))
				.thenReturn(new MatchResult(75, Set.of("java", "docker"), Set.of("aws"),
						Set.of("java"), Set.of("aws"), Set.of("docker"), Set.of()));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchScorePercentage").value(75))
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchedSkills")
						.value(Matchers.containsInAnyOrder("java", "docker")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.missingSkills")
						.value(Matchers.containsInAnyOrder("aws")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchedRequiredSkills")
						.value(Matchers.containsInAnyOrder("java")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.missingRequiredSkills")
						.value(Matchers.containsInAnyOrder("aws")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.matchedPreferredSkills")
						.value(Matchers.containsInAnyOrder("docker")))
				.andExpect(MockMvcResultMatchers.jsonPath("$.missingPreferredSkills").isEmpty());
	}

	@Test
	void returnsBadRequestWhenJobDescriptionTooShort() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"too short\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").exists());
	}

	@Test
	void returnsNotFoundWhenResumeMissing() throws Exception {
		when(resumeJobMatchService.matchResumeToJobDescription("missing-id", VALID_JOB_DESCRIPTION, false))
				.thenThrow(new ResumeNotFoundException("No resume found with id: missing-id"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/missing-id/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
	}

	@Test
	void returnsBadRequestWhenResumeNotReady() throws Exception {
		when(resumeJobMatchService.matchResumeToJobDescription("resume-2", VALID_JOB_DESCRIPTION, false))
				.thenThrow(new ResumeNotReadyException("Resume has not finished processing yet"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-2/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + VALID_JOB_DESCRIPTION + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest());
	}

	@Test
	void rejectsAJobDescriptionOverTheFrontendsLimitWithAStructured400() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + "a".repeat(5001) + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Job description must be at most 5000 characters"));

		verifyNoInteractions(resumeJobMatchService);
	}

	@Test
	void acceptsAJobDescriptionOfExactlyTheFrontendsLimit() throws Exception {
		// Reaching the service (here: a stubbed 404) proves validation let it through.
		when(resumeJobMatchService.matchResumeToJobDescription("resume-1", "a".repeat(5000), false))
				.thenThrow(new ResumeNotFoundException("Resume not found"));

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + "a".repeat(5000) + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
	}

	@Test
	void rejectsAJobDescriptionThatIsOnlyLongEnoughBecauseOfPadding() throws Exception {
		String padded = "   " + "a".repeat(99) + "\\n\\n\\t   ";
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + padded + "\"}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error")
						.value("Job description must be at least 100 characters"));
	}

	@Test
	void rejectsAMissingJobDescriptionAsBlank() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/resume-1/match")
						.contentType(MediaType.APPLICATION_JSON)
						.content("{}"))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Job description must not be blank"));
	}

}
