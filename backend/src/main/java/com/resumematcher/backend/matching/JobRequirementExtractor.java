package com.resumematcher.backend.matching;

import java.util.LinkedHashSet;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.profile.SkillMentionFinder;
import com.resumematcher.backend.profile.SkillMentionFinder.Claim;
import com.resumematcher.backend.profile.SkillMentionFinder.Mention;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * Reads a job description into required and preferred skills (matching v2).
 *
 * <ul>
 * <li>Sections come from headings, alone on a line or followed by text
 * ("Requirements:", "What you'll bring", "Nice to have", "Must have: ..."),
 * with or without a colon or Markdown markers.
 * <li>Context sections ("About us", "Benefits", "What we offer") are ignored:
 * a company's own stack is not a requirement.
 * <li>Text before the first heading and duty sections ("Responsibilities",
 * "What you'll do") count as requirements only when the description has no
 * explicit requirements heading, or when {@code preHeadingAsRequired} is set
 * (the default, as in v1: on the benchmark's development split both settings
 * scored the same, and a tie keeps the v1 behaviour).
 * <li>In a required section, a skill in the same part of a line (split at
 * brackets, commas and semicolons) as "a plus", "nice to have", "bonus",
 * "preferred" or "ideally" is preferred.
 * <li>Negated mentions ("We do not use Java", "No JavaScript") are not
 * requirements. A skill both required and preferred is required.
 * </ul>
 */
@Component
public class JobRequirementExtractor {

	private enum Section {
		REQUIRED, PREFERRED, CONTEXT, DUTIES
	}

	private static final String REQUIRED = "requirements?|required qualifications?|required skills?|required"
			+ "|must[-\\s]haves?|must have|minimum qualifications?|basic qualifications?|key qualifications?"
			+ "|qualifications?|what you'?ll bring|what you will bring|what we'?re looking for"
			+ "|what we are looking for|who you are|you have|you'?ll have|you will have|your skills|your profile"
			+ "|about you|key skills|skills|essentials?|essential skills|technical requirements"
			+ "|requirements (?:and|&) qualifications";
	private static final String PREFERRED = "preferred(?: qualifications?| skills?)?|nice[-\\s]to[-\\s]haves?"
			+ "|bonus(?: points?)?|good[-\\s]to[-\\s]haves?|desirable|desired(?: skills| qualifications)?"
			+ "|pluses|plus|extra credit|ideally|optional|would be (?:a )?(?:plus|great|nice)";
	private static final String CONTEXT = "about us|about the team|about the company|who we are|our company"
			+ "|the company|benefits|perks|what we offer|why join(?: us)?|compensation|salary|our team|the team"
			+ "|culture|our culture|equal opportunity";
	private static final String DUTIES = "responsibilities|key responsibilities|what you'?ll do|what you will do"
			+ "|about the role|the role|your role|day to day|in this role";

	private static final String MARKERS = "[#*_\\s]*";
	private static final Pattern REQUIRED_HEADING = heading(REQUIRED);
	private static final Pattern PREFERRED_HEADING = heading(PREFERRED);
	private static final Pattern CONTEXT_HEADING = heading(CONTEXT);
	private static final Pattern DUTIES_HEADING = heading(DUTIES);
	private static final Pattern INLINE_HEADING = Pattern.compile("(?iu)^" + MARKERS + "(" + REQUIRED + "|" + PREFERRED
			+ "|" + CONTEXT + "|" + DUTIES + ")" + MARKERS + "[:\\-\u2013]" + MARKERS + "(\\S.*)$");
	private static final Pattern PREFERRED_MARKER = Pattern.compile(
			"(?iu)\\b(?:nice[-\\s]to[-\\s]have|(?:is |would be )?a plus|bonus|preferred|desirable|ideally|optional)\\b");

	/** Tied with false on the development split; a tie keeps the v1 behaviour. */
	public static final boolean DEFAULT_PRE_HEADING_AS_REQUIRED = true;

	private static final Pattern LIST_LIKE = Pattern.compile(
			"(?u)(?:[-*\u2022\u00b7\u25aa\u2013]|\\d+[.)]).*|(?:\\S+\\s+){0,5}\\S+");

	private final SkillMentionFinder finder;
	private final boolean preHeadingAsRequired;

	public JobRequirementExtractor(SkillMentionFinder finder,
			@Value("${matching.keyword.pre-heading-as-required:" + DEFAULT_PRE_HEADING_AS_REQUIRED + "}") boolean preHeadingAsRequired) {
		this.finder = finder;
		this.preHeadingAsRequired = preHeadingAsRequired;
	}

	public JobDescriptionSkills extract(String text) {
		if (text == null || text.isBlank()) {
			return new JobDescriptionSkills(Set.of(), Set.of());
		}
		String[] lines = text.split("\\R");
		boolean explicitRequired = false;
		for (String line : lines) {
			String normalised = SkillMentionFinder.normalise(line).strip();
			Matcher inline = INLINE_HEADING.matcher(normalised);
			if (REQUIRED_HEADING.matcher(normalised).matches()
					|| (inline.matches() && sectionOf(inline.group(1)) == Section.REQUIRED)) {
				explicitRequired = true;
				break;
			}
		}
		boolean dutiesAreRequired = preHeadingAsRequired || !explicitRequired;

		Set<String> required = new LinkedHashSet<>();
		Set<String> preferred = new LinkedHashSet<>();
		Section section = Section.DUTIES;
		for (String line : lines) {
			String normalised = SkillMentionFinder.normalise(line).strip();
			Section heading = headingOf(normalised);
			if (heading != null) {
				section = heading;
				continue;
			}
			String content = line;
			Matcher inline = INLINE_HEADING.matcher(normalised);
			if (inline.matches()) {
				section = sectionOf(inline.group(1));
				content = inline.group(2);
			}
			if (section == Section.CONTEXT || (section == Section.DUTIES && !dutiesAreRequired)) {
				continue;
			}
			// A requirements section relaxes case only for list-like lines: prose
			// ("people who can rest, express ideas") needs its own technical context.
			boolean inListSection = (section == Section.REQUIRED || section == Section.PREFERRED)
					&& LIST_LIKE.matcher(SkillMentionFinder.normalise(content).strip()).matches();
			String normalisedContent = SkillMentionFinder.normalise(content);
			for (Mention mention : finder.find(content, inListSection)) {
				if (mention.claim() == Claim.CLAIMED) {
					boolean isPreferred = section == Section.PREFERRED
							|| markedPreferred(normalisedContent, mention.start());
					(isPreferred ? preferred : required).add(mention.skill());
				}
			}
		}
		preferred.removeAll(required);
		return new JobDescriptionSkills(required, preferred);
	}

	/** "Docker (Kubernetes is a plus)": the marker covers only its own part of the line. */
	private static boolean markedPreferred(String line, int position) {
		int start = 0;
		int end = line.length();
		for (int i = 0; i < line.length(); i++) {
			char c = line.charAt(i);
			if (c == '(' || c == ')' || c == ',' || c == ';') {
				if (i < position) {
					start = i + 1;
				} else {
					end = i;
					break;
				}
			}
		}
		return PREFERRED_MARKER.matcher(line.substring(start, end)).find();
	}

	private static Section headingOf(String line) {
		if (REQUIRED_HEADING.matcher(line).matches()) {
			return Section.REQUIRED;
		}
		if (PREFERRED_HEADING.matcher(line).matches()) {
			return Section.PREFERRED;
		}
		if (CONTEXT_HEADING.matcher(line).matches()) {
			return Section.CONTEXT;
		}
		if (DUTIES_HEADING.matcher(line).matches()) {
			return Section.DUTIES;
		}
		return null;
	}

	private static Section sectionOf(String headingText) {
		Section section = headingOf(headingText.strip());
		return section == null ? Section.DUTIES : section;
	}

	private static Pattern heading(String alternatives) {
		return Pattern.compile("(?iu)^" + MARKERS + "(?:" + alternatives + ")" + MARKERS + ":?" + MARKERS + "$");
	}

}
