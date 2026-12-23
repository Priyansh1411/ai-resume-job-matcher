package com.resumematcher.backend.ai;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Component;

/**
 * Removes personal data that matching and analysis don't need before a
 * document is sent to an external AI provider.
 *
 * <p>Deterministic, conservative rules - not anonymisation. They replace:
 * email addresses, phone numbers, web links (including bare profile links
 * such as linkedin.com/in/...), labelled personal attributes (date of birth,
 * age, gender, marital status, nationality, religion, passport or national id
 * numbers), and the candidate's name when the document starts with a line
 * that looks like one. A name written differently elsewhere, a street address,
 * an employer or anything else that identifies the person can still get
 * through; the documentation says so.
 */
@Component
public class PersonalDataMinimizer {

	public static final String EMAIL = "[email]";
	public static final String PHONE = "[phone]";
	public static final String LINK = "[link]";
	public static final String NAME = "[name]";
	public static final String REMOVED = "[removed]";

	private static final Pattern EMAIL_PATTERN =
			Pattern.compile("[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}");

	private static final Pattern LINK_PATTERN = Pattern.compile(
			"(?i)\\b(?:https?://|www\\.)[^\\s<>\"]+"
					+ "|\\b(?:linkedin\\.com|github\\.com|gitlab\\.com|twitter\\.com|x\\.com|medium\\.com)/[^\\s<>\"]*");

	// Candidates are then checked for 9-15 digits, so years ("2019 - 2023"),
	// dates and amounts don't qualify.
	private static final Pattern PHONE_CANDIDATE = Pattern.compile("(?<![\\w+])\\+?\\d[\\d\\s().-]{7,}\\d(?!\\w)");

	private static final Pattern ATTRIBUTE_LINE = Pattern.compile(
			"(?im)^(\\s*(?:date of birth|birth ?date|d\\.?o\\.?b\\.?|age|gender|sex|marital status|nationality"
					+ "|citizenship|religion|passport(?: no\\.?| number)?|national id(?: number)?"
					+ "|social security(?: number)?|ssn)\\s*[:\\-])[^\\n]*");

	private static final Pattern NAME_TOKEN = Pattern.compile("\\p{Lu}[\\p{L}'\\-]+|\\p{Lu}\\.");

	// Words that make a first line a heading or a job title rather than a name.
	private static final Set<String> NOT_NAME_WORDS = Set.of(
			"resume", "cv", "curriculum", "vitae", "profile", "summary", "engineer", "developer", "manager",
			"designer", "analyst", "consultant", "scientist", "architect", "lead", "senior", "junior", "staff",
			"principal", "intern", "software", "data", "backend", "frontend", "full", "stack", "product",
			"project", "marketing", "sales", "operations", "experience", "skills", "contact", "about", "director",
			"specialist", "coordinator", "assistant", "officer", "administrator", "technician", "teacher");

	/**
	 * @param text        the minimised document
	 * @param redactions  how many replacements of each kind were made
	 */
	public record Minimized(String text, Map<String, Integer> redactions) {

		public int total() {
			return redactions.values().stream().mapToInt(Integer::intValue).sum();
		}
	}

	public Minimized minimize(String text) {
		if (text == null || text.isEmpty()) {
			return new Minimized(text == null ? "" : text, Map.of());
		}
		Map<String, Integer> counts = new LinkedHashMap<>();
		String name = leadingName(text);
		String result = replace(LINK_PATTERN, text, LINK, "link", counts);
		result = replace(EMAIL_PATTERN, result, EMAIL, "email", counts);
		result = replacePhones(result, counts);
		result = replaceAttributes(result, counts);
		if (name != null) {
			result = replace(Pattern.compile("(?i)(?<![\\p{L}])" + Pattern.quote(name) + "(?![\\p{L}])"),
					result, NAME, "name", counts);
		}
		return new Minimized(result, Map.copyOf(counts));
	}

	/**
	 * Minimises each line on its own (so nothing is matched across a line
	 * break), replacing the document's leading name wherever it appears. The
	 * result has exactly one entry per line of {@code text}.
	 */
	public List<String> minimizeLines(String text) {
		if (text == null || text.isEmpty()) {
			return List.of();
		}
		String name = leadingName(text);
		Pattern namePattern = name == null ? null
				: Pattern.compile("(?i)(?<![\\p{L}])" + Pattern.quote(name) + "(?![\\p{L}])");
		List<String> lines = new ArrayList<>();
		for (String line : text.split("\\R", -1)) {
			Map<String, Integer> ignored = new LinkedHashMap<>();
			String result = replace(LINK_PATTERN, line, LINK, "link", ignored);
			result = replace(EMAIL_PATTERN, result, EMAIL, "email", ignored);
			result = replacePhones(result, ignored);
			result = replaceAttributes(result, ignored);
			if (namePattern != null) {
				result = replace(namePattern, result, NAME, "name", ignored);
			}
			lines.add(result);
		}
		return List.copyOf(lines);
	}

	/** The first non-empty line, if it reads like a 2-4 word personal name. */
	static String leadingName(String text) {
		for (String line : text.split("\\R")) {
			String trimmed = line.strip();
			if (trimmed.isEmpty()) {
				continue;
			}
			String[] words = trimmed.split("\\s+");
			if (words.length < 2 || words.length > 4) {
				return null;
			}
			for (String word : words) {
				if (!NAME_TOKEN.matcher(word).matches() || NOT_NAME_WORDS.contains(word.toLowerCase(Locale.ROOT))) {
					return null;
				}
			}
			return trimmed;
		}
		return null;
	}

	private static String replace(Pattern pattern, String text, String replacement, String kind,
			Map<String, Integer> counts) {
		Matcher matcher = pattern.matcher(text);
		StringBuilder out = new StringBuilder();
		int found = 0;
		while (matcher.find()) {
			matcher.appendReplacement(out, Matcher.quoteReplacement(replacement));
			found++;
		}
		matcher.appendTail(out);
		if (found > 0) {
			counts.merge(kind, found, Integer::sum);
		}
		return out.toString();
	}

	private static String replacePhones(String text, Map<String, Integer> counts) {
		Matcher matcher = PHONE_CANDIDATE.matcher(text);
		StringBuilder out = new StringBuilder();
		int found = 0;
		while (matcher.find()) {
			long digits = matcher.group().chars().filter(Character::isDigit).count();
			if (digits >= 9 && digits <= 15) {
				matcher.appendReplacement(out, Matcher.quoteReplacement(PHONE));
				found++;
			} else {
				matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group()));
			}
		}
		matcher.appendTail(out);
		if (found > 0) {
			counts.merge("phone", found, Integer::sum);
		}
		return out.toString();
	}

	private static String replaceAttributes(String text, Map<String, Integer> counts) {
		Matcher matcher = ATTRIBUTE_LINE.matcher(text);
		StringBuilder out = new StringBuilder();
		int found = 0;
		while (matcher.find()) {
			matcher.appendReplacement(out, Matcher.quoteReplacement(matcher.group(1) + " " + REMOVED));
			found++;
		}
		matcher.appendTail(out);
		if (found > 0) {
			counts.merge("personalAttribute", found, Integer::sum);
		}
		return out.toString();
	}

}
