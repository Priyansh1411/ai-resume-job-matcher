package com.resumematcher.backend.matching.benchmark;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.attribute.PosixFilePermissions;
import java.time.Clock;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.matching.benchmark.Batch5cHeldout.Freeze;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Design;
import com.resumematcher.backend.matching.benchmark.Batch5cProtocol.Step;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

/**
 * The configuration templates in docs/batch5c-protocol.md, checked offline
 * as the owner would use them: the live check-only mode, with the committed
 * freeze and a dummy key that is never read. Nothing is sent.
 */
class Batch5cProtocolDocTest {

	private static final Path REPOSITORY = Path.of("..").toAbsolutePath().normalize();
	private static final Path PROTOCOL = REPOSITORY.resolve("docs/batch5c-protocol.md");
	private static final String PLACEHOLDER = "/Users/<you>/.resume-match-eval/batch5c";
	private static final Clock CLOCK = Clock.fixed(Instant.parse("2026-12-27T12:00:00Z"), ZoneOffset.UTC);

	@TempDir
	Path temp;

	private String luna() throws IOException {
		Matcher block = Pattern.compile("`luna.properties`, for every `gpt-6-luna` step:\\s*```properties\\n(.*?)```",
				Pattern.DOTALL).matcher(Files.readString(PROTOCOL, StandardCharsets.UTF_8));
		assertThat(block.find()).as("the luna.properties template").isTrue();
		return block.group(1);
	}

	/** As section 3 says: the model changed, the reasoning-effort line removed. */
	private static String mini(String luna) {
		List<String> lines = new ArrayList<>();
		for (String line : luna.split("\n")) {
			if (line.startsWith("chat.api.reasoning-effort=")) {
				continue;
			}
			lines.add(line.equals("chat.api.model=gpt-6-luna") ? "chat.api.model=gpt-4o-mini" : line);
		}
		return String.join("\n", lines) + "\n";
	}

	private Path install(String template, String name) throws IOException {
		Path root = temp.resolve("batch5c");
		Path key = root.resolve("key/openai.key");
		if (!Files.exists(key)) {
			Files.createDirectories(key.getParent(),
					PosixFilePermissions.asFileAttribute(PosixFilePermissions.fromString("rwx------")));
			Files.writeString(key, "not a key: check-only never reads it");
			Files.setPosixFilePermissions(key, PosixFilePermissions.fromString("rw-------"));
		}
		Path file = root.resolve(name);
		Files.writeString(file, template.replace(PLACEHOLDER, root.toString()));
		return file;
	}

	private static String checkOnly(Path file, Step step) throws IOException {
		return Batch5cLiveRun.checkOnly(file, step, REPOSITORY, false, Freeze.committed(REPOSITORY), CLOCK);
	}

	@Test
	void theTemplatesPassTheLiveCheckOnlyForP1() throws IOException {
		String luna = luna();
		assertThat(luna).contains(PLACEHOLDER).doesNotContain("sk-");
		Path lunaFile = install(luna, "luna.properties");
		Path miniFile = install(mini(luna), "mini.properties");

		assertThat(checkOnly(lunaFile, Step.P1_LUNA)).contains("Would send at most 2 requests")
				.contains("at most 2 by the end of this step").contains("READY")
				.contains("Nothing was sent and the key file was not read");
		assertThat(checkOnly(miniFile, Step.P1_MINI)).contains("Would send at most 2 requests")
				.contains("NOT RUNNABLE YET: p1-schema-luna has not passed yet");
		assertThat(Files.exists(temp.resolve("batch5c/ledger/ledger.json"))).as("no attempt recorded").isFalse();
	}

	@Test
	void p2ReportsTheMissingHeldOutCommitment() throws IOException {
		String out = checkOnly(install(luna(), "luna.properties"), Step.P2_DEVELOPMENT);
		assertThat(out).contains("NOT RUNNABLE YET").contains("the held-out manifest is not committed yet")
				.contains("the sealed archive's hash is not committed yet")
				.contains("p1-schema-luna has not passed yet");
	}

	@Test
	void theP1CapsAreThePlansBound() throws IOException {
		Properties p = new Properties();
		p.load(new java.io.StringReader(luna()));
		assertThat(p.getProperty("ai.budget.max-total-requests")).isEqualTo("4");
		assertThat(p.getProperty("ai.budget.max-chat-requests")).isEqualTo("4");
		assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-input-tokens")))
				.isEqualTo(4 * Batch5cProtocol.MAX_INPUT_TOKENS_PER_REQUEST);
		assertThat(Long.parseLong(p.getProperty("ai.budget.max-chat-output-tokens")))
				.isEqualTo(2L * Batch5cProtocol.MINIMAL_OUTPUT_CAP + 2L * Batch5cProtocol.OUTPUT_CAP);
		assertThat(new BigDecimal(p.getProperty("ai.budget.max-cost-usd")))
				.isEqualByComparingTo(Batch5cProtocol.P1_WORST_CASE_USD);
		assertThat(p.getProperty(Batch5cProtocol.APPROVED_RERUNS)).isEqualTo("0");
	}

	@Test
	void theStepTableMatchesTheRunnersCeilings() throws IOException {
		String text = Files.readString(PROTOCOL, StandardCharsets.UTF_8);
		for (Step step : Step.values()) {
			Matcher row = Pattern.compile("\\| `" + Pattern.quote(step.id) + "` \\| `(luna|mini)` \\| [^|]+ \\| (\\d+) \\|")
					.matcher(text);
			assertThat(row.find()).as(step.id).isTrue();
			assertThat(Long.parseLong(row.group(2))).as(step.id).isEqualTo(Batch5cProtocol.ceiling(Design.FULL, step, 0));
			assertThat(row.group(1)).as(step.id).isEqualTo(Batch5cProtocol.LUNA.equals(step.model) ? "luna" : "mini");
		}
	}

}
