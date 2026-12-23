package com.resumematcher.backend.library;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;

import java.time.Instant;
import java.time.LocalDateTime;
import java.time.ZoneOffset;
import java.util.List;
import java.util.Optional;

import com.resumematcher.backend.dto.ResumeListResponse;
import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.matching.ResumeNotFoundException;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.repository.ResumeSummary;
import com.resumematcher.backend.security.CurrentUserProvider;
import com.resumematcher.backend.security.ResumeAccessDeniedException;
import org.junit.jupiter.api.Test;
import org.springframework.data.domain.Limit;

class ResumeLibraryServiceTest {

	private final ResumeRepository resumeRepository = mock(ResumeRepository.class);
	private final CurrentUserProvider currentUserProvider = mock(CurrentUserProvider.class);
	private final ResumeLibraryService service = new ResumeLibraryService(resumeRepository, currentUserProvider);

	@Test
	void listsOnlyTheCurrentUsersResumesWithACapAndTheTotal() {
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		Instant uploaded = Instant.parse("2026-12-01T10:15:30.123456Z");
		LocalDateTime wallClock = LocalDateTime.ofInstant(uploaded, ZoneOffset.UTC);
		when(resumeRepository.findSummariesByOwnerId(eq("user-1"), any(Limit.class))).thenReturn(List.of(
				new ResumeSummary("r-2", "new.pdf", "application/pdf", 2048L, ProcessingStatus.COMPLETED, wallClock),
				new ResumeSummary("r-1", "old.docx", "application/docx", 1024L, ProcessingStatus.FAILED, null)));
		when(resumeRepository.countByOwnerId("user-1")).thenReturn(2L);

		ResumeListResponse response = service.listOwnResumes();

		verify(resumeRepository).findSummariesByOwnerId("user-1", Limit.of(ResumeLibraryService.MAX_LISTED_RESUMES));
		assertThat(response.totalCount()).isEqualTo(2);
		assertThat(response.limit()).isEqualTo(100);
		assertThat(response.resumes()).extracting("id").containsExactly("r-2", "r-1");
		assertThat(response.resumes().get(0).uploadedAt()).isEqualTo("2026-12-01T10:15:30.123456Z");
		assertThat(response.resumes().get(1).uploadedAt()).isNull();
		assertThat(response.resumes().get(1).processingStatus()).isEqualTo(ProcessingStatus.FAILED);
	}

	@Test
	void deletesOnlyWithinTheCurrentUsersResumes() {
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.deleteByIdAndOwnerId("r-1", "user-1")).thenReturn(1);

		service.deleteOwnResume("r-1");

		verify(resumeRepository).deleteByIdAndOwnerId("r-1", "user-1");
	}

	@Test
	void reportsAResumeThatWasNotDeletedAsNotFound() {
		// Missing, or someone else's - the single owner-scoped statement can't tell
		// the two apart, so neither can the caller.
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.of("user-1"));
		when(resumeRepository.deleteByIdAndOwnerId("r-9", "user-1")).thenReturn(0);

		assertThatThrownBy(() -> service.deleteOwnResume("r-9"))
				.isInstanceOf(ResumeNotFoundException.class)
				.hasMessage("No resume found with id: r-9");
	}

	@Test
	void refusesWithoutAnAuthenticatedUserAndNeverTouchesTheRepository() {
		when(currentUserProvider.getCurrentUserId()).thenReturn(Optional.empty());

		assertThatThrownBy(service::listOwnResumes).isInstanceOf(ResumeAccessDeniedException.class);
		assertThatThrownBy(() -> service.deleteOwnResume("r-1")).isInstanceOf(ResumeAccessDeniedException.class);
		verifyNoInteractions(resumeRepository);
	}

}
