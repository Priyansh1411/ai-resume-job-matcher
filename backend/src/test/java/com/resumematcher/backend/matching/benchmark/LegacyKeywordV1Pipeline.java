package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.io.InputStream;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;

import com.fasterxml.jackson.core.type.TypeReference;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import org.springframework.core.io.ClassPathResource;

/**
 * Frozen copy of the original (v1) keyword pipeline as it shipped before
 * Batch 4: the same dictionary (a byte copy, see FROZEN.md), alias regex,
 * section headings and scoring formula as SkillKeywordMatcher,
 * JobDescriptionRequirementParser and KeywordResumeJobMatcher at commit
 * 8d55d55. It exists so the recorded baseline stays reproducible however the
 * production rules change. Do not "fix" it.
 */
final class LegacyKeywordV1Pipeline implements BenchmarkPipeline {

	private static final String DICTIONARY = "matching-benchmark/legacy/skill-dictionary-v1.json";

	private static final Pattern REQUIRED_HEADER = Pattern.compile(
			"^(requirements?|required qualifications?|required skills?|must[-\\s]haves?|"
					+ "minimum qualifications?|basic qualifications?)\\s*:?\\s*$",
			Pattern.CASE_INSENSITIVE);
	private static final Pattern PREFERRED_HEADER = Pattern.compile(
			"^(preferred(?: qualifications?| skills?)?|nice[-\\s]to[-\\s]haves?|bonus(?: points?)?|"
					+ "good[-\\s]to[-\\s]haves?)\\s*:?\\s*$",
			Pattern.CASE_INSENSITIVE);
	private static final int REQUIRED_WEIGHT = 2;
	private static final int PREFERRED_WEIGHT = 1;

	private final Map<String, List<Pattern>> patterns = new LinkedHashMap<>();

	LegacyKeywordV1Pipeline() {
		Map<String, List<String>> aliases;
		try (InputStream in = new ClassPathResource(DICTIONARY).getInputStream()) {
			aliases = new ObjectMapper().readValue(in, new TypeReference<LinkedHashMap<String, List<String>>>() {
			});
		} catch (IOException e) {
			throw new IllegalStateException("Could not read " + DICTIONARY, e);
		}
		aliases.forEach((skill, list) -> patterns.put(skill, list.stream()
				.map(alias -> Pattern.compile("(?<![A-Za-z0-9])" + Pattern.quote(alias) + "(?![A-Za-z0-9])",
						Pattern.CASE_INSENSITIVE))
				.toList()));
	}

	@Override
	public Set<String> vocabulary() {
		return patterns.keySet();
	}

	@Override
	public Set<String> resumeSkills(String text) {
		Set<String> found = new LinkedHashSet<>();
		if (text == null) {
			return found;
		}
		patterns.forEach((skill, list) -> {
			if (list.stream().anyMatch(p -> p.matcher(text).find())) {
				found.add(skill);
			}
		});
		return found;
	}

	@Override
	public JobSkills jobSkills(String text) {
		if (text == null || text.isBlank()) {
			return new JobSkills(Set.of(), Set.of());
		}
		StringBuilder required = new StringBuilder();
		StringBuilder preferred = new StringBuilder();
		boolean inRequired = true;
		for (String line : text.split("\\R")) {
			String trimmed = line.trim();
			if (REQUIRED_HEADER.matcher(trimmed).matches()) {
				inRequired = true;
				continue;
			}
			if (PREFERRED_HEADER.matcher(trimmed).matches()) {
				inRequired = false;
				continue;
			}
			(inRequired ? required : preferred).append(line).append('\n');
		}
		Set<String> requiredSkills = resumeSkills(required.toString());
		Set<String> preferredSkills = resumeSkills(preferred.toString());
		preferredSkills.removeAll(requiredSkills);
		return new JobSkills(requiredSkills, preferredSkills);
	}

	@Override
	public int score(Job job, Resume resume) {
		return formula(jobSkills(job.text()), resumeSkills(resume.text()));
	}

	@Override
	public int labelledScore(Job job, Resume resume) {
		return formula(new JobSkills(new LinkedHashSet<>(job.required()), new LinkedHashSet<>(job.preferred())),
				new LinkedHashSet<>(resume.skills()));
	}

	/** KeywordResumeJobMatcher v1: required x2, preferred x1, float rounding as shipped. */
	static int formula(JobSkills job, Set<String> resumeSkills) {
		if (job.required().isEmpty() && job.preferred().isEmpty()) {
			return 0;
		}
		long matchedRequired = job.required().stream().filter(resumeSkills::contains).count();
		long matchedPreferred = job.preferred().stream().filter(resumeSkills::contains).count();
		int weightedMatched = (int) matchedRequired * REQUIRED_WEIGHT + (int) matchedPreferred * PREFERRED_WEIGHT;
		int weightedTotal = job.required().size() * REQUIRED_WEIGHT + job.preferred().size() * PREFERRED_WEIGHT;
		return Math.round(100f * weightedMatched / weightedTotal);
	}

}
