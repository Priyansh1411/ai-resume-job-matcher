package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;

import com.resumematcher.backend.dto.ResumeAnalysisResponse;
import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.matching.ResumeNotReadyException;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSkillRepository;
import com.resumematcher.backend.security.CurrentUserProvider;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ResumeAnalysisServiceTest {

	private static final String JOB_DESCRIPTION =
			"We are looking for a backend engineer experienced with Java, Spring Boot, Docker, "
					+ "and MySQL to join our growing platform team and help build scalable APIs.";

	@Mock
	private ResumeRepository resumeRepository;

	@Mock
	private ResumeSkillRepository resumeSkillRepository;

	@Mock
	private OpenAiChatClient chatClient;

	@org.junit.jupiter.api.BeforeEach
	void stubInputLimit() {
		org.mockito.Mockito.lenient().when(chatClient.maxInputTokens()).thenReturn(8000L);
	}

	@Mock
	private CurrentUserProvider currentUserProvider;

	private final ConfiguredKeywordMatcher keywordMatcher = AnalysisTestSupport.keywordMatcher("v2");

	@Test
	void throwsAnalysisUnavailableExceptionWhenDisabled() {
		ResumeAnalysisService service = new ResumeAnalysisService(false, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("resume-1", JOB_DESCRIPTION, true))
				.isInstanceOf(AnalysisUnavailableException.class);
	}

	@Test
	void throwsResumeNotFoundExceptionWhenResumeMissing() {
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("missing-id", "user-1")).thenReturn(Optional.empty());

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("missing-id", JOB_DESCRIPTION, true))
				.isInstanceOf(ResumeNotFoundException.class);
	}

	@Test
	void throwsResumeNotReadyExceptionWhenResumeStillProcessing() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.PROCESSING);
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-1")).thenReturn(Optional.of(resume));

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("resume-1", JOB_DESCRIPTION, true))
				.isInstanceOf(ResumeNotReadyException.class);
	}

	@Test
	void reportsAResumeOwnedBySomeoneElseExactlyLikeAMissingOne() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-2"));
		// The owner-scoped query finds nothing for a non-owner, exactly as for a missing id.
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-2")).thenReturn(Optional.empty());

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("resume-1", JOB_DESCRIPTION, true))
				.isInstanceOf(ResumeNotFoundException.class)
				.hasMessage("No resume found with id: resume-1");
	}

	@Test
	void returnsTheParsedAnalysisOnSuccess() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);
		resume.setExtractedText("Skilled in Java and Docker.");
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-1")).thenReturn(Optional.of(resume));
		when(resumeSkillRepository.findByResumeId("resume-1")).thenReturn(List.of());
		when(chatClient.complete(anyString(), anyString(), anyMap())).thenReturn(completion(
				"{\"summary\":\"Java and Docker fit the role.\","
						+ "\"strengths\":[{\"point\":\"Strong Java background\",\"evidence\":\"Skilled in Java and Docker\"}],"
						+ "\"gaps\":[\"No AWS experience listed\"],"
						+ "\"suggestions\":[{\"priority\":1,\"text\":\"Highlight cloud experience if any\"}],"
						+ "\"limitations\":[]}"));

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		ResumeAnalysisResponse result = service.analyze("resume-1", JOB_DESCRIPTION, true);

		assertThat(result.strengths()).containsExactly("Strong Java background");
		assertThat(result.evidencedStrengths()).singleElement()
				.satisfies(strength -> assertThat(strength.evidence()).isEqualTo("Skilled in Java and Docker"));
		assertThat(result.gaps()).containsExactly("No AWS experience listed");
		assertThat(result.suggestions()).containsExactly("Highlight cloud experience if any");
		// The deterministic check from the configured keyword rules, not the model.
		assertThat(result.scoringVersion()).isEqualTo("keyword-v2");
		assertThat(result.missingRequirements()).extracting(m -> m.skill()).containsExactly("mysql", "spring boot");
	}

	private static OpenAiChatClient.Completion completion(String content) {
		return new OpenAiChatClient.Completion(content, null, null);
	}

	@Test
	void throwsAnalysisUnavailableExceptionWhenTheModelResponseIsMalformed() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);
		resume.setExtractedText("Skilled in Java and Docker.");
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-1")).thenReturn(Optional.of(resume));
		when(resumeSkillRepository.findByResumeId("resume-1")).thenReturn(List.of());
		when(chatClient.complete(anyString(), anyString(), anyMap())).thenReturn(completion("not json"));

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("resume-1", JOB_DESCRIPTION, true))
				.isInstanceOf(AnalysisUnavailableException.class);
	}

	@Test
	void throwsAnalysisUnavailableExceptionWhenTheModelResponseIsMissingAField() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);
		resume.setExtractedText("Skilled in Java and Docker.");
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-1")).thenReturn(Optional.of(resume));
		when(resumeSkillRepository.findByResumeId("resume-1")).thenReturn(List.of());
		when(chatClient.complete(anyString(), anyString(), anyMap())).thenReturn(completion("{\"strengths\":[]}"));

		ResumeAnalysisService service = new ResumeAnalysisService(true, resumeRepository, resumeSkillRepository, keywordMatcher,
				AnalysisTestSupport.generator(chatClient, GroundedAnalysisGenerator.JSON_OBJECT), currentUserProvider);

		assertThatThrownBy(() -> service.analyze("resume-1", JOB_DESCRIPTION, true))
				.isInstanceOf(AnalysisUnavailableException.class);
	}

}
