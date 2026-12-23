package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.ToIntBiFunction;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.matching.JobDescriptionRequirementParser;
import com.resumematcher.backend.matching.JobDescriptionSkills;
import com.resumematcher.backend.matching.KeywordResumeJobMatcher;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Pair;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import com.resumematcher.backend.matching.benchmark.RankingMetrics.Candidate;
import com.resumematcher.backend.matching.benchmark.RankingMetrics.SetCounts;
import com.resumematcher.backend.profile.RuleBasedResumeProfileExtractor;
import com.resumematcher.backend.profile.SkillDictionary;
import com.resumematcher.backend.profile.SkillKeywordMatcher;

/**
 * Runs the production keyword pipeline - the same SkillDictionary,
 * profile extractor, requirement parser and KeywordResumeJobMatcher the API
 * uses - over the benchmark and reports how far its output is from the
 * labels. Deterministic and offline: no network, no AI provider, no Spring
 * context. The semantic (embedding) matcher is deliberately not evaluated
 * here: doing so needs a real embedding model, and a mock embedding would
 * measure nothing (see docs/matching-benchmark.md).
 */
final class MatchingBenchmark {

	/** Candidates with at least this relevance count as relevant for MRR. */
	static final int RELEVANT = 2;
	/** Reporting aid only: scores at or above this flag a weak pair, below it a strong one. */
	static final int FLAG_SCORE = 50;

	private static final String DEV = "dev";
	private static final String HELD_OUT = "heldout";

	private final BenchmarkDataset dataset;
	private final Set<String> vocabulary;
	private final SkillKeywordMatcher skillKeywordMatcher;
	private final RuleBasedResumeProfileExtractor profileExtractor;
	private final JobDescriptionRequirementParser requirementParser;
	private final KeywordResumeJobMatcher keywordMatcher;
	private final ObjectMapper mapper = new ObjectMapper();

	MatchingBenchmark(BenchmarkDataset dataset) {
		this.dataset = dataset;
		SkillDictionary dictionary = new SkillDictionary();
		this.vocabulary = dictionary.getAliasesByCanonicalSkill().keySet();
		this.skillKeywordMatcher = new SkillKeywordMatcher(dictionary);
		this.profileExtractor = new RuleBasedResumeProfileExtractor(skillKeywordMatcher);
		this.requirementParser = new JobDescriptionRequirementParser(skillKeywordMatcher);
		this.keywordMatcher = new KeywordResumeJobMatcher(requirementParser);
	}

	Set<String> vocabulary() {
		return vocabulary;
	}

	Set<String> extractedSkills(Resume resume) {
		return profileExtractor.extract(resume.text()).skills();
	}

	/** What the API returns for this pair (keyword matcher, semantic matching off). */
	int keywordScore(Job job, Resume resume) {
		return keywordMatcher.match(extractedSkills(resume), resume.text(), job.text()).matchScorePercentage();
	}

	/**
	 * The same scoring formula fed the labelled skills of both sides instead of
	 * the extracted ones - separates extraction errors from the limits of the
	 * formula itself.
	 */
	int labelledSkillsScore(Job job, Resume resume) {
		JobDescriptionRequirementParser labelled = new JobDescriptionRequirementParser(skillKeywordMatcher) {
			@Override
			public JobDescriptionSkills parse(String jobDescriptionText) {
				return new JobDescriptionSkills(new LinkedHashSet<>(job.required()), new LinkedHashSet<>(job.preferred()));
			}
		};
		return new KeywordResumeJobMatcher(labelled)
				.match(new LinkedHashSet<>(resume.skills()), resume.text(), job.text()).matchScorePercentage();
	}

	ObjectNode run() {
		ObjectNode report = mapper.createObjectNode();
		report.put("benchmark", "synthetic hand-labelled resume/job pairs; keyword matcher only; no AI provider");
		report.set("dataset", datasetSummary());
		report.set("resumeSkillExtraction", resumeSkillExtraction());
		report.set("jobSkillExtraction", jobSkillExtraction());
		ObjectNode ranking = report.putObject("ranking");
		ranking.set("keyword", ranking(this::keywordScore));
		ranking.set("keywordWithLabelledSkills", ranking(this::labelledSkillsScore));
		ObjectNode byRelevance = report.putObject("scoreByRelevance");
		byRelevance.set("keyword", scoreByRelevance(this::keywordScore));
		byRelevance.set("keywordWithLabelledSkills", scoreByRelevance(this::labelledSkillsScore));
		report.set("errors", errors());
		return report;
	}

	private ObjectNode datasetSummary() {
		ObjectNode node = mapper.createObjectNode();
		node.put("jobs", dataset.jobs().size());
		node.put("resumes", dataset.resumes().size());
		node.put("pairs", dataset.pairs().size());
		node.put("devPairs", pairsIn(DEV).size());
		node.put("heldOutPairs", pairsIn(HELD_OUT).size());
		Map<String, Integer> relevance = new TreeMap<>();
		dataset.pairs().forEach(p -> relevance.merge(String.valueOf(p.relevance()), 1, Integer::sum));
		node.set("pairsByRelevance", mapper.valueToTree(relevance));
		Map<String, Integer> tags = new TreeMap<>();
		dataset.resumes().forEach(r -> r.tags().forEach(t -> tags.merge(t, 1, Integer::sum)));
		node.set("resumesByTag", mapper.valueToTree(tags));
		node.put("dictionarySkills", vocabulary.size());
		return node;
	}

	private ObjectNode resumeSkillExtraction() {
		SetCounts total = new SetCounts(0, 0, 0);
		int dictionaryClaims = 0;
		int outOfVocabularyClaims = 0;
		for (Resume resume : dataset.resumes()) {
			total = total.plus(RankingMetrics.compare(extractedSkills(resume), Set.copyOf(resume.skills())));
			dictionaryClaims += resume.skills().size();
			outOfVocabularyClaims += resume.oovSkills().size();
		}
		ObjectNode node = counts(total);
		node.put("claimedSkillsWithoutDictionaryEntry", outOfVocabularyClaims);
		node.put("dictionaryCoverageOfClaims", round(
				(double) dictionaryClaims / Math.max(1, dictionaryClaims + outOfVocabularyClaims)));
		return node;
	}

	private ObjectNode jobSkillExtraction() {
		ObjectNode node = mapper.createObjectNode();
		for (String split : List.of(DEV, HELD_OUT, "all")) {
			SetCounts any = new SetCounts(0, 0, 0);
			SetCounts required = new SetCounts(0, 0, 0);
			SetCounts preferred = new SetCounts(0, 0, 0);
			for (Job job : jobsIn(split)) {
				JobDescriptionSkills parsed = requirementParser.parse(job.text());
				Set<String> parsedAny = union(parsed.requiredSkills(), parsed.preferredSkills());
				any = any.plus(RankingMetrics.compare(parsedAny, union(job.required(), job.preferred())));
				required = required.plus(RankingMetrics.compare(parsed.requiredSkills(), Set.copyOf(job.required())));
				preferred = preferred.plus(RankingMetrics.compare(parsed.preferredSkills(), Set.copyOf(job.preferred())));
			}
			ObjectNode splitNode = node.putObject(split);
			splitNode.set("anySection", counts(any));
			splitNode.set("required", counts(required));
			splitNode.set("preferred", counts(preferred));
		}
		return node;
	}

	private ObjectNode ranking(ToIntBiFunction<Job, Resume> scorer) {
		ObjectNode node = mapper.createObjectNode();
		for (String split : List.of(DEV, HELD_OUT, "all")) {
			List<Job> jobs = jobsIn(split);
			double ndcg1 = 0;
			double ndcg3 = 0;
			double ndcg5 = 0;
			double mrr = 0;
			double correct = 0;
			double total = 0;
			ArrayNode perJob = mapper.createArrayNode();
			for (Job job : jobs) {
				List<Candidate> candidates = candidates(job, scorer);
				double[] ordering = RankingMetrics.pairwiseOrdering(candidates);
				double jobNdcg3 = RankingMetrics.ndcgAt(candidates, 3);
				double jobMrr = RankingMetrics.reciprocalRank(candidates, RELEVANT);
				ndcg1 += RankingMetrics.ndcgAt(candidates, 1);
				ndcg3 += jobNdcg3;
				ndcg5 += RankingMetrics.ndcgAt(candidates, 5);
				mrr += jobMrr;
				correct += ordering[0];
				total += ordering[1];
				ObjectNode jobNode = perJob.addObject();
				jobNode.put("jobId", job.id());
				jobNode.put("ndcgAt3", round(jobNdcg3));
				jobNode.put("mrr", round(jobMrr));
				jobNode.put("pairwiseAccuracy", round(ordering[1] == 0 ? 0 : ordering[0] / ordering[1]));
			}
			ObjectNode splitNode = node.putObject(split);
			splitNode.put("jobs", jobs.size());
			splitNode.put("ndcgAt1", round(ndcg1 / jobs.size()));
			splitNode.put("ndcgAt3", round(ndcg3 / jobs.size()));
			splitNode.put("ndcgAt5", round(ndcg5 / jobs.size()));
			splitNode.put("mrr", round(mrr / jobs.size()));
			splitNode.put("pairwiseAccuracy", round(total == 0 ? 0 : correct / total));
			splitNode.put("orderedPairs", (int) total);
			if (!"all".equals(split)) {
				splitNode.set("perJob", perJob);
			}
		}
		return node;
	}

	private ObjectNode scoreByRelevance(ToIntBiFunction<Job, Resume> scorer) {
		Map<Integer, List<Integer>> scores = new TreeMap<>();
		for (Pair pair : dataset.pairs()) {
			scores.computeIfAbsent(pair.relevance(), k -> new ArrayList<>())
					.add(scorer.applyAsInt(dataset.job(pair.jobId()), dataset.resume(pair.resumeId())));
		}
		ObjectNode node = mapper.createObjectNode();
		scores.forEach((relevance, values) -> {
			ObjectNode grade = node.putObject(String.valueOf(relevance));
			grade.put("pairs", values.size());
			grade.put("meanScore", round(values.stream().mapToInt(Integer::intValue).average().orElse(0)));
			grade.put("minScore", values.stream().mapToInt(Integer::intValue).min().orElse(0));
			grade.put("maxScore", values.stream().mapToInt(Integer::intValue).max().orElse(0));
		});
		return node;
	}

	private ObjectNode errors() {
		ObjectNode node = mapper.createObjectNode();
		ArrayNode resumeFalsePositives = node.putArray("resumeSkillFalsePositives");
		ArrayNode resumeFalseNegatives = node.putArray("resumeSkillFalseNegatives");
		for (Resume resume : dataset.resumes()) {
			Set<String> extracted = extractedSkills(resume);
			addIfAny(resumeFalsePositives, "resumeId", resume.id(), minus(extracted, resume.skills()));
			addIfAny(resumeFalseNegatives, "resumeId", resume.id(), minus(Set.copyOf(resume.skills()), extracted));
		}
		ArrayNode jobFalsePositives = node.putArray("jobSkillFalsePositives");
		ArrayNode jobFalseNegatives = node.putArray("jobSkillFalseNegatives");
		ArrayNode sectionErrors = node.putArray("jobSkillSectionErrors");
		for (Job job : dataset.jobs()) {
			JobDescriptionSkills parsed = requirementParser.parse(job.text());
			Set<String> parsedAny = union(parsed.requiredSkills(), parsed.preferredSkills());
			Set<String> labelledAny = union(job.required(), job.preferred());
			addIfAny(jobFalsePositives, "jobId", job.id(), minus(parsedAny, labelledAny));
			addIfAny(jobFalseNegatives, "jobId", job.id(), minus(labelledAny, parsedAny));
			for (String skill : new TreeSet<>(parsedAny)) {
				boolean parsedRequired = parsed.requiredSkills().contains(skill);
				if (labelledAny.contains(skill) && parsedRequired != job.required().contains(skill)) {
					ObjectNode error = sectionErrors.addObject();
					error.put("jobId", job.id());
					error.put("skill", skill);
					error.put("labelled", parsedRequired ? "preferred" : "required");
					error.put("parsed", parsedRequired ? "required" : "preferred");
				}
			}
		}
		ArrayNode inversions = node.putArray("rankingInversions");
		ArrayNode weakScoredHigh = node.putArray("weakPairsScoredHigh");
		ArrayNode strongScoredLow = node.putArray("strongPairsScoredLow");
		for (Job job : dataset.jobs()) {
			List<Candidate> candidates = candidates(job, this::keywordScore);
			for (Candidate better : candidates) {
				for (Candidate worse : candidates) {
					if (better.relevance() > worse.relevance() && better.score() < worse.score()) {
						ObjectNode inversion = inversions.addObject();
						inversion.put("jobId", job.id());
						inversion.put("moreRelevant", describe(better));
						inversion.put("scoredHigher", describe(worse));
					}
				}
				if (better.relevance() <= 1 && better.score() >= FLAG_SCORE) {
					weakScoredHigh.addObject().put("jobId", job.id()).put("candidate", describe(better));
				}
				if (better.relevance() == 3 && better.score() < FLAG_SCORE) {
					strongScoredLow.addObject().put("jobId", job.id()).put("candidate", describe(better));
				}
			}
		}
		return node;
	}

	private List<Candidate> candidates(Job job, ToIntBiFunction<Job, Resume> scorer) {
		return dataset.pairs().stream()
				.filter(p -> p.jobId().equals(job.id()))
				.map(p -> new Candidate(p.resumeId(), p.relevance(),
						scorer.applyAsInt(job, dataset.resume(p.resumeId()))))
				.toList();
	}

	private List<Job> jobsIn(String split) {
		return dataset.jobs().stream().filter(j -> "all".equals(split) || j.split().equals(split)).toList();
	}

	private List<Pair> pairsIn(String split) {
		Set<String> jobIds = new LinkedHashSet<>();
		jobsIn(split).forEach(j -> jobIds.add(j.id()));
		return dataset.pairs().stream().filter(p -> jobIds.contains(p.jobId())).toList();
	}

	private ObjectNode counts(SetCounts counts) {
		ObjectNode node = mapper.createObjectNode();
		node.put("truePositives", counts.truePositives());
		node.put("falsePositives", counts.falsePositives());
		node.put("falseNegatives", counts.falseNegatives());
		node.put("precision", round(counts.precision()));
		node.put("recall", round(counts.recall()));
		node.put("f1", round(counts.f1()));
		return node;
	}

	private static void addIfAny(ArrayNode array, String key, String id, Set<String> skills) {
		if (!skills.isEmpty()) {
			ObjectNode node = array.addObject();
			node.put(key, id);
			ArrayNode list = node.putArray("skills");
			new TreeSet<>(skills).forEach(list::add);
		}
	}

	private static String describe(Candidate candidate) {
		return candidate.resumeId() + " (relevance " + candidate.relevance() + ", score " + candidate.score() + ")";
	}

	private static Set<String> union(java.util.Collection<String> a, java.util.Collection<String> b) {
		Set<String> result = new TreeSet<>(a);
		result.addAll(b);
		return result;
	}

	private static Set<String> minus(Set<String> a, java.util.Collection<String> b) {
		Set<String> result = new TreeSet<>(a);
		result.removeAll(b);
		return result;
	}

	static double round(double value) {
		return Math.round(value * 10_000) / 10_000.0;
	}

}
