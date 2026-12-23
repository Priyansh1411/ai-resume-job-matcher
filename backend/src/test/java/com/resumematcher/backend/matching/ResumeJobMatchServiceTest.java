package com.resumematcher.backend.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.util.List;
import java.util.Optional;
import java.util.Set;

import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.entity.ResumeSkill;
import com.resumematcher.backend.observability.ResumeProcessingMetrics;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSkillRepository;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
class ResumeJobMatchServiceTest {

	@Mock
	private ResumeRepository resumeRepository;

	@Mock
	private ResumeSkillRepository resumeSkillRepository;

	@Mock
	private ResumeJobMatcher resumeJobMatcher;

	@Mock
	private CurrentUserProvider currentUserProvider;

	private final ResumeProcessingMetrics resumeProcessingMetrics =
			new ResumeProcessingMetrics(new SimpleMeterRegistry());

	@Test
	void delegatesToMatcherWithResumeSkillsWhenResumeIsCompleted() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);
		resume.setExtractedText("resume narrative text");

		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("resume-1", "user-1")).thenReturn(Optional.of(resume));
		when(resumeSkillRepository.findByResumeId("resume-1")).thenReturn(List.of(
				new ResumeSkill("resume-1", "java"),
				new ResumeSkill("resume-1", "docker")));
		when(resumeJobMatcher.match(eq(Set.of("java", "docker")), eq("resume narrative text"), eq("job text"), eq(false)))
				.thenReturn(new MatchResult(80, Set.of("java"), Set.of("aws"),
						Set.of("java"), Set.of("aws"), Set.of(), Set.of()));

		ResumeJobMatchService service = new ResumeJobMatchService(
				resumeRepository, resumeSkillRepository, resumeJobMatcher, currentUserProvider,
				resumeProcessingMetrics);

		MatchResult result = service.matchResumeToJobDescription("resume-1", "job text");

		assertThat(result.matchScorePercentage()).isEqualTo(80);
		assertThat(result.matchedSkills()).containsExactly("java");
		assertThat(result.missingSkills()).containsExactly("aws");
		assertThat(result.matchedRequiredSkills()).containsExactly("java");
		assertThat(result.missingRequiredSkills()).containsExactly("aws");
		assertThat(result.matchedPreferredSkills()).isEmpty();
		assertThat(result.missingPreferredSkills()).isEmpty();
	}

	@Test
	void throwsNotFoundWhenResumeDoesNotExist() {
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.findByIdAndOwnerId("missing-id", "user-1")).thenReturn(Optional.empty());

		ResumeJobMatchService service = new ResumeJobMatchService(
				resumeRepository, resumeSkillRepository, resumeJobMatcher, currentUserProvider,
				resumeProcessingMetrics);

		assertThatThrownBy(() -> service.matchResumeToJobDescription("missing-id", "job text"))
				.isInstanceOf(ResumeNotFoundException.class);
	}

	@Test
	void throwsNotReadyWhenResumeProcessingIsNotCompleted() {
		Resume resume = new Resume();
		resume.setOwnerId("user-2");
		resume.setProcessingStatus(ProcessingStatus.PROCESSING);

		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-2"));
		when(resumeRepository.findByIdAndOwnerId("resume-2", "user-2")).thenReturn(Optional.of(resume));

		ResumeJobMatchService service = new ResumeJobMatchService(
				resumeRepository, resumeSkillRepository, resumeJobMatcher, currentUserProvider,
				resumeProcessingMetrics);

		assertThatThrownBy(() -> service.matchResumeToJobDescription("resume-2", "job text"))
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

		ResumeJobMatchService service = new ResumeJobMatchService(
				resumeRepository, resumeSkillRepository, resumeJobMatcher, currentUserProvider,
				resumeProcessingMetrics);

		assertThatThrownBy(() -> service.matchResumeToJobDescription("resume-1", "job text"))
				.isInstanceOf(ResumeNotFoundException.class)
				.hasMessage("No resume found with id: resume-1");
	}

	@Test
	void throwsAccessDeniedWhenThereIsNoAuthenticatedUser() {
		Resume resume = new Resume();
		resume.setOwnerId("user-1");
		resume.setProcessingStatus(ProcessingStatus.COMPLETED);

		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.empty());

		ResumeJobMatchService service = new ResumeJobMatchService(
				resumeRepository, resumeSkillRepository, resumeJobMatcher, currentUserProvider,
				resumeProcessingMetrics);

		assertThatThrownBy(() -> service.matchResumeToJobDescription("resume-1", "job text"))
				.isInstanceOf(ResumeAccessDeniedException.class);
		// Rejected before any lookup, so not even existence can be inferred.
		verifyNoInteractions(resumeRepository);
	}

}
