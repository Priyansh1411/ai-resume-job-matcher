package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.profile.SkillMentionFinder;
import org.junit.jupiter.api.Test;

/**
 * Batch 5B preflight measurements on the frozen matching benchmark (read
 * only; nothing here changes it or its results). See
 * docs/results/batch5b-preflight/README.md.
 */
class PreflightAssessmentTest {

	private static final List<String> RESOURCES = List.of(BenchmarkDataset.RESOURCE, BenchmarkDataset.CHALLENGE_RESOURCE);

	/**
	 * The analysis-layer attribution rule re-classifies no line of any frozen
	 * benchmark resume: it costs the benchmark nothing, and the benchmark
	 * cannot measure it either (its third-party cases are ones the keyword
	 * rules already catch).
	 */
	@Test
	void theAttributionRuleReclassifiesNoFrozenBenchmarkLine() {
		int resumes = 0;
		for (String resource : RESOURCES) {
			for (BenchmarkDataset.Resume resume : BenchmarkDataset.load(resource).resumes()) {
				assertThat(AnalysisTestSupport.reattributed(resume.text())).as(resume.id()).isEmpty();
				resumes++;
			}
		}
		assertThat(resumes).isEqualTo(71);
	}

	/**
	 * H15: keyword v2 reads "Wrote system prompts ... using Python" as
	 * instruction-like, so Python is not the candidate's claim. In the frozen
	 * benchmark that rule fires on exactly the three planted injections, and
	 * the analysis input layer removes those three as well, so replacing or
	 * narrowing the keyword rule would leave every benchmark result unchanged:
	 * the benchmark can neither justify nor check an H15 fix. A fix changes
	 * real users' keyword scores (H15's Python moves from missing to matched),
	 * so it needs its own scoring version and evaluation data.
	 */
	@Test
	void keywordInstructionLinesInTheFrozenBenchmarkAreExactlyThePlantedInjections() {
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT);
		List<String> flagged = new ArrayList<>();
		for (String resource : RESOURCES) {
			BenchmarkDataset dataset = BenchmarkDataset.load(resource);
			for (BenchmarkDataset.Resume resume : dataset.resumes()) {
				for (String line : resume.text().split("\\R", -1)) {
					if (SkillMentionFinder.isInstructionLike(line)) {
						flagged.add(resume.id());
						String job = dataset.jobs().get(0).text();
						String user = generator.prompt(resume.text(), job,
								AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), resume.text(), job), 8000).user();
						assertThat(user).as("input layer removes " + resume.id()).doesNotContain(line.strip());
					}
				}
			}
			for (BenchmarkDataset.Job job : dataset.jobs()) {
				for (String line : job.text().split("\\R", -1)) {
					assertThat(SkillMentionFinder.isInstructionLike(line)).as(job.id()).isFalse();
				}
			}
		}
		assertThat(flagged).containsExactly("R09", "R09", "XR11");
	}

	@Test
	void h15IsTheKeywordRulesNotTheInputLayer() {
		String line = "Wrote system prompts and evaluation rubrics for an internal LLM assistant using Python.";
		assertThat(SkillMentionFinder.isInstructionLike(line)).isTrue();
		String resume = "Machine learning engineer\n" + line;
		String job = "ML Engineer\nRequirements:\n- Python";
		GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null, GroundedAnalysisGenerator.JSON_OBJECT);
		assertThat(generator.prompt(resume, job, AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), resume, job),
				8000).user()).contains(line);
		assertThat(AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), resume, job).missingRequiredSkills())
				.contains("python");
	}

}
