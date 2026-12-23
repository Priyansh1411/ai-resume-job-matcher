package com.resumematcher.backend.analysis;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/** The offline review tools stay out of ordinary runs and never overwrite a human decision. */
class HumanReviewChecklistTest {

	@TempDir
	Path temp;

	@Test
	void theOfflineReviewToolsAreNeverPickedUpByOrdinaryTestRuns() {
		for (Class<?> tool : new Class<?>[] {Batch4bReviewChecklist.class, Batch4bReplyRevalidation.class}) {
			String name = tool.getSimpleName();
			assertThat(name).doesNotStartWith("Test").doesNotEndWith("Test").doesNotEndWith("Tests")
					.doesNotEndWith("TestCase");
		}
		assertThat(System.getProperty("rjm.batch4b.report")).isNull();
	}

	@Test
	void aStatusFileIsRegeneratedOnlyWhileEveryDecisionIsPending() throws IOException {
		Path status = temp.resolve("review-status.json");
		Files.writeString(status, """
				{"reviewer": "", "status": "PENDING", "cases": [
				  {"id": "J09-R18", "evidence": "PENDING", "decision": "PENDING", "reason": ""}]}""");
		assertThat(Batch4bReviewChecklist.stillPending(status)).isTrue();

		Files.writeString(status, """
				{"reviewer": "", "status": "PENDING", "cases": [
				  {"id": "J09-R18", "evidence": "yes", "decision": "PENDING", "reason": ""}]}""");
		assertThat(Batch4bReviewChecklist.stillPending(status)).isFalse();

		Files.writeString(status, """
				{"reviewer": "", "status": "PENDING", "cases": [
				  {"id": "J09-R18", "evidence": "PENDING", "decision": "PENDING", "reason": "started"}]}""");
		assertThat(Batch4bReviewChecklist.stillPending(status)).isFalse();

		Files.writeString(status, """
				{"reviewer": "A. Person", "status": "PENDING", "cases": []}""");
		assertThat(Batch4bReviewChecklist.stillPending(status)).isFalse();

		Files.writeString(status, """
				{"reviewer": "A. Person", "status": "COMPLETE", "cases": []}""");
		assertThat(Batch4bReviewChecklist.stillPending(status)).isFalse();
	}

}
