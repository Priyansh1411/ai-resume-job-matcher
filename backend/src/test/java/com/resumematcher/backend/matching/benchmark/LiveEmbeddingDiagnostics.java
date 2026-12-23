package com.resumematcher.backend.matching.benchmark;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.function.Predicate;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.fasterxml.jackson.databind.node.ArrayNode;
import com.fasterxml.jackson.databind.node.ObjectNode;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Job;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Pair;
import com.resumematcher.backend.matching.benchmark.BenchmarkDataset.Resume;

/**
 * Where the scoring modes differ, for a person to read: pairwise ordering by
 * resume tag, every ordered pair that a mode orders differently from the
 * baseline mode, and per-case scores and ranks for resumes with a challenge
 * tag (keyword stuffing, synonyms, paraphrase, negation, ...).
 *
 * <p>Descriptive only. The slices are small (often a handful of pairs), they
 * were not used to choose anything, and the tags were assigned by the same
 * author who labelled the relevance.
 */
final class LiveEmbeddingDiagnostics {

	/** Tags that describe a level of fit rather than a difficulty. */
	static final Set<String> FIT_TAGS = Set.of("strong", "partial", "unrelated");

	private final ObjectMapper mapper = new ObjectMapper();

	/** One ordered pair of resumes for a job: {@code better} has the higher label. */
	private record Ordered(Job job, Pair better, Pair worse) {
	}

	/**
	 * @param modes    mode name to pipeline, in report order
	 * @param baseline the mode the others are compared with
	 */
	ObjectNode diagnose(BenchmarkDataset dataset, Predicate<Job> jobs, Map<String, BenchmarkPipeline> modes,
			String baseline) {
		List<Job> selected = dataset.jobs().stream().filter(jobs).toList();
		Map<String, Map<String, Integer>> scores = new LinkedHashMap<>();
		List<Ordered> ordered = new ArrayList<>();
		List<Pair> pairs = new ArrayList<>();
		for (Job job : selected) {
			List<Pair> forJob = dataset.pairs().stream().filter(p -> p.jobId().equals(job.id())).toList();
			pairs.addAll(forJob);
			for (Map.Entry<String, BenchmarkPipeline> mode : modes.entrySet()) {
				for (Pair pair : forJob) {
					scores.computeIfAbsent(mode.getKey(), k -> new LinkedHashMap<>())
							.put(key(pair), mode.getValue().score(job, dataset.resume(pair.resumeId())));
				}
			}
			for (int i = 0; i < forJob.size(); i++) {
				for (int j = i + 1; j < forJob.size(); j++) {
					Pair a = forJob.get(i);
					Pair b = forJob.get(j);
					if (a.relevance() != b.relevance()) {
						ordered.add(a.relevance() > b.relevance() ? new Ordered(job, a, b) : new Ordered(job, b, a));
					}
				}
			}
		}

		ObjectNode node = mapper.createObjectNode();
		node.put("orderedPairs", ordered.size());
		node.set("byTag", byTag(dataset, ordered, scores));
		ObjectNode changes = node.putObject("pairChangesVs" + baseline);
		for (String mode : modes.keySet()) {
			if (!mode.equals(baseline)) {
				changes.set(mode, changes(dataset, ordered, scores, baseline, mode));
			}
		}
		node.set("challengeTagCases", cases(dataset, pairs, scores));
		return node;
	}

	private ObjectNode byTag(BenchmarkDataset dataset, List<Ordered> ordered, Map<String, Map<String, Integer>> scores) {
		Set<String> tags = new TreeSet<>();
		ordered.forEach(o -> {
			tags.addAll(tags(dataset, o.better()));
			tags.addAll(tags(dataset, o.worse()));
		});
		ObjectNode node = mapper.createObjectNode();
		for (String tag : tags) {
			List<Ordered> slice = ordered.stream()
					.filter(o -> tags(dataset, o.better()).contains(tag) || tags(dataset, o.worse()).contains(tag))
					.toList();
			ObjectNode forTag = node.putObject(tag);
			forTag.put("orderedPairs", slice.size());
			for (String mode : scores.keySet()) {
				double correct = 0;
				int inversions = 0;
				int ties = 0;
				for (Ordered o : slice) {
					int outcome = outcome(scores.get(mode), o);
					correct += outcome == 2 ? 1 : outcome == 1 ? 0.5 : 0;
					inversions += outcome == 0 ? 1 : 0;
					ties += outcome == 1 ? 1 : 0;
				}
				forTag.putObject(mode).put("pairwiseAccuracy", MatchingBenchmark.round(correct / slice.size()))
						.put("inversions", inversions).put("ties", ties);
			}
		}
		return node;
	}

	private ObjectNode changes(BenchmarkDataset dataset, List<Ordered> ordered,
			Map<String, Map<String, Integer>> scores, String baseline, String mode) {
		ObjectNode node = mapper.createObjectNode();
		ArrayNode improved = mapper.createArrayNode();
		ArrayNode worsened = mapper.createArrayNode();
		for (Ordered o : ordered) {
			int before = outcome(scores.get(baseline), o);
			int after = outcome(scores.get(mode), o);
			if (before != after) {
				ObjectNode row = (after > before ? improved : worsened).addObject();
				row.put("jobId", o.job().id());
				row.put("moreRelevant", o.better().resumeId()).put("moreRelevantLabel", o.better().relevance());
				row.put("lessRelevant", o.worse().resumeId()).put("lessRelevantLabel", o.worse().relevance());
				row.set("tags", mapper.valueToTree(union(tags(dataset, o.better()), tags(dataset, o.worse()))));
				row.put(baseline, scores.get(baseline).get(key(o.better())) + " vs "
						+ scores.get(baseline).get(key(o.worse())));
				row.put(mode, scores.get(mode).get(key(o.better())) + " vs " + scores.get(mode).get(key(o.worse())));
				row.put("from", OUTCOMES[before]).put("to", OUTCOMES[after]);
			}
		}
		node.put("improved", improved.size());
		node.put("worsened", worsened.size());
		node.set("improvedPairs", improved);
		node.set("worsenedPairs", worsened);
		return node;
	}

	private ArrayNode cases(BenchmarkDataset dataset, List<Pair> pairs, Map<String, Map<String, Integer>> scores) {
		ArrayNode rows = mapper.createArrayNode();
		for (Pair pair : pairs) {
			Set<String> challengeTags = new TreeSet<>(tags(dataset, pair));
			challengeTags.removeAll(FIT_TAGS);
			if (challengeTags.isEmpty()) {
				continue;
			}
			List<Pair> forJob = pairs.stream().filter(p -> p.jobId().equals(pair.jobId())).toList();
			ObjectNode row = rows.addObject();
			row.put("jobId", pair.jobId()).put("resumeId", pair.resumeId()).put("label", pair.relevance());
			row.set("tags", mapper.valueToTree(challengeTags));
			row.put("candidatesInJob", forJob.size());
			row.put("idealRank", 1 + forJob.stream().filter(p -> p.relevance() > pair.relevance()).count());
			ObjectNode byMode = row.putObject("modes");
			for (String mode : scores.keySet()) {
				int score = scores.get(mode).get(key(pair));
				long rank = 1 + forJob.stream().filter(p -> scores.get(mode).get(key(p)) > score).count();
				byMode.putObject(mode).put("score", score).put("rank", rank);
			}
		}
		return rows;
	}

	private static final String[] OUTCOMES = {"inverted", "tied", "correct"};

	/** 2 when the more relevant resume scores higher, 1 on a tie, 0 when inverted. */
	private static int outcome(Map<String, Integer> scores, Ordered o) {
		int better = scores.get(key(o.better()));
		int worse = scores.get(key(o.worse()));
		return better > worse ? 2 : better == worse ? 1 : 0;
	}

	private static String key(Pair pair) {
		return pair.jobId() + "/" + pair.resumeId();
	}

	private static List<String> tags(BenchmarkDataset dataset, Pair pair) {
		Resume resume = dataset.resume(pair.resumeId());
		return resume.tags() == null ? List.of() : resume.tags();
	}

	private static Set<String> union(List<String> a, List<String> b) {
		Set<String> result = new TreeSet<>(a);
		result.addAll(b);
		return result;
	}

}
