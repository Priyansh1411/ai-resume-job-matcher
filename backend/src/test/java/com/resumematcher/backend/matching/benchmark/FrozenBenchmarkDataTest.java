package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Map;
import java.util.Set;

import com.resumematcher.backend.matching.JobDescriptionRequirementParser;
import com.resumematcher.backend.matching.JobDescriptionSkills;
import com.resumematcher.backend.matching.KeywordResumeJobMatcher;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.junit.jupiter.api.Test;
import org.springframework.core.io.ClassPathResource;

/** Frozen evaluation data stays byte-identical, and the frozen v1 copy still behaves like production v1. */
class FrozenBenchmarkDataTest {

	private static final Map<String, String> FROZEN = Map.of(
			"matching-benchmark/dataset.json", "47eb08c76d85811f2a4770febd8b2bf00c0424571ed73e723ae660e821528636",
			"matching-benchmark/baseline.json", "4edbc9899c4edb7c31742ff435356b3de825589add342eb1c5e651a4a477ad27",
			"matching-benchmark/challenge.json", "216f1616e4a111bf1ce69ac1d1007dffdccabaf8c336959d3bd3841a16b30e64",
			"matching-benchmark/legacy/skill-dictionary-v1.json",
			"1c2dd3084838c1ce2bc1d672463225da581124a8bfad3b36f0f74298cd059218");

	@Test
	void frozenFilesAreUnchanged() throws IOException {
		FROZEN.forEach((resource, expected) -> assertThat(sha256(resource)).as(resource).isEqualTo(expected));
	}

	@Test
	void theV1DictionaryCopyMatchesProduction() throws IOException {
		assertThat(sha256("skills/skill-dictionary.json"))
				.isEqualTo(FROZEN.get("matching-benchmark/legacy/skill-dictionary-v1.json"));
	}

	@ParameterizedTest
	@ValueSource(strings = {BenchmarkDataset.RESOURCE, BenchmarkDataset.CHALLENGE_RESOURCE})
	void theFrozenV1PipelineBehavesLikeProductionV1(String resource) {
		BenchmarkDataset dataset = BenchmarkDataset.load(resource);
		LegacyKeywordV1Pipeline legacy = new LegacyKeywordV1Pipeline();
		SkillKeywordMatcher skills = new SkillKeywordMatcher(new SkillDictionary());
		JobDescriptionRequirementParser parser = new JobDescriptionRequirementParser(skills);
		KeywordResumeJobMatcher matcher = new KeywordResumeJobMatcher(parser);
		for (Resume resume : dataset.resumes()) {
			assertThat(legacy.resumeSkills(resume.text())).as(resume.id()).isEqualTo(skills.findSkills(resume.text()));
		}
		for (Job job : dataset.jobs()) {
			JobDescriptionSkills production = parser.parse(job.text());
			assertThat(legacy.jobSkills(job.text())).as(job.id()).isEqualTo(new BenchmarkPipeline.JobSkills(
					new LinkedHashSet<>(production.requiredSkills()), new LinkedHashSet<>(production.preferredSkills())));
		}
		dataset.pairs().forEach(pair -> {
			Job job = dataset.job(pair.jobId());
			Resume resume = dataset.resume(pair.resumeId());
			Set<String> resumeSkills = skills.findSkills(resume.text());
			assertThat(legacy.score(job, resume)).as("%s/%s", job.id(), resume.id())
					.isEqualTo(matcher.match(resumeSkills, resume.text(), job.text()).matchScorePercentage());
		});
	}

	private static String sha256(String resource) {
		try (InputStream in = new ClassPathResource(resource).getInputStream()) {
			return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(in.readAllBytes()));
		} catch (IOException | NoSuchAlgorithmException e) {
			throw new IllegalStateException(resource, e);
		}
	}

}
