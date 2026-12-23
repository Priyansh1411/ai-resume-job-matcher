package com.resumematcher.backend.profile;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.profile.SkillMentionFinder.Claim;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;
import org.springframework.stereotype.Component;

/**
 * Reads a resume line by line and records, per skill, whether the candidate
 * claims it and how it is supported (matching v2):
 * <ul>
 * <li>EVIDENCED - claimed in a narrative line (experience, a project, a
 * summary, a title);
 * <li>LISTED_ONLY - claimed only in skills lists ("Skills: ...", a skills
 * section, or a line that is nothing but a list of skills);
 * <li>MENTIONED_NOT_CLAIMED - mentioned only as negated, aspirational,
 * someone else's, or inside an instruction-like line.
 * </ul>
 * Repeating a skill never adds credit. Evidence snippets are whole lines of
 * the candidate's own resume, after personal-data minimisation, at most
 * {@value #MAX_SNIPPETS} per skill and {@value #MAX_SNIPPET_CHARS} characters
 * each - never generated text.
 */
@Component
public class ResumeSkillAnalyzer {

	public static final int MAX_SNIPPETS = 2;
	public static final int MAX_SNIPPET_CHARS = 200;

	public enum Support {
		EVIDENCED, LISTED_ONLY, MENTIONED_NOT_CLAIMED
	}

	/**
	 * @param reason   for MENTIONED_NOT_CLAIMED, why no mention counts (the first one's claim)
	 * @param snippets the lines supporting the status, minimised and bounded
	 */
	public record SkillEvidence(String skill, Support support, Claim reason, List<String> snippets) {
	}

	/**
	 * One line of a resume as the rules read it.
	 *
	 * @param listLine a skills list (heading section, inline "Skills:" or a
	 *                 bare list) rather than narrative
	 * @param mentions the dictionary mentions in the line, offsets into its
	 *                 NFKC-normalised text
	 */
	public record Line(String text, boolean listLine, List<Mention> mentions) {

		/** Whether this narrative line itself claims {@code skill}. */
		public boolean evidences(String skill) {
			return !listLine && mentions.stream().anyMatch(m -> m.skill().equals(skill) && m.claim() == Claim.CLAIMED);
		}
	}

	public record Analysis(Map<String, SkillEvidence> bySkill) {

		public Set<String> claimedSkills() {
			Set<String> claimed = new LinkedHashSet<>();
			bySkill.forEach((skill, evidence) -> {
				if (evidence.support() != Support.MENTIONED_NOT_CLAIMED) {
					claimed.add(skill);
				}
			});
			return claimed;
		}
	}

	private static final String SKILL_HEADINGS = "technical skills|core skills|key skills|skills|skills (?:&|and) tools"
			+ "|technologies|tech(?:nical)? stack|tools|toolbox|programming languages|languages|competencies"
			+ "|core competencies";
	private static final Pattern SKILLS_HEADING = Pattern.compile("(?iu)^\\s*(?:" + SKILL_HEADINGS + ")\\s*:?\\s*$");
	private static final Pattern SKILLS_INLINE = Pattern.compile("(?iu)^\\s*(?:" + SKILL_HEADINGS + ")\\s*[:\\-\u2013]\\s*\\S");
	private static final Pattern OTHER_HEADING = Pattern.compile("(?iu)^\\s*(?:experience|work experience"
			+ "|professional experience|employment(?: history)?|work history|projects|selected projects|career"
			+ "|career history|summary|profile|professional summary|about me|education|certifications?"
			+ "|achievements|awards|publications|volunteering|interests)\\s*:?\\s*$");
	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}'+#.]*");

	private final SkillMentionFinder finder;
	private final PersonalDataMinimizer minimizer;

	public ResumeSkillAnalyzer(SkillMentionFinder finder, PersonalDataMinimizer minimizer) {
		this.finder = finder;
		this.minimizer = minimizer;
	}

	public Analysis analyze(String text) {
		if (text == null || text.isBlank()) {
			return new Analysis(Map.of());
		}
		List<Line> lines = lines(text);
		List<String> minimised = minimizer.minimizeLines(text);
		Map<String, List<String>> evidenced = new TreeMap<>();
		Map<String, List<String>> listed = new TreeMap<>();
		Map<String, Claim> notClaimed = new TreeMap<>();
		Map<String, List<String>> notClaimedLines = new TreeMap<>();
		for (int i = 0; i < lines.size(); i++) {
			Line line = lines.get(i);
			if (line == null) {
				continue;
			}
			String snippet = snippet(minimised.size() == lines.size() ? minimised.get(i) : "");
			for (Mention mention : line.mentions()) {
				if (mention.claim() == Claim.CLAIMED) {
					add(line.listLine() ? listed : evidenced, mention.skill(), snippet);
				} else {
					notClaimed.putIfAbsent(mention.skill(), mention.claim());
					add(notClaimedLines, mention.skill(), snippet);
				}
			}
		}
		Map<String, SkillEvidence> bySkill = new LinkedHashMap<>();
		Set<String> skills = new java.util.TreeSet<>(evidenced.keySet());
		skills.addAll(listed.keySet());
		skills.addAll(notClaimed.keySet());
		for (String skill : skills) {
			if (evidenced.containsKey(skill)) {
				bySkill.put(skill, new SkillEvidence(skill, Support.EVIDENCED, null, evidenced.get(skill)));
			} else if (listed.containsKey(skill)) {
				bySkill.put(skill, new SkillEvidence(skill, Support.LISTED_ONLY, null, listed.get(skill)));
			} else {
				bySkill.put(skill, new SkillEvidence(skill, Support.MENTIONED_NOT_CLAIMED, notClaimed.get(skill),
						notClaimedLines.get(skill)));
			}
		}
		return new Analysis(Collections.unmodifiableMap(bySkill));
	}

	/**
	 * Every line of {@code text} (split as {@link String#split} on line
	 * breaks), classified as {@link #analyze} reads it; headings are null.
	 */
	public List<Line> lines(String text) {
		if (text == null || text.isBlank()) {
			return List.of();
		}
		String[] raw = text.split("\\R", -1);
		List<Line> lines = new ArrayList<>(raw.length);
		boolean inSkillsSection = false;
		for (String line : raw) {
			String normalised = SkillMentionFinder.normalise(line);
			if (SKILLS_HEADING.matcher(normalised).matches()) {
				inSkillsSection = true;
				lines.add(null);
				continue;
			}
			if (OTHER_HEADING.matcher(normalised).matches()) {
				inSkillsSection = false;
				lines.add(null);
				continue;
			}
			boolean listLine = inSkillsSection || SKILLS_INLINE.matcher(normalised).find();
			List<Mention> mentions = finder.find(line, listLine);
			if (!listLine && isBareList(normalised, mentions)) {
				listLine = true;
				mentions = finder.find(line, true);
			}
			lines.add(new Line(line, listLine, mentions));
		}
		return Collections.unmodifiableList(lines);
	}

	/** At least three skills and at most two other words: "Java, Spring Boot, MySQL". */
	private static boolean isBareList(String line, List<Mention> mentions) {
		if (mentions.size() < 3) {
			return false;
		}
		char[] chars = line.toCharArray();
		for (Mention mention : mentions) {
			java.util.Arrays.fill(chars, mention.start(), mention.end(), ' ');
		}
		Matcher words = WORD.matcher(new String(chars));
		int others = 0;
		while (words.find()) {
			if (words.group().length() > 1 && ++others > 2) {
				return false;
			}
		}
		return true;
	}

	private static void add(Map<String, List<String>> target, String skill, String snippet) {
		List<String> list = target.computeIfAbsent(skill, k -> new ArrayList<>());
		if (!snippet.isEmpty() && list.size() < MAX_SNIPPETS && !list.contains(snippet)) {
			list.add(snippet);
		}
	}

	static String snippet(String line) {
		String trimmed = line.strip();
		if (trimmed.length() <= MAX_SNIPPET_CHARS) {
			return trimmed;
		}
		int cut = MAX_SNIPPET_CHARS - 1;
		if (Character.isHighSurrogate(trimmed.charAt(cut - 1))) {
			cut--;
		}
		return trimmed.substring(0, cut) + "\u2026";
	}

}
