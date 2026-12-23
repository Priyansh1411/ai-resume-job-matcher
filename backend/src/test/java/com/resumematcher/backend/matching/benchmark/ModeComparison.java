package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.Collection;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.TreeSet;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.matching.EvidenceResumeJobMatcher;
import com.resumematcher.backend.matching.JobRequirementExtractor;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Pair;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;
import com.resumematcher.backend.matching.benchmark.BenchmarkPipeline.JobSkills;
import com.resumematcher.backend.matching.benchmark.RankingMetrics.Candidate;
import com.resumematcher.backend.matching.benchmark.RankingMetrics.SetCounts;

/**
 * Compares matching modes A (original keyword, v1) and B (evidence-based
 * keyword, v2) on the original benchmark and the frozen challenge set.
 * Modes C (semantic) and D (hybrid) need a real embedding model and are
 * reported as not evaluated.
 *
 * <p>Order of work, enforced by this class: v2's two parameters are chosen on
 * the original development split alone ({@link #tune()}); held-out and
 * challenge results are computed only with the chosen values; the production
 * default then follows {@link #SELECTION_RULE}, which was written before any
 * held-out or challenge result for v2 existed.
 */
final class ModeComparison {

	static final double[] LISTED_ONLY_CREDITS = {1.0, 0.75, 0.5, 0.25};
	static final boolean[] PRE_HEADING_POLICIES = {true, false};

	static final String TUNING_RULE = "Highest NDCG@3 on the development split, then pairwise accuracy, NDCG@5 and"
			+ " MRR. Remaining ties keep the value closer to v1 (pre-heading text counted as required; larger"
			+ " listed-only credit).";
	static final String SELECTION_RULE = "keyword-v2 becomes the default only if, against keyword-v1 on both the"
			+ " held-out split and the challenge set, NDCG@3, pairwise accuracy and resume-skill precision are all"
			+ " at least as high. Otherwise keyword-v1 stays the default.";
	static final String NOT_EVALUATED = "NOT EVALUATED: needs a real embedding model. No dedicated, budget-limited"
			+ " provider key was supplied, and mock embeddings would measure nothing.";

	private static final String DEV = "dev";
	private static final String HELD_OUT = "heldout";
	private static final String CHALLENGE = "challenge";

	private final BenchmarkDataset original;
	private final BenchmarkDataset challenge;
	private final ObjectMapper mapper = new ObjectMapper();

	ModeComparison(BenchmarkDataset original, BenchmarkDataset challenge) {
		this.original = original;
		this.challenge = challenge;
	}

	record Tuned(double listedOnlyCredit, boolean preHeadingAsRequired) {
		ImprovedKeywordV2Pipeline pipeline() {
			return new ImprovedKeywordV2Pipeline(listedOnlyCredit, preHeadingAsRequired);
		}
	}

	/** Grid search on the development split only. */
	Tuned tune() {
		Tuned best = null;
		double[] bestKey = null;
		for (boolean pre : PRE_HEADING_POLICIES) {
			for (double credit : LISTED_ONLY_CREDITS) {
				ObjectNode ranking = ranking(original, new ImprovedKeywordV2Pipeline(credit, pre), inSplit(DEV));
				double[] key = {ranking.get("ndcgAt3").asDouble(), ranking.get("pairwiseAccuracy").asDouble(),
						ranking.get("ndcgAt5").asDouble(), ranking.get("mrr").asDouble()};
				if (bestKey == null || compare(key, bestKey) > 0) {
					best = new Tuned(credit, pre);
					bestKey = key;
				}
			}
		}
		return best;
	}

	ObjectNode run() {
		ObjectNode report = mapper.createObjectNode();
		report.put("benchmark", "Synthetic hand-labelled pairs. Offline and deterministic: no AI provider.");
		report.set("modes", modes());

		Tuned tuned = tune();
		report.set("tuning", tuningTable(tuned));
		BenchmarkPipeline a = new LegacyKeywordV1Pipeline();
		BenchmarkPipeline b = tuned.pipeline();

		ObjectNode results = report.putObject("results");
		ObjectNode originalResults = results.putObject("original");
		for (String split : List.of(DEV, HELD_OUT, "all")) {
			Predicate<Job> jobs = "all".equals(split) ? j -> true : inSplit(split);
			originalResults.set(split, compareModes(original, a, b, jobs));
		}
		results.putObject("challenge").set(CHALLENGE, compareModes(challenge, a, b, inSplit(CHALLENGE)));

		ObjectNode errors = report.putObject("errorAnalysis");
		errors.set("original", errorAnalysis(original, a, b));
		errors.set("challenge", errorAnalysis(challenge, a, b));
		ObjectNode coverage = report.putObject("dictionaryCoverage");
		coverage.set("original", coverage(original, a, b));
		coverage.set("challenge", coverage(challenge, a, b));
		report.set("leakage", leakage());
		report.set("selection", selection(results));
		return report;
	}

	private ObjectNode modes() {
		ObjectNode modes = mapper.createObjectNode();
		modes.putObject("A").put("name", "keyword-v1").put("status", "EVALUATED")
				.put("description", "Original keyword matcher, frozen copy (LegacyKeywordV1Pipeline).");
		modes.putObject("B").put("name", EvidenceResumeJobMatcher.KEYWORD_V2).put("status", "EVALUATED")
				.put("description", "Context-aware extraction and evidence-weighted keyword score.");
		modes.putObject("C").put("name", "semantic").put("status", NOT_EVALUATED);
		modes.putObject("D").put("name", "hybrid").put("status", NOT_EVALUATED);
		return modes;
	}

	private ObjectNode tuningTable(Tuned chosen) {
		ObjectNode node = mapper.createObjectNode();
		node.put("split", DEV);
		node.put("rule", TUNING_RULE);
		ArrayNode grid = node.putArray("grid");
		for (boolean pre : PRE_HEADING_POLICIES) {
			for (double credit : LISTED_ONLY_CREDITS) {
				ObjectNode row = grid.addObject();
				row.put("listedOnlyCredit", credit);
				row.put("preHeadingAsRequired", pre);
				ObjectNode ranking = ranking(original, new ImprovedKeywordV2Pipeline(credit, pre), inSplit(DEV));
				for (String metric : List.of("ndcgAt1", "ndcgAt3", "ndcgAt5", "mrr", "pairwiseAccuracy")) {
					row.set(metric, ranking.get(metric));
				}
			}
		}
		node.putObject("chosen").put("listedOnlyCredit", chosen.listedOnlyCredit())
				.put("preHeadingAsRequired", chosen.preHeadingAsRequired());
		return node;
	}

	private ObjectNode compareModes(BenchmarkDataset dataset, BenchmarkPipeline a, BenchmarkPipeline b,
			Predicate<Job> jobs) {
		ObjectNode node = mapper.createObjectNode();
		node.put("jobs", (int) dataset.jobs().stream().filter(jobs).count());
		node.put("pairs", pairs(dataset, jobs).size());
		node.put("resumes", resumes(dataset, jobs).size());
		node.set("A", summary(dataset, a, jobs));
		node.set("B", summary(dataset, b, jobs));
		return node;
	}

	private ObjectNode summary(BenchmarkDataset dataset, BenchmarkPipeline pipeline, Predicate<Job> jobs) {
		ObjectNode node = mapper.createObjectNode();
		SetCounts resumeCounts = new SetCounts(0, 0, 0);
		for (Resume resume : resumes(dataset, jobs)) {
			resumeCounts = resumeCounts.plus(
					RankingMetrics.compare(pipeline.resumeSkills(resume.text()), Set.copyOf(resume.skills())));
		}
		node.set("resumeSkillExtraction", counts(resumeCounts));
		SetCounts any = new SetCounts(0, 0, 0);
		SetCounts required = new SetCounts(0, 0, 0);
		SetCounts preferred = new SetCounts(0, 0, 0);
		for (Job job : dataset.jobs().stream().filter(jobs).toList()) {
			JobSkills parsed = pipeline.jobSkills(job.text());
			any = any.plus(RankingMetrics.compare(union(parsed.required(), parsed.preferred()),
					union(job.required(), job.preferred())));
			required = required.plus(RankingMetrics.compare(parsed.required(), Set.copyOf(job.required())));
			preferred = preferred.plus(RankingMetrics.compare(parsed.preferred(), Set.copyOf(job.preferred())));
		}
		ObjectNode jobNode = node.putObject("jobSkillExtraction");
		jobNode.set("anySection", counts(any));
		jobNode.set("required", counts(required));
		jobNode.set("preferred", counts(preferred));
		node.set("ranking", ranking(dataset, pipeline, jobs));
		node.set("scoreByRelevance", scoreByRelevance(dataset, pipeline, jobs));
		return node;
	}

	ObjectNode ranking(BenchmarkDataset dataset, BenchmarkPipeline pipeline, Predicate<Job> jobs) {
		List<Job> selected = dataset.jobs().stream().filter(jobs).toList();
		double ndcg1 = 0;
		double ndcg3 = 0;
		double ndcg5 = 0;
		double mrr = 0;
		double correct = 0;
		double total = 0;
		int inversions = 0;
		for (Job job : selected) {
			List<Candidate> candidates = candidates(dataset, pipeline, job);
			ndcg1 += RankingMetrics.ndcgAt(candidates, 1);
			ndcg3 += RankingMetrics.ndcgAt(candidates, 3);
			ndcg5 += RankingMetrics.ndcgAt(candidates, 5);
			mrr += RankingMetrics.reciprocalRank(candidates, MatchingBenchmark.RELEVANT);
			double[] ordering = RankingMetrics.pairwiseOrdering(candidates);
			correct += ordering[0];
			total += ordering[1];
			for (Candidate better : candidates) {
				for (Candidate worse : candidates) {
					if (better.relevance() > worse.relevance() && better.score() < worse.score()) {
						inversions++;
					}
				}
			}
		}
		int n = Math.max(1, selected.size());
		ObjectNode node = mapper.createObjectNode();
		node.put("ndcgAt1", round(ndcg1 / n));
		node.put("ndcgAt3", round(ndcg3 / n));
		node.put("ndcgAt5", round(ndcg5 / n));
		node.put("mrr", round(mrr / n));
		node.put("pairwiseAccuracy", round(total == 0 ? 0 : correct / total));
		node.put("orderedPairs", (int) total);
		node.put("inversions", inversions);
		return node;
	}

	ObjectNode scoreByRelevance(BenchmarkDataset dataset, BenchmarkPipeline pipeline, Predicate<Job> jobs) {
		Map<Integer, List<Integer>> scores = new TreeMap<>();
		for (Pair pair : pairs(dataset, jobs)) {
			scores.computeIfAbsent(pair.relevance(), k -> new ArrayList<>())
					.add(pipeline.score(dataset.job(pair.jobId()), dataset.resume(pair.resumeId())));
		}
		ObjectNode node = mapper.createObjectNode();
		scores.forEach((relevance, values) -> node.putObject(String.valueOf(relevance))
				.put("pairs", values.size())
				.put("meanScore", round(values.stream().mapToInt(Integer::intValue).average().orElse(0)))
				.put("minScore", values.stream().mapToInt(Integer::intValue).min().orElse(0))
				.put("maxScore", values.stream().mapToInt(Integer::intValue).max().orElse(0)));
		return node;
	}

	private ObjectNode errorAnalysis(BenchmarkDataset dataset, BenchmarkPipeline a, BenchmarkPipeline b) {
		ObjectNode node = mapper.createObjectNode();
		Map<String, int[]> byTag = new TreeMap<>();
		ArrayNode perResume = node.putArray("resumeErrors");
		for (Resume resume : dataset.resumes()) {
			Set<String> labelled = Set.copyOf(resume.skills());
			Set<String> fromA = a.resumeSkills(resume.text());
			Set<String> fromB = b.resumeSkills(resume.text());
			Set<String> fpA = minus(fromA, labelled);
			Set<String> fnA = minus(labelled, fromA);
			Set<String> fpB = minus(fromB, labelled);
			Set<String> fnB = minus(labelled, fromB);
			for (String tag : resume.tags()) {
				int[] c = byTag.computeIfAbsent(tag, t -> new int[5]);
				c[0]++;
				c[1] += fpA.size();
				c[2] += fnA.size();
				c[3] += fpB.size();
				c[4] += fnB.size();
			}
			if (!fpA.isEmpty() || !fnA.isEmpty() || !fpB.isEmpty() || !fnB.isEmpty()) {
				ObjectNode row = perResume.addObject();
				row.put("resumeId", resume.id());
				row.set("tags", mapper.valueToTree(resume.tags()));
				row.set("falsePositivesA", mapper.valueToTree(fpA));
				row.set("falseNegativesA", mapper.valueToTree(fnA));
				row.set("falsePositivesB", mapper.valueToTree(fpB));
				row.set("falseNegativesB", mapper.valueToTree(fnB));
			}
		}
		ObjectNode tags = node.putObject("resumeErrorsByTag");
		byTag.forEach((tag, c) -> tags.putObject(tag).put("resumes", c[0]).put("falsePositivesA", c[1])
				.put("falseNegativesA", c[2]).put("falsePositivesB", c[3]).put("falseNegativesB", c[4]));
		ArrayNode jobErrors = node.putArray("jobErrorsB");
		for (Job job : dataset.jobs()) {
			JobSkills parsed = b.jobSkills(job.text());
			Set<String> parsedAny = union(parsed.required(), parsed.preferred());
			Set<String> labelledAny = union(job.required(), job.preferred());
			Set<String> wrongSection = new TreeSet<>();
			for (String skill : parsedAny) {
				if (labelledAny.contains(skill) && parsed.required().contains(skill) != job.required().contains(skill)) {
					wrongSection.add(skill);
				}
			}
			Set<String> fp = minus(parsedAny, labelledAny);
			Set<String> fn = minus(labelledAny, parsedAny);
			if (!fp.isEmpty() || !fn.isEmpty() || !wrongSection.isEmpty()) {
				jobErrors.addObject().put("jobId", job.id()).<ObjectNode>set("falsePositives", mapper.valueToTree(fp))
						.<ObjectNode>set("falseNegatives", mapper.valueToTree(fn))
						.set("wrongSection", mapper.valueToTree(wrongSection));
			}
		}
		ArrayNode inversions = node.putArray("rankingInversionsB");
		for (Job job : dataset.jobs()) {
			List<Candidate> candidates = candidates(dataset, b, job);
			for (Candidate better : candidates) {
				for (Candidate worse : candidates) {
					if (better.relevance() > worse.relevance() && better.score() < worse.score()) {
						inversions.addObject().put("jobId", job.id()).put("moreRelevant", describe(better))
								.put("scoredHigher", describe(worse));
					}
				}
			}
		}
		return node;
	}

	private ObjectNode coverage(BenchmarkDataset dataset, BenchmarkPipeline a, BenchmarkPipeline b) {
		int dictionaryClaims = 0;
		int otherClaims = 0;
		int truePositivesA = 0;
		int truePositivesB = 0;
		Set<String> outOfVocabulary = new TreeSet<>();
		for (Resume resume : dataset.resumes()) {
			Set<String> labelled = Set.copyOf(resume.skills());
			dictionaryClaims += labelled.size();
			otherClaims += resume.oovSkills().size();
			outOfVocabulary.addAll(resume.oovSkills());
			truePositivesA += RankingMetrics.compare(a.resumeSkills(resume.text()), labelled).truePositives();
			truePositivesB += RankingMetrics.compare(b.resumeSkills(resume.text()), labelled).truePositives();
		}
		for (Job job : dataset.jobs()) {
			outOfVocabulary.addAll(job.oovRequired());
			outOfVocabulary.addAll(job.oovPreferred());
		}
		int allClaims = dictionaryClaims + otherClaims;
		ObjectNode node = mapper.createObjectNode();
		node.put("resumeClaimsWithDictionaryEntry", dictionaryClaims);
		node.put("resumeClaimsWithoutDictionaryEntry", otherClaims);
		node.put("dictionaryCoverageOfClaims", round((double) dictionaryClaims / Math.max(1, allClaims)));
		node.put("recallOfDictionaryClaimsA", round((double) truePositivesA / Math.max(1, dictionaryClaims)));
		node.put("recallOfDictionaryClaimsB", round((double) truePositivesB / Math.max(1, dictionaryClaims)));
		node.put("recallOfAllLabelledClaimsA", round((double) truePositivesA / Math.max(1, allClaims)));
		node.put("recallOfAllLabelledClaimsB", round((double) truePositivesB / Math.max(1, allClaims)));
		node.set("skillsWithoutDictionaryEntry", mapper.valueToTree(outOfVocabulary));
		return node;
	}

	private ObjectNode leakage() {
		ObjectNode node = mapper.createObjectNode();
		Set<String> devResumes = resumeIds(original, inSplit(DEV));
		Set<String> heldOutResumes = resumeIds(original, inSplit(HELD_OUT));
		Set<String> shared = new TreeSet<>(devResumes);
		shared.retainAll(heldOutResumes);
		node.put("heldOutResumes", heldOutResumes.size());
		node.set("heldOutResumesAlsoInDevPairs", mapper.valueToTree(shared));
		node.put("note", "Held-out jobs are unseen by tuning, but these resumes' texts also appear in development"
				+ " pairs, so rules written from development errors have seen them.");
		Set<String> originalTexts = new LinkedHashSet<>();
		original.jobs().forEach(j -> originalTexts.add(j.text().strip()));
		original.resumes().forEach(r -> originalTexts.add(r.text().strip()));
		long sharedTexts = challenge.jobs().stream().filter(j -> originalTexts.contains(j.text().strip())).count()
				+ challenge.resumes().stream().filter(r -> originalTexts.contains(r.text().strip())).count();
		Set<String> originalIds = new LinkedHashSet<>();
		original.jobs().forEach(j -> originalIds.add(j.id()));
		original.resumes().forEach(r -> originalIds.add(r.id()));
		long sharedIds = challenge.jobs().stream().filter(j -> originalIds.contains(j.id())).count()
				+ challenge.resumes().stream().filter(r -> originalIds.contains(r.id())).count();
		node.put("challengeTextsAlsoInOriginal", (int) sharedTexts);
		node.put("challengeIdsAlsoInOriginal", (int) sharedIds);
		node.put("challengeBlind", false);
		return node;
	}

	private ObjectNode selection(ObjectNode results) {
		ObjectNode node = mapper.createObjectNode();
		node.put("rule", SELECTION_RULE);
		boolean v2 = true;
		Map<String, ObjectNode> checks = new LinkedHashMap<>();
		checks.put(HELD_OUT, (ObjectNode) results.at("/original/" + HELD_OUT));
		checks.put(CHALLENGE, (ObjectNode) results.at("/challenge/" + CHALLENGE));
		for (Map.Entry<String, ObjectNode> check : checks.entrySet()) {
			ObjectNode row = node.putObject(check.getKey());
			for (String metric : List.of("/ranking/ndcgAt3", "/ranking/pairwiseAccuracy",
					"/resumeSkillExtraction/precision")) {
				double a = check.getValue().at("/A" + metric).asDouble();
				double b = check.getValue().at("/B" + metric).asDouble();
				row.putObject(metric.substring(metric.lastIndexOf('/') + 1)).put("A", a).put("B", b)
						.put("notWorse", b >= a);
				v2 &= b >= a;
			}
		}
		node.put("defaultScoringVersion", v2 ? EvidenceResumeJobMatcher.KEYWORD_V2 : "keyword-v1");
		return node;
	}

	private static int compare(double[] key, double[] best) {
		for (int i = 0; i < key.length; i++) {
			int c = Double.compare(key[i], best[i]);
			if (c != 0) {
				return c;
			}
		}
		// Ties keep the earlier, more v1-like grid entry.
		return 0;
	}

	private List<Candidate> candidates(BenchmarkDataset dataset, BenchmarkPipeline pipeline, Job job) {
		return dataset.pairs().stream().filter(p -> p.jobId().equals(job.id()))
				.map(p -> new Candidate(p.resumeId(), p.relevance(),
						pipeline.score(job, dataset.resume(p.resumeId()))))
				.toList();
	}

	static Predicate<Job> inSplit(String split) {
		return j -> j.split().equals(split);
	}

	private static List<Pair> pairs(BenchmarkDataset dataset, Predicate<Job> jobs) {
		Set<String> ids = new LinkedHashSet<>();
		dataset.jobs().stream().filter(jobs).forEach(j -> ids.add(j.id()));
		return dataset.pairs().stream().filter(p -> ids.contains(p.jobId())).toList();
	}

	private static Set<String> resumeIds(BenchmarkDataset dataset, Predicate<Job> jobs) {
		Set<String> ids = new TreeSet<>();
		pairs(dataset, jobs).forEach(p -> ids.add(p.resumeId()));
		return ids;
	}

	private static List<Resume> resumes(BenchmarkDataset dataset, Predicate<Job> jobs) {
		Set<String> ids = resumeIds(dataset, jobs);
		return dataset.resumes().stream().filter(r -> ids.contains(r.id())).toList();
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

	private static String describe(Candidate candidate) {
		return candidate.resumeId() + " (relevance " + candidate.relevance() + ", score " + candidate.score() + ")";
	}

	private static Set<String> union(Collection<String> a, Collection<String> b) {
		Set<String> result = new TreeSet<>(a);
		result.addAll(b);
		return result;
	}

	private static Set<String> minus(Collection<String> a, Collection<String> b) {
		Set<String> result = new TreeSet<>(a);
		result.removeAll(b);
		return result;
	}

	private static double round(double value) {
		return MatchingBenchmark.round(value);
	}

	/** The production defaults the tuning must agree with. */
	static Tuned productionDefaults() {
		return new Tuned(EvidenceResumeJobMatcher.DEFAULT_LISTED_ONLY_CREDIT,
				JobRequirementExtractor.DEFAULT_PRE_HEADING_AS_REQUIRED);
	}

}
