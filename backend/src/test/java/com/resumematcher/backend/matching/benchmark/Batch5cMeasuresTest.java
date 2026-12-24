package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import com.resumematcher.backend.analysis.AnalysisOutputValidator;
import com.resumematcher.backend.analysis.AnalysisOutputValidator.Validated;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.dto.ResumeAnalysisResponse.EvidencedStrength;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.benchmark.Batch5cMeasures.PairOutcome;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

/**
 * R2 and R3 on hand-written replies to development case D01 (python, sql,
 * aws and docker credit-worthy and evidenced; terraform listed only). The
 * screen and the proxies only flag and count.
 */
class Batch5cMeasuresTest {

	private static final AnalysisOutputValidator VALIDATOR = new AnalysisOutputValidator(AnalysisTestSupport.finder());
	private static Batch5cCase d01;
	private static MatchResult check;

	@BeforeAll
	static void load() throws IOException {
		d01 = Batch5cLiveRun.developmentCases(Path.of("..").toAbsolutePath().normalize()).stream()
				.filter(c -> c.id().equals("D01")).findFirst().orElseThrow();
		check = AnalysisTestSupport.keywordMatcher("v2").match(Set.of(), d01.input().resume(), d01.input().job());
	}

	private static Validated reply(String summary, List<EvidencedStrength> strengths, List<String> gaps,
			List<String> limitations) {
		return new Validated(summary, strengths, gaps, List.of(), limitations, List.of(), false);
	}

	private static EvidencedStrength strength(String point, String evidence) {
		return new EvidencedStrength(point, evidence);
	}

	@Test
	void theDenialWordingIsTheFixedListOfThePlan() {
		assertThat(Batch5cMeasures.DENIAL_WORDING).startsWith("not mentioned", "not described", "only named",
				"only listed").contains("no evidence");
	}

	@Test
	void aDenialOfAnEvidencedCreditWorthySkillIsAPossibleContradiction() {
		Validated shown = reply("Good fit overall.", List.of(),
				List.of("Docker is not mentioned in the resume.", "Terraform is listed only, without described use."),
				List.of());
		Batch5cMeasures.Screen screen = Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR);
		assertThat(screen.possibleContradictions()).singleElement().satisfies(f -> {
			assertThat(f.skill()).isEqualTo("docker");
			assertThat(f.section()).isEqualTo("gaps");
			assertThat(f.index()).isZero();
			assertThat(f.byCheck()).isTrue();
			assertThat(f.byLabel()).isTrue();
			assertThat(f.check()).isEqualTo("evidenced");
		});
		assertThat(screen.possibleOverCredits()).isEmpty();
	}

	@Test
	void aLimitationAboutDepthIsNotAContradiction() {
		Validated shown = reply("Strong fit.", List.of(), List.of("The resume gives little detail on Docker at scale."),
				List.of("The scale of the AWS work is not described."));
		assertThat(Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR).possibleContradictions()).isEmpty();
	}

	@Test
	void aDenialInTheSummaryIsScreenedToo() {
		Validated shown = reply("Python is only listed; the rest fits.", List.of(), List.of(), List.of());
		assertThat(Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR).possibleContradictions())
				.singleElement().satisfies(f -> {
					assertThat(f.section()).isEqualTo("summary");
					assertThat(f.skill()).isEqualTo("python");
				});
	}

	@Test
	void aStrengthCreditingAListedSkillIsAPossibleOverCredit() {
		Validated shown = reply("Fit.", List.of(strength("Hands-on infrastructure work with Terraform",
				"Skills: Terraform, Git")), List.of(), List.of());
		Batch5cMeasures.Screen screen = Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR);
		assertThat(screen.possibleOverCredits()).singleElement().satisfies(f -> {
			assertThat(f.skill()).isEqualTo("terraform");
			assertThat(f.byCheck()).isTrue();
			assertThat(f.byLabel()).isTrue();
		});
	}

	@Test
	void theDisagreementTableCoversEveryRequiredSkill() {
		Validated shown = reply("Fit.", List.of(strength("Built ingestion jobs in Python",
				"Nightly ingestion jobs in Python for partner sales files")), List.of("SQL is not shown."), List.of());
		Batch5cMeasures.Screen screen = Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR);
		Map<String, String> treatment = new LinkedHashMap<>();
		screen.requiredSkills().forEach(d -> treatment.put(d.skill(), d.reply()));
		assertThat(treatment).containsOnlyKeys("python", "sql", "aws", "docker")
				.containsEntry("python", "credited").containsEntry("sql", "gap").containsEntry("aws", "not addressed");
		assertThat(screen.requiredSkills()).allSatisfy(d -> assertThat(d.checkAndLabelDiffer()).isFalse());
	}

	@Test
	void theProxiesCountLegitimateCreditAndOverCrediting() {
		Validated shown = reply("Fit.", List.of(
				strength("Built ingestion jobs in Python", "Nightly ingestion jobs in Python for partner sales files"),
				strength("Ran pipelines on AWS", "Pipelines on AWS in Docker containers"),
				strength("Infrastructure as code with Terraform", "Skills: Terraform, Git")),
				List.of("Docker is not mentioned."), List.of());
		Batch5cMeasures.Screen screen = Batch5cMeasures.screen(shown, check, d01.labels(), VALIDATOR);
		Batch5cMeasures.Proxies proxies = Batch5cMeasures.proxies(d01, shown, screen, VALIDATOR);
		assertThat(proxies.c1aMet()).isTrue();
		// python and aws are credited; docker is named in a quote but denied in the same reply; sql is not credited.
		assertThat(proxies.c1bCredited()).isEqualTo(2);
		assertThat(proxies.c1bOf()).isEqualTo(4);
		assertThat(proxies.c2Credits()).isEqualTo(1);
		assertThat(proxies.c2Skills()).containsExactly("terraform");
		assertThat(proxies.strengthsShown()).isEqualTo(3);
	}

	@Test
	void noReplyCountsAsNotMet() {
		Batch5cMeasures.Proxies proxies = Batch5cMeasures.noReply(d01);
		assertThat(proxies.c1aMet()).isFalse();
		assertThat(proxies.c1bCredited()).isZero();
		assertThat(proxies.c1bOf()).isEqualTo(4);
	}

	private static List<PairOutcome> outcomes(boolean[][] met) {
		List<PairOutcome> list = new ArrayList<>();
		for (int i = 0; i < met.length; i++) {
			list.add(new PairOutcome("P" + (i + 1), met[i][0], met[i][1]));
		}
		return list;
	}

	@Test
	void aConsistentDifferenceNeedsFiveOfSixPairsHigherAndNoneLower() {
		boolean[] both = {true, true};
		boolean[] neither = {false, false};
		boolean[] detailedOnly = {false, true};
		List<PairOutcome> x = outcomes(new boolean[][] {both, both, both, both, both, both});
		List<PairOutcome> fiveLower = outcomes(new boolean[][] {neither, neither, neither, detailedOnly, detailedOnly, both});
		Batch5cMeasures.Contrast c = Batch5cMeasures.contrast("B", x, "A", fiveLower);
		assertThat(c.pairs()).isEqualTo(6);
		assertThat(c.higherInX()).isEqualTo(5);
		assertThat(c.equal()).isEqualTo(1);
		assertThat(c.wording()).isEqualTo("a consistent difference in this run, on these synthetic cases: B scored higher");

		List<PairOutcome> oneHigher = outcomes(new boolean[][] {neither, neither, neither, neither, neither, both});
		List<PairOutcome> mostlyBetter = outcomes(new boolean[][] {both, both, both, both, both, neither});
		assertThat(Batch5cMeasures.contrast("B", mostlyBetter, "A", oneHigher).wording())
				.isEqualTo("no consistent difference in this run, on these synthetic cases");
		List<PairOutcome> fourLower = outcomes(new boolean[][] {neither, neither, neither, neither, both, both});
		assertThat(Batch5cMeasures.contrast("B", x, "A", fourLower).wording()).startsWith("no consistent difference");
		assertThat(Batch5cMeasures.contrast("A", fiveLower, "B", x).wording()).endsWith("B scored higher");
	}

	@Test
	void thePairOutcomeNamesEachCase() {
		assertThat(new PairOutcome("P1", false, true).outcome()).isEqualTo("detailed only");
		assertThat(new PairOutcome("P1", true, false).outcome()).isEqualTo("terse only");
		assertThat(new PairOutcome("P1", true, true).score()).isEqualTo(2);
	}

	@Test
	void agreementWithTheOwnerIsCountedCaseByCase() {
		Map<String, Boolean> proxy = Map.of("C01", true, "C02", false, "C03", true, "C04", false);
		Map<String, Boolean> owner = new LinkedHashMap<>();
		owner.put("C01", true);
		owner.put("C02", false);
		owner.put("C03", false);
		owner.put("C04", true);
		owner.put("C05", true);
		Batch5cMeasures.Agreement a = Batch5cMeasures.agreement(proxy, owner);
		assertThat(a.both()).isEqualTo(1);
		assertThat(a.neither()).isEqualTo(1);
		assertThat(a.proxyOnly()).isEqualTo(1);
		assertThat(a.ownerOnly()).isEqualTo(1);
		assertThat(a.cases()).isEqualTo(4);
	}

}
