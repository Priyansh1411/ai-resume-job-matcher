package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.stream.Stream;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.matching.benchmark.Batch5cMeasures.Contrast;
import com.resumematcher.backend.matching.benchmark.Batch5cMeasures.PairOutcome;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.Test;

/**
 * Plan section 6.4's descriptive 2 × 2, read from the private P3 arm
 * reports. It was written before the reveal, so the analysis was fixed
 * before any held-out result existed. After P3, in Terminal:
 *
 * <pre>
 * ./mvnw test -Dtest=Batch5cComparison -Drjm.5c.reports="$HOME/.resume-match-eval/batch5c/reports"
 * </pre>
 *
 * <p>It only reads, and it prints counts, pair outcomes and the
 * pre-registered wording, never model text. It uses each arm's one
 * complete report. The proxies are not gates, and the owner's arm B
 * judgments are not part of it. Without the property it does nothing, so
 * it never runs in an ordinary build.
 */
class Batch5cComparison {

	private static final ObjectMapper MAPPER = new ObjectMapper();
	private static final List<Step> ARMS = List.of(Step.P3_ARM_A, Step.P3_ARM_B, Step.P3_ARM_C, Step.P3_ARM_D);
	/** Plan section 6.4's four contrasts, in its order. */
	private static final List<String[]> CONTRASTS = List.of(new String[] {"A", "B", "prompt effect on gpt-6-luna"},
			new String[] {"C", "D", "prompt effect on gpt-4o-mini"}, new String[] {"A", "C", "model effect under v2"},
			new String[] {"B", "D", "model effect under v3"});

	@Test
	void compare() throws IOException {
		String folder = System.getProperty("rjm.5c.reports", "");
		Assumptions.assumeTrue(!folder.isBlank(), "Runs only with -Drjm.5c.reports=<the private reports folder>");
		System.out.println(report(Path.of(folder)));
	}

	/** One arm's proxies, as its report records them. */
	record Arm(String arm, String model, String promptVersion, int strongCases, int strongCasesWithProxyC1a,
			int proxyC1bCredited, int proxyC1bOf, int proxyC2Credits, String referenceLabels,
			boolean humanConfirmedGroundTruth, List<PairOutcome> pairs) {

		long detailedOnly() {
			return pairs.stream().filter(p -> "detailed only".equals(p.outcome())).count();
		}
	}

	/** The printed comparison; refuses, naming the reason, unless arms A and B each have one complete report. */
	static String report(Path reports) throws IOException {
		Map<String, Arm> arms = new LinkedHashMap<>();
		for (Step step : ARMS) {
			List<JsonNode> complete = completeReports(reports, step);
			if (complete.size() > 1) {
				throw new IllegalStateException(step.id + " has " + complete.size()
						+ " complete reports; compare needs exactly one");
			}
			if (complete.size() == 1) {
				arms.put(step.arm, arm(step.arm, complete.get(0)));
			}
		}
		for (String needed : List.of("A", "B")) {
			if (!arms.containsKey(needed)) {
				throw new IllegalStateException("arm " + needed + " has no complete report in " + reports);
			}
		}
		if (arms.containsKey("C") != arms.containsKey("D")) {
			throw new IllegalStateException("arms C and D run together: only one has a complete report");
		}
		return text(arms);
	}

	private static List<JsonNode> completeReports(Path reports, Step step) throws IOException {
		List<JsonNode> complete = new ArrayList<>();
		String prefix = "batch5c-" + step.id + "-";
		try (Stream<Path> files = Files.list(reports)) {
			for (Path file : files.sorted().toList()) {
				String name = file.getFileName().toString();
				if (name.startsWith(prefix) && name.endsWith(".json")) {
					JsonNode report = MAPPER.readTree(file.toFile());
					if (report.path("stepComplete").asBoolean(false)) {
						complete.add(report);
					}
				}
			}
		}
		return complete;
	}

	static Arm arm(String arm, JsonNode report) {
		JsonNode result = report.path("result");
		JsonNode proxies = result.path("proxies");
		List<PairOutcome> pairs = new ArrayList<>();
		for (JsonNode pair : proxies.path("pairs")) {
			String outcome = pair.path("outcome").asText();
			boolean terse = outcome.equals("both") || outcome.equals("terse only");
			boolean detailed = outcome.equals("both") || outcome.equals("detailed only");
			if (!terse && !detailed && !outcome.equals("neither")) {
				throw new IllegalStateException("arm " + arm + ": unknown pair outcome " + outcome);
			}
			pairs.add(new PairOutcome(pair.path("pair").asText(), terse, detailed));
		}
		pairs.sort((x, y) -> x.pair().compareTo(y.pair()));
		JsonNode provenance = result.path("labelProvenance");
		return new Arm(arm, result.path("model").asText(), result.path("promptVersion").asText(),
				proxies.path("strongCases").asInt(), proxies.path("strongCasesWithProxyC1a").asInt(),
				proxies.path("proxyC1bCredited").asInt(), proxies.path("proxyC1bOf").asInt(),
				proxies.path("proxyC2Credits").asInt(), provenance.path("referenceLabels").asText(),
				provenance.path("humanConfirmedGroundTruth").asBoolean(true), List.copyOf(pairs));
	}

	static String text(Map<String, Arm> arms) {
		List<String> pairIds = arms.get("A").pairs().stream().map(PairOutcome::pair).toList();
		arms.values().forEach(a -> {
			if (!a.pairs().stream().map(PairOutcome::pair).toList().equals(pairIds)) {
				throw new IllegalStateException("arm " + a.arm() + " has other pairs than arm A");
			}
		});
		StringBuilder out = new StringBuilder("Batch 5C P3: the descriptive 2 × 2 (plan section 6.4)\n");
		out.append("Automated proxies, not gates; arm B's gates need the owner's review. Descriptive only, ")
				.append(Batch5cMeasures.QUALIFIER).append("; no significance test.\n");
		for (Arm a : arms.values()) {
			out.append("Arm ").append(a.arm()).append(" (").append(a.model()).append(", ").append(a.promptVersion())
					.append("): strong cases with proxy C1a ").append(a.strongCasesWithProxyC1a()).append(" of ")
					.append(a.strongCases()).append("; proxy C1b ").append(a.proxyC1bCredited()).append(" of ")
					.append(a.proxyC1bOf()).append("; proxy C2 ").append(a.proxyC2Credits())
					.append("; pairs with the detailed case only ").append(a.detailedOnly()).append(" of ")
					.append(a.pairs().size()).append(". Labels: ").append(a.referenceLabels())
					.append(a.humanConfirmedGroundTruth() ? " (marked human-confirmed: check the report)" : "")
					.append(".\n");
		}
		out.append("Pair scores (cases with proxy credit, 0 to 2)");
		arms.keySet().forEach(arm -> out.append(" | ").append(arm));
		if (arms.containsKey("D")) {
			out.append(" | B-A | D-C");
		}
		out.append('\n');
		Map<String, Map<String, Integer>> scores = new TreeMap<>();
		arms.values().forEach(a -> a.pairs().forEach(
				p -> scores.computeIfAbsent(p.pair(), k -> new LinkedHashMap<>()).put(a.arm(), p.score())));
		scores.forEach((pair, byArm) -> {
			out.append(pair);
			byArm.values().forEach(s -> out.append(" | ").append(s));
			if (byArm.containsKey("D")) {
				out.append(" | ").append(signed(byArm.get("B") - byArm.get("A"))).append(" | ")
						.append(signed(byArm.get("D") - byArm.get("C")));
			}
			out.append('\n');
		});
		for (String[] c : CONTRASTS) {
			if (!arms.containsKey(c[0]) || !arms.containsKey(c[1])) {
				out.append(c[0]).append(" against ").append(c[1]).append(" (").append(c[2])
						.append("): not run, arms C and D were dropped\n");
				continue;
			}
			Contrast r = Batch5cMeasures.contrast(c[0], arms.get(c[0]).pairs(), c[1], arms.get(c[1]).pairs());
			out.append(c[0]).append(" against ").append(c[1]).append(" (").append(c[2]).append("): ")
					.append(r.higherInX()).append(" pairs higher in ").append(c[0]).append(", ").append(r.higherInY())
					.append(" higher in ").append(c[1]).append(", ").append(r.equal()).append(" equal, of ")
					.append(r.pairs()).append(": ").append(r.wording()).append('\n');
		}
		if (arms.containsKey("D")) {
			out.append("Interaction: shown only by the B-A and D-C columns above, pair by pair; not summarised.\n");
		}
		return out.toString();
	}

	private static String signed(int n) {
		return n > 0 ? "+" + n : String.valueOf(n);
	}

}
