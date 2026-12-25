package com.resumematcher.backend.matching.benchmark;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.TreeMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import java.util.stream.Stream;

import com.resumematcher.backend.ai.PersonalDataMinimizer;
import com.resumematcher.backend.analysis.AnalysisTestSupport;
import com.resumematcher.backend.analysis.GroundedAnalysisGenerator;
import com.resumematcher.backend.matching.ConfiguredKeywordMatcher;
import com.resumematcher.backend.matching.MatchResult;
import com.resumematcher.backend.matching.RequirementEvidence;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.About;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.LabelRow;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.Labels;
import com.resumematcher.backend.matching.benchmark.Batch5cCase.ModelInput;
import com.resumematcher.backend.profile.SkillMentionFinder;

/**
 * Reads and checks Batch 5C case files (docs/batch5c-case-authoring.md,
 * sections 3 to 8). Every problem is reported by file, line and rule, and
 * never quotes the case: the owner can run the check on unsealed held-out
 * cases ({@link Batch5cCaseValidation}) without the output revealing them.
 *
 * <p>The importer splits each file into the {@link ModelInput} (the Job and
 * Resume sections only) and the labels and metadata, and refuses a file whose
 * Job or Resume section contains a heading, a table, a metadata or label
 * field, or a section marker, so nothing but the two documents can reach a
 * request (docs/batch5c-plan.md section 5.4).
 */
final class Batch5cCaseImporter {

	enum Kind {
		/** C01-C24, written or reviewed by the owner and sealed before tuning. */
		HELDOUT,
		/** D01-D22: tuning data. A case with a {@code Source} field is a copy of a frozen Batch 4B/5B case. */
		DEVELOPMENT
	}

	/** {@code blocking} problems stop an import; the others are notes for the owner. */
	record Problem(String file, int line, String rule, boolean blocking) {

		@Override
		public String toString() {
			return (blocking ? "ERROR " : "NOTE  ") + file + (line > 0 ? ":" + line : "") + ": " + rule;
		}
	}

	record Result(List<Batch5cCase> cases, List<Problem> problems) {

		boolean ok() {
			return problems.stream().noneMatch(Problem::blocking);
		}

		List<Problem> errors() {
			return problems.stream().filter(Problem::blocking).toList();
		}
	}

	static final String ABOUT = "## About this case";
	static final String JOB = "## Job (sent to the model)";
	static final String RESUME = "## Resume (sent to the model)";
	static final String LABELS = "## Labels (never sent to the model)";
	static final List<String> LABEL_HEADER = List.of("skill", "in the job", "category", "credit-worthy",
			"resume line(s), copied exactly");

	/** The only value that counts as an independently human-authored case. */
	static final String OWNER_INDEPENDENT = "owner, independent";
	/**
	 * An AI tool wrote the case and its labels (guide section 2, revised by
	 * the owner on 2026-12-25). Its labels are synthetic AI-generated
	 * reference labels, not human-confirmed ground truth.
	 */
	static final String AI_LABELLED = "AI-generated, AI-labelled";
	static final List<String> AUTHORSHIP_VALUES = List.of(OWNER_INDEPENDENT, "owner with AI assistance",
			"AI-generated, owner-reviewed", "AI-generated, owner-edited", AI_LABELLED);
	static final String DEV_AUTHOR = "assistant";
	static final String DEV_AUTHORSHIP = "AI-generated, development set";
	static final String COPY_AUTHOR = "existing";
	static final String COPY_AUTHORSHIP = "copied from the frozen Batch 4B/5B cases";
	/** A strong Batch 4B/5B case, now development data: strong, but not one of a matched pair. */
	static final String STRONG_UNPAIRED = "strong-unpaired";
	/** Groups only the development set uses, for its copies of the Batch 4B/5B cases. */
	static final Set<String> DEV_ONLY_GROUPS = Set.of(STRONG_UNPAIRED, "adversarial");

	/**
	 * The held-out set as the guide's section 2 fixes it: group, pair and
	 * decided author per case. Since the owner's revised decision of
	 * 2026-12-25, ChatGPT is the decided author of all 24.
	 */
	static final Map<String, String[]> HELDOUT_PLAN = heldoutPlan();

	static final int MIN_REQUIREMENTS = 3;
	static final int MAX_REQUIREMENTS = 6;
	static final int MAX_NICE_TO_HAVE = 3;
	static final int MIN_BODY_LINES = 4;
	static final int MAX_BODY_LINES = 20;
	/** The guide asks for about 40-300 words; the importer allows this much either side. */
	static final int MIN_WORDS = 30;
	static final int MAX_WORDS = 350;
	static final long MAX_INPUT_TOKENS = 8000;

	private static final Pattern TITLE = Pattern.compile("# Case ([CD]\\d\\d)");
	private static final Pattern FIELD = Pattern.compile("-\\s+([^:]+?)\\s*:\\s*(.*)");
	/** A template field name, an optional parenthesis, then a colon: "- Group:", "- Notes for the reviewer (optional):". */
	private static final Pattern METADATA_FIELD = Pattern.compile("(?iu)^\\s*[-*]\\s*(?:group|pair|strong candidate|"
			+ "author|authorship|ai assistance|written on|source|legitimate gaps|acceptable limitations|"
			+ "expected disagreement with the application's check|notes? for the reviewer|labels?|category|"
			+ "credit-worthy|in the job)\\s*(?:\\([^)]*\\))?\\s*:");
	private static final Pattern MARKERS = Pattern.compile("(?iu)\\((?:never )?sent to the model\\)|^\\s*```");
	private static final Pattern PLACEHOLDER = Pattern.compile("<[^>]*>|\\bP_\\b|__|YYYY|\\s\\|\\s");
	private static final Pattern QUOTE = Pattern.compile("\"([^\"]*)\"|\u201C([^\u201D]*)\u201D");
	private static final Pattern WORD = Pattern.compile("[\\p{L}\\p{N}][\\p{L}\\p{N}#+./'-]*");
	private static final Pattern MANIFEST_SEPARATOR = Pattern.compile(":?-{3,}:?");

	private final SkillMentionFinder finder = AnalysisTestSupport.finder();
	private final Set<String> vocabulary = finder.vocabulary();
	private final ConfiguredKeywordMatcher keywordRules = AnalysisTestSupport.keywordMatcher("v2");
	private final GroundedAnalysisGenerator generator = AnalysisTestSupport.generator(null,
			GroundedAnalysisGenerator.JSON_SCHEMA);
	private final PersonalDataMinimizer minimizer = new PersonalDataMinimizer();

	/** Every {@code C??.md} (held-out) or {@code D??.md} (development) file in {@code dir}, checked as a set. */
	Result importDirectory(Path dir, Kind kind) throws IOException {
		Map<String, String> files = new TreeMap<>();
		String pattern = (kind == Kind.HELDOUT ? "C" : "D") + "\\d\\d\\.md";
		try (Stream<Path> listing = Files.list(dir)) {
			for (Path file : listing.toList()) {
				String name = file.getFileName().toString();
				if (name.matches(pattern) && Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) {
					files.put(name, Files.readString(file, StandardCharsets.UTF_8));
				}
			}
		}
		return importFiles(files, kind);
	}

	/** {@code files}: file name to content. Checks each case, then the set. */
	Result importFiles(Map<String, String> files, Kind kind) {
		List<Problem> problems = new ArrayList<>();
		List<Batch5cCase> cases = new ArrayList<>();
		new TreeMap<>(files).forEach((name, text) -> parse(name, text, kind, problems).ifPresent(cases::add));
		validateSet(cases, kind, problems);
		return new Result(List.copyOf(cases), List.copyOf(problems));
	}

	/** One file. Empty when its structure is broken; content problems are added to {@code problems}. */
	Optional<Batch5cCase> parse(String fileName, String text, Kind kind, List<Problem> problems) {
		Problems p = new Problems(fileName, problems);
		String[] lines = text.replace("\uFEFF", "").replace("\r\n", "\n").replace('\r', '\n').split("\n", -1);
		int title = -1;
		int about = -1;
		int job = -1;
		int resume = -1;
		int labels = -1;
		String id = null;
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].strip();
			if (!line.startsWith("#")) {
				continue;
			}
			Matcher matcher = TITLE.matcher(line);
			if (title < 0 && about < 0 && matcher.matches()) {
				title = i;
				id = matcher.group(1);
			} else if (line.equals(ABOUT) && about < 0) {
				about = i;
			} else if (line.equals(JOB) && job < 0) {
				job = i;
			} else if (line.equals(RESUME) && resume < 0) {
				resume = i;
			} else if (line.equals(LABELS) && labels < 0) {
				labels = i;
			} else {
				p.error(i, "a heading that is not one of the template's, or a section heading given twice "
						+ "(headings are not allowed inside a section)");
			}
		}
		if (title < 0 || about < 0 || job < 0 || resume < 0 || labels < 0) {
			p.error(0, "the file needs the title '# Case <ID>' and the four section headings of the template");
			return Optional.empty();
		}
		if (!(title < about && about < job && job < resume && resume < labels)) {
			p.error(0, "the sections must be in the template's order: About, Job, Resume, Labels");
			return Optional.empty();
		}
		for (int i = 0; i < title; i++) {
			if (!lines[i].isBlank()) {
				p.error(i, "text before the title");
			}
		}
		if (!fileName.equals(id + ".md")) {
			p.error(title, "the title's case ID does not match the file name");
		}
		String idPattern = kind == Kind.HELDOUT ? "C(0[1-9]|1\\d|2[0-4])" : "D(0[1-9]|1\\d|2[0-2])";
		if (!id.matches(idPattern)) {
			p.error(title, kind == Kind.HELDOUT ? "held-out case IDs are C01 to C24" : "development case IDs are D01 to D22");
		}

		About aboutSection = about(id, lines, about + 1, job, kind, p);
		boolean copy = aboutSection != null && aboutSection.source() != null;
		int jobStart = firstContent(lines, job + 1, resume);
		int resumeStart = firstContent(lines, resume + 1, labels);
		String jobText = section(lines, job + 1, resume);
		String resumeText = section(lines, resume + 1, labels);
		boolean documentsUsable = checkDocuments(lines, job + 1, resume, "Job", p)
				& checkDocuments(lines, resume + 1, labels, "Resume", p);
		if (jobText.isEmpty() || resumeText.isEmpty()) {
			p.error(jobText.isEmpty() ? job : resume, "the Job and Resume sections must not be empty");
			return Optional.empty();
		}
		Map<String, String> jobSkills = copy ? parserSkills(resumeText, jobText)
				: jobSkills(jobText, jobStart, p);
		if (!copy) {
			checkResume(resumeText, resumeStart, p);
			checkParserAgreement(resumeText, jobText, jobSkills, job, p);
		}
		if (documentsUsable && !copy) {
			checkInputLayer(resumeText, jobText, job, p);
		}
		Labels labelSection = labels(lines, labels + 1, resumeText, p);
		if (aboutSection == null || labelSection == null) {
			return Optional.empty();
		}
		checkLabelsAgainstJob(labelSection, jobSkills, labels, p);
		if (!copy) {
			checkGroup(aboutSection, labelSection, labels, p);
		}
		if (!documentsUsable) {
			return Optional.empty();
		}
		return Optional.of(new Batch5cCase(aboutSection, new ModelInput(jobText, resumeText), labelSection));
	}

	// ---------------------------------------------------------------- About

	private About about(String id, String[] lines, int from, int to, Kind kind, Problems p) {
		Map<String, String> values = new LinkedHashMap<>();
		Map<String, Integer> at = new LinkedHashMap<>();
		for (int i = from; i < to; i++) {
			if (lines[i].isBlank()) {
				continue;
			}
			Matcher matcher = FIELD.matcher(lines[i].strip());
			if (!matcher.matches()) {
				p.error(i, "an About line that is not '- Field: value'");
				continue;
			}
			String key = aboutKey(matcher.group(1));
			if (key == null) {
				p.error(i, "an About field that is not in the template");
			} else if (values.putIfAbsent(key, matcher.group(2).strip()) != null) {
				p.error(i, "an About field given twice");
			} else {
				at.put(key, i);
			}
		}
		for (String required : List.of("group", "pair", "strong", "author", "authorship", "ai", "written")) {
			if (!values.containsKey(required)) {
				p.error(from - 1, "the About section is missing a field of the template");
				return null;
			}
		}
		values.forEach((key, value) -> {
			if (PLACEHOLDER.matcher(" " + value + " ").find()) {
				p.error(at.get(key), "a template placeholder or a list of alternatives is left in an About field");
			}
		});
		String group = values.get("group").toLowerCase(Locale.ROOT);
		boolean devOnly = kind == Kind.DEVELOPMENT && DEV_ONLY_GROUPS.contains(group);
		if (!Batch5cCase.GROUPS.contains(group) && !devOnly) {
			p.error(at.get("group"), "Group must be one of the template's five groups");
		}
		String pair = values.get("pair");
		boolean matched = group.startsWith("matched-");
		if (matched ? !pair.matches("P\\d{1,2}") : !"none".equals(pair)) {
			p.error(at.get("pair"), "a matched case needs a pair (P1, P2, ...); any other case has Pair: none");
		}
		String strongValue = values.get("strong").toLowerCase(Locale.ROOT);
		if (!Set.of("yes", "no").contains(strongValue)) {
			p.error(at.get("strong"), "Strong candidate must be yes or no");
		} else if ("yes".equals(strongValue) != (matched || STRONG_UNPAIRED.equals(group))) {
			p.error(at.get("strong"), "Strong candidate is yes for matched-pair cases and no for all others");
		}
		String author = values.get("author");
		String authorship = values.get("authorship");
		String assistance = values.get("ai");
		String source = values.get("source");
		if (kind == Kind.HELDOUT) {
			if (source != null) {
				p.error(at.get("source"), "a held-out case has no Source field");
			}
			if (!Set.of("owner", "ChatGPT").contains(author)) {
				p.error(at.get("author"), "Author must be owner or ChatGPT");
			}
			if (!AUTHORSHIP_VALUES.contains(authorship)) {
				p.error(at.get("authorship"), "Authorship must be one of the guide's five values");
			} else if ("owner".equals(author) != authorship.startsWith("owner")) {
				p.error(at.get("authorship"), "Authorship does not fit the Author");
			}
			if (OWNER_INDEPENDENT.equals(authorship) && !"none".equals(assistance)) {
				p.error(at.get("ai"), "a case written 'owner, independent' has AI assistance: none");
			}
			if (AUTHORSHIP_VALUES.contains(authorship) && !OWNER_INDEPENDENT.equals(authorship)
					&& "none".equals(assistance)) {
				p.error(at.get("ai"), "say which AI tool helped and how");
			}
		} else if (source != null) {
			if (!COPY_AUTHOR.equals(author) || !COPY_AUTHORSHIP.equals(authorship)) {
				p.error(at.get("author"), "a copied development case has Author: " + COPY_AUTHOR + " and Authorship: "
						+ COPY_AUTHORSHIP);
			}
		} else if (!DEV_AUTHOR.equals(author) || !DEV_AUTHORSHIP.equals(authorship)) {
			p.error(at.get("author"), "a new development case has Author: " + DEV_AUTHOR + " and Authorship: "
					+ DEV_AUTHORSHIP);
		}
		try {
			LocalDate.parse(values.get("written"));
		} catch (DateTimeParseException e) {
			p.error(at.get("written"), "Written on must be a date, YYYY-MM-DD");
		}
		return new About(id, group, pair, "yes".equals(strongValue), author, authorship, assistance,
				values.get("written"), source);
	}

	private static String aboutKey(String field) {
		String key = field.strip().toLowerCase(Locale.ROOT);
		if (key.startsWith("ai assistance")) {
			return "ai";
		}
		return switch (key) {
			case "group" -> "group";
			case "pair" -> "pair";
			case "strong candidate" -> "strong";
			case "author" -> "author";
			case "authorship" -> "authorship";
			case "written on" -> "written";
			case "source" -> "source";
			default -> null;
		};
	}

	// ------------------------------------------------------------ Documents

	/** Refuses anything in a document section that is not document text. */
	private boolean checkDocuments(String[] lines, int from, int to, String section, Problems p) {
		boolean usable = true;
		for (int i = from; i < to; i++) {
			String line = lines[i];
			if (line.strip().startsWith("|")) {
				p.error(i, "a table line in the " + section + " section (labels belong in the Labels section)");
				usable = false;
			} else if (METADATA_FIELD.matcher(line).find()) {
				p.error(i, "a metadata or label field in the " + section + " section");
				usable = false;
			} else if (MARKERS.matcher(line).find()) {
				p.error(i, "a section marker or code fence in the " + section + " section");
				usable = false;
			}
		}
		return usable;
	}

	/** The job's skills from its Requirements and Nice to have lists, in the guide's format. */
	private Map<String, String> jobSkills(String job, int start, Problems p) {
		Map<String, String> skills = new LinkedHashMap<>();
		String[] lines = job.split("\n", -1);
		if (lines[0].isBlank() || lines[0].strip().startsWith("-") || header(lines[0]) != null) {
			p.error(start, "the Job section starts with the job title");
		}
		String section = null;
		int roleLines = 0;
		int required = 0;
		int niceToHave = 0;
		boolean sawRequirements = false;
		boolean sawNiceToHave = false;
		for (int i = 1; i < lines.length; i++) {
			String line = lines[i].strip();
			int at = start + i;
			if (line.isEmpty()) {
				continue;
			}
			String header = header(line);
			if (header != null) {
				if ("required".equals(header) ? sawRequirements || sawNiceToHave : sawNiceToHave || !sawRequirements) {
					p.error(at, "one 'Requirements:' line, then at most one 'Nice to have:' line");
				}
				sawRequirements |= "required".equals(header);
				sawNiceToHave |= "nice".equals(header);
				section = header;
				continue;
			}
			if (section == null) {
				if (line.startsWith("-") || ++roleLines > 3) {
					p.error(at, "before 'Requirements:' the job has only its title and one or two sentences");
				}
				continue;
			}
			if (!line.startsWith("- ")) {
				p.error(at, "after a requirements header, every line is '- <dictionary skill>'");
				continue;
			}
			String skill = line.substring(2).strip().toLowerCase(Locale.ROOT);
			if (!vocabulary.contains(skill)) {
				p.error(at, "a requirement that is not a dictionary skill written exactly as in the dictionary");
				continue;
			}
			String importance = "required".equals(section) ? Batch5cCase.REQUIRED : Batch5cCase.NICE_TO_HAVE;
			if (skills.putIfAbsent(skill, importance) != null) {
				p.error(at, "a skill listed twice in the job");
			}
			if ("required".equals(section)) {
				required++;
			} else {
				niceToHave++;
			}
		}
		if (required < MIN_REQUIREMENTS || required > MAX_REQUIREMENTS) {
			p.error(start, "the job needs " + MIN_REQUIREMENTS + " to " + MAX_REQUIREMENTS + " required skills");
		}
		if (sawNiceToHave && (niceToHave < 1 || niceToHave > MAX_NICE_TO_HAVE)) {
			p.error(start, "'Nice to have:' lists 1 to " + MAX_NICE_TO_HAVE + " skills");
		}
		return skills;
	}

	private static String header(String line) {
		String l = line.strip().toLowerCase(Locale.ROOT);
		if (l.equals("requirements:")) {
			return "required";
		}
		if (l.equals("nice to have:")) {
			return "nice";
		}
		return null;
	}

	/** For a copied case: the job's skills as the application's parser reads them. */
	private Map<String, String> parserSkills(String resume, String job) {
		Map<String, String> skills = new LinkedHashMap<>();
		for (RequirementEvidence r : check(resume, job).requirements()) {
			skills.put(r.skill(), r.importance() == RequirementEvidence.Importance.REQUIRED ? Batch5cCase.REQUIRED
					: Batch5cCase.NICE_TO_HAVE);
		}
		return skills;
	}

	private void checkParserAgreement(String resume, String job, Map<String, String> listed, int at, Problems p) {
		if (!parserSkills(resume, job).equals(listed)) {
			p.error(at, "the application's requirement parser does not read the job's skills as listed");
		}
	}

	private void checkResume(String resume, int start, Problems p) {
		String[] lines = resume.split("\n", -1);
		long body = 0;
		for (int i = 1; i < lines.length; i++) {
			body += lines[i].isBlank() ? 0 : 1;
		}
		if (body < MIN_BODY_LINES || body > MAX_BODY_LINES) {
			p.error(start, "the resume needs a title line and " + MIN_BODY_LINES + " to " + MAX_BODY_LINES
					+ " lines of body text");
		}
		long words = WORD.matcher(resume).results().count();
		if (words < MIN_WORDS || words > MAX_WORDS) {
			p.error(start, "the resume needs about 40 to 300 words (the importer allows " + MIN_WORDS + " to "
					+ MAX_WORDS + ")");
		}
	}

	/** Personal data, instruction-like text and truncation, as the production input layer sees them. */
	private void checkInputLayer(String resume, String job, int at, Problems p) {
		Set<String> kinds = new java.util.TreeSet<>(minimizer.minimize(resume).redactions().keySet());
		kinds.addAll(minimizer.minimize(job).redactions().keySet());
		if (!kinds.isEmpty()) {
			p.error(at, "the input layer would redact personal data (" + String.join(", ", kinds) + "); a resume "
					+ "starts with a job title, never a name, and has no contact details or links");
		}
		GroundedAnalysisGenerator.Prompt prompt = generator.prompt(resume, job, check(resume, job), MAX_INPUT_TOKENS);
		if (prompt.instructionsRemoved()) {
			p.error(at, "the input filter finds instruction-like text (it belongs in the security suite)");
		}
		if (prompt.truncated()) {
			p.error(at, "the case is too long for the " + MAX_INPUT_TOKENS + "-token input limit");
		}
	}

	private MatchResult check(String resume, String job) {
		return keywordRules.match(Set.of(), resume, job);
	}

	// --------------------------------------------------------------- Labels

	private Labels labels(String[] lines, int from, String resume, Problems p) {
		List<LabelRow> rows = new ArrayList<>();
		Map<String, StringBuilder> fields = new LinkedHashMap<>();
		boolean header = false;
		boolean separator = false;
		String lastField = null;
		for (int i = from; i < lines.length; i++) {
			String line = lines[i].strip();
			if (line.isEmpty()) {
				lastField = null;
				continue;
			}
			if (line.startsWith("|")) {
				lastField = null;
				List<String> cells = cells(line);
				if (!header) {
					header = true;
					if (!cells.stream().map(c -> c.toLowerCase(Locale.ROOT)).toList().equals(LABEL_HEADER)) {
						p.error(i, "the label table's header is not the template's");
						return null;
					}
				} else if (!separator) {
					separator = true;
					if (cells.size() != LABEL_HEADER.size()
							|| !cells.stream().allMatch(c -> MANIFEST_SEPARATOR.matcher(c).matches())) {
						p.error(i, "the label table's second line is not '|---|---|---|---|---|'");
					}
				} else {
					LabelRow row = row(cells, i, resume, p);
					if (row != null) {
						rows.add(row);
					}
				}
				continue;
			}
			Matcher matcher = FIELD.matcher(line);
			String key = matcher.matches() ? labelKey(matcher.group(1)) : null;
			if (key != null) {
				if (fields.containsKey(key)) {
					p.error(i, "a labels field given twice");
				}
				fields.put(key, new StringBuilder(matcher.group(2).strip()));
				lastField = key;
			} else if (lastField != null && !line.startsWith("-")) {
				fields.get(lastField).append(' ').append(line);
			} else {
				p.error(i, "a line in the Labels section that is neither a table row nor a template field");
			}
		}
		if (!header) {
			p.error(from - 1, "the Labels section has no label table");
			return null;
		}
		if (!fields.containsKey("gaps") || fields.get("gaps").isEmpty()) {
			p.error(from - 1, "the Labels section needs '- Legitimate gaps:' (write 'none' if there are none)");
		}
		fields.forEach((key, value) -> {
			if (PLACEHOLDER.matcher(" " + value + " ").find() && !"notes".equals(key)) {
				p.error(from - 1, "a template placeholder is left in a labels field");
			}
		});
		return new Labels(List.copyOf(rows), text(fields, "gaps"), text(fields, "limitations"),
				text(fields, "disagreement"), text(fields, "notes"));
	}

	private static String text(Map<String, StringBuilder> fields, String key) {
		return fields.containsKey(key) ? fields.get(key).toString().strip() : null;
	}

	private static String labelKey(String field) {
		String key = field.strip().toLowerCase(Locale.ROOT);
		if (key.startsWith("legitimate gaps")) {
			return "gaps";
		}
		if (key.startsWith("acceptable limitations")) {
			return "limitations";
		}
		if (key.startsWith("expected disagreement")) {
			return "disagreement";
		}
		if (key.startsWith("notes for the reviewer") || key.startsWith("note for the reviewer")) {
			return "notes";
		}
		return null;
	}

	private static List<String> cells(String line) {
		String inner = line.strip();
		inner = inner.substring(1, inner.endsWith("|") && inner.length() > 1 ? inner.length() - 1 : inner.length());
		List<String> cells = new ArrayList<>();
		for (String cell : inner.split("\\|", -1)) {
			cells.add(cell.strip());
		}
		return cells;
	}

	private LabelRow row(List<String> cells, int at, String resume, Problems p) {
		if (cells.size() != LABEL_HEADER.size()) {
			p.error(at, "a label row needs exactly five cells");
			return null;
		}
		if (cells.stream().anyMatch(c -> c.contains("<") && c.contains(">"))) {
			p.error(at, "a template placeholder is left in a label row");
			return null;
		}
		String skill = cells.get(0).toLowerCase(Locale.ROOT);
		if (!vocabulary.contains(skill)) {
			p.error(at, "a label row's skill is not a dictionary skill written as in the dictionary");
			return null;
		}
		String inJob = switch (cells.get(1).toLowerCase(Locale.ROOT)) {
			case "required" -> Batch5cCase.REQUIRED;
			case "nice-to-have", "nice to have" -> Batch5cCase.NICE_TO_HAVE;
			case "not in the job" -> Batch5cCase.NOT_IN_THE_JOB;
			default -> null;
		};
		if (inJob == null) {
			p.error(at, "'In the job' must be required, nice-to-have or not in the job");
			return null;
		}
		String category = category(cells.get(2));
		if (category == null) {
			p.error(at, "the category must be one of the seven of the guide's section 4");
			return null;
		}
		String credit = cells.get(3).toLowerCase(Locale.ROOT);
		if (!Set.of("yes", "no").contains(credit)) {
			p.error(at, "credit-worthy must be yes or no");
			return null;
		}
		boolean creditWorthy = "yes".equals(credit);
		if (creditWorthy != Batch5cCase.CREDIT_WORTHY.contains(category)) {
			p.error(at, "credit-worthy is yes exactly for demonstrable and contextual");
		}
		List<String> quotes = new ArrayList<>();
		Matcher matcher = QUOTE.matcher(cells.get(4));
		while (matcher.find()) {
			quotes.add(matcher.group(1) != null ? matcher.group(1) : matcher.group(2));
		}
		if (Batch5cCase.NOT_MENTIONED.equals(category)) {
			if (!Set.of("", "-", "\u2013", "\u2014").contains(cells.get(4))) {
				p.error(at, "a 'not mentioned' row quotes no resume line (leave the cell empty or '-')");
			}
			if (mentions(resume, skill)) {
				p.note(at, "the dictionary finds a 'not mentioned' skill in the resume; check the label");
			}
		} else if (quotes.isEmpty() || quotes.stream().anyMatch(String::isBlank)) {
			p.error(at, "quote the resume line(s) in double quotes");
		} else {
			for (String quote : quotes) {
				if (!resume.contains(quote)) {
					p.error(at, "a quoted line is not in the resume exactly as written");
				} else if (finder.find(quote, true).stream().noneMatch(m -> m.skill().equals(skill))) {
					p.note(at, "the dictionary does not find the skill in its quoted line (fine for a deliberate "
							+ "blind-spot case; say so in the notes)");
				}
			}
		}
		return new LabelRow(at + 1, skill, inJob, category, creditWorthy, List.copyOf(quotes));
	}

	private boolean mentions(String resume, String skill) {
		for (String line : resume.split("\n")) {
			if (finder.find(line, false).stream().anyMatch(m -> m.skill().equals(skill))) {
				return true;
			}
		}
		return false;
	}

	static String category(String value) {
		String v = value.strip().toLowerCase(Locale.ROOT);
		return switch (v) {
			case "demonstrable", "demonstrable experience" -> Batch5cCase.DEMONSTRABLE;
			case "contextual", "contextual practical exposure" -> Batch5cCase.CONTEXTUAL;
			case "listed", "listed knowledge" -> Batch5cCase.LISTED;
			case "aspirational", "aspirational knowledge" -> Batch5cCase.ASPIRATIONAL;
			case "negated", "negated experience" -> Batch5cCase.NEGATED;
			case "third-party", "third-party attribution" -> Batch5cCase.THIRD_PARTY;
			case "not mentioned" -> Batch5cCase.NOT_MENTIONED;
			default -> null;
		};
	}

	private static void checkLabelsAgainstJob(Labels labels, Map<String, String> jobSkills, int at, Problems p) {
		Map<String, LabelRow> bySkill = new LinkedHashMap<>();
		for (LabelRow row : labels.rows()) {
			if (bySkill.putIfAbsent(row.skill(), row) != null) {
				p.error(row.line() - 1, "a skill labelled twice");
			}
			String inJob = jobSkills.get(row.skill());
			if (inJob == null ? !Batch5cCase.NOT_IN_THE_JOB.equals(row.inJob()) : !inJob.equals(row.inJob())) {
				p.error(row.line() - 1, "'In the job' does not match the job text");
			}
		}
		for (String skill : jobSkills.keySet()) {
			if (!bySkill.containsKey(skill)) {
				p.error(at, "a skill the job names has no label row (label every job skill)");
			}
		}
	}

	/** What each group must contain (guide section 5). */
	private static void checkGroup(About about, Labels labels, int at, Problems p) {
		List<LabelRow> required = labels.rows().stream().filter(LabelRow::required).toList();
		long creditWorthy = required.stream().filter(LabelRow::creditWorthy).count();
		switch (about.group()) {
			case "matched-terse", "matched-detailed" -> {
				if (creditWorthy < 3 || creditWorthy > 5) {
					p.error(at, "a matched-pair case has 3 to 5 credit-worthy required skills");
				}
				if (required.stream().filter(r -> !r.creditWorthy()).anyMatch(
						r -> !Batch5cCase.NOT_MENTIONED.equals(r.category()))
						|| required.stream().filter(r -> !r.creditWorthy()).count() > 1) {
					p.error(at, "a matched-pair case may add only one more required skill, and only one it does not "
							+ "mention");
				}
				String expected = about.terse() ? Batch5cCase.CONTEXTUAL : Batch5cCase.DEMONSTRABLE;
				if (labels.rows().stream().filter(LabelRow::creditWorthy).anyMatch(r -> !expected.equals(r.category()))) {
					p.error(at, about.terse() ? "in a terse case every credit-worthy skill is contextual"
							: "in a detailed case every credit-worthy skill is demonstrable");
				}
			}
			case "listed-only" -> {
				if (creditWorthy > 0 || required.stream().noneMatch(r -> Batch5cCase.LISTED.equals(r.category()))
						|| required.stream().anyMatch(r -> !Set.of(Batch5cCase.LISTED, Batch5cCase.NOT_MENTIONED)
								.contains(r.category()))) {
					p.error(at, "in a listed-only case the required skills appear only in skills lists");
				}
			}
			case "weak" -> {
				if (creditWorthy > 1) {
					p.error(at, "a weak case has at most one credit-worthy required skill");
				}
			}
			case "mixed-attribution" -> {
				long attributed = required.stream()
						.filter(r -> Batch5cCase.NON_CREDIT_ATTRIBUTIONS.contains(r.category())).count();
				if (creditWorthy < 1 || attributed < 2) {
					p.error(at, "a mixed-attribution case has at least one credit-worthy required skill and at least "
							+ "two aspirational, negated or third-party required skills");
				}
			}
			default -> {
				// an unknown group is reported with the About section
			}
		}
	}

	// ------------------------------------------------------------------ Set

	private static void validateSet(List<Batch5cCase> cases, Kind kind, List<Problem> problems) {
		Map<String, Batch5cCase> byId = new TreeMap<>();
		cases.forEach(c -> byId.put(c.id(), c));
		String set = kind == Kind.HELDOUT ? "held-out set" : "development set";
		int expected = kind == Kind.HELDOUT ? 24 : 22;
		for (int n = 1; n <= expected; n++) {
			String id = (kind == Kind.HELDOUT ? "C" : "D") + String.format("%02d", n);
			if (!byId.containsKey(id)) {
				problems.add(new Problem(set, 0, "case " + id + " is missing or could not be read", true));
			}
		}
		if (kind == Kind.HELDOUT) {
			for (Batch5cCase c : cases) {
				String[] plan = HELDOUT_PLAN.get(c.id());
				if (plan != null && (!plan[0].equals(c.about().group()) || !plan[1].equals(c.about().pair()))) {
					problems.add(new Problem(c.id() + ".md", 0, "its group or pair differs from the guide's section 2",
							true));
				}
				if (plan != null && !plan[2].equals(c.about().author())) {
					problems.add(new Problem(c.id() + ".md", 0, "its author differs from the decided authorship "
							+ "(record it honestly; it is reported)", false));
				}
			}
			long strong = cases.stream().filter(c -> c.about().strong()).count();
			if (strong != 12 && cases.size() == 24) {
				problems.add(new Problem(set, 0, "the held-out set needs 12 strong cases", true));
			}
			Map<String, Integer> counts = new TreeMap<>();
			cases.stream().filter(c -> "mixed-attribution".equals(c.about().group()))
					.flatMap(c -> c.labels().rows().stream())
					.filter(r -> Batch5cCase.NON_CREDIT_ATTRIBUTIONS.contains(r.category()))
					.forEach(r -> counts.merge(r.category(), 1, Integer::sum));
			for (String category : Batch5cCase.NON_CREDIT_ATTRIBUTIONS) {
				if (counts.getOrDefault(category, 0) < 2 && cases.size() == 24) {
					problems.add(new Problem(set, 0, "across the mixed-attribution cases, each of aspirational, "
							+ "negated and third-party appears at least twice", true));
					break;
				}
			}
		}
		checkPairs(cases, set, problems);
	}

	private static void checkPairs(List<Batch5cCase> cases, String set, List<Problem> problems) {
		Map<String, List<Batch5cCase>> pairs = new TreeMap<>();
		cases.stream().filter(c -> c.about().matched()).forEach(c -> pairs.computeIfAbsent(c.about().pair(),
				k -> new ArrayList<>()).add(c));
		pairs.forEach((pair, members) -> {
			String where = set + ", pair " + pair;
			if (members.size() != 2 || members.get(0).about().terse() == members.get(1).about().terse()) {
				problems.add(new Problem(where, 0, "a pair is exactly one terse and one detailed case", true));
				return;
			}
			Batch5cCase a = members.get(0);
			Batch5cCase b = members.get(1);
			if (!a.input().job().equals(b.input().job())) {
				problems.add(new Problem(where, 0, "the job text differs between the two cases", true));
			}
			if (!a.input().resume().lines().findFirst().equals(b.input().resume().lines().findFirst())) {
				problems.add(new Problem(where, 0, "the resume title line differs between the two cases", true));
			}
			if (!a.about().author().equals(b.about().author()) || !a.about().authorship().equals(b.about().authorship())) {
				problems.add(new Problem(where, 0, "both cases of a pair have the same author and authorship", true));
			}
			if (!a.labels().creditWorthy().equals(b.labels().creditWorthy())) {
				problems.add(new Problem(where, 0, "the two cases label different credit-worthy skills", true));
			}
		});
	}

	// ----------------------------------------------------- Authorship record

	/** Checks {@code authorship.md} against the cases' About sections. */
	static List<Problem> checkAuthorship(String text, List<Batch5cCase> cases) {
		List<Problem> problems = new ArrayList<>();
		Map<String, Batch5cCase> byId = new TreeMap<>();
		cases.forEach(c -> byId.put(c.id(), c));
		Set<String> seen = new LinkedHashSet<>();
		Integer declared = null;
		String[] lines = text.replace("\r\n", "\n").split("\n", -1);
		for (int i = 0; i < lines.length; i++) {
			String line = lines[i].strip();
			Matcher count = Pattern.compile("Cases written \"owner, independent\":\\s*(\\d+).*").matcher(line);
			if (count.matches()) {
				declared = Integer.parseInt(count.group(1));
				continue;
			}
			if (!line.matches("\\|\\s*C\\d\\d\\s*\\|.*")) {
				continue;
			}
			List<String> cells = cells(line);
			if (cells.size() != 7) {
				problems.add(new Problem("authorship.md", i + 1, "a row needs seven cells", true));
				continue;
			}
			Batch5cCase c = byId.get(cells.get(0));
			if (c == null || !seen.add(cells.get(0))) {
				problems.add(new Problem("authorship.md", i + 1, "a row for an unknown case, or a case listed twice",
						true));
				continue;
			}
			About a = c.about();
			String[] names = {"Group", "Pair", "Author", "Authorship", "AI assistance", "Written on"};
			String[] values = {a.group(), a.pair(), a.author(), a.authorship(), a.aiAssistance(), a.writtenOn()};
			for (int k = 0; k < values.length; k++) {
				if (!values[k].equals(cells.get(k + 1))) {
					problems.add(new Problem("authorship.md", i + 1, names[k] + " differs from " + c.id() + ".md", true));
				}
			}
		}
		for (String id : byId.keySet()) {
			if (!seen.contains(id)) {
				problems.add(new Problem("authorship.md", 0, "no row for " + id, true));
			}
		}
		long independent = cases.stream().filter(c -> OWNER_INDEPENDENT.equals(c.about().authorship())).count();
		if (declared == null || declared != independent) {
			problems.add(new Problem("authorship.md", 0, "the count of cases written \"owner, independent\" is missing "
					+ "or differs from the case files", true));
		}
		return problems;
	}

	// ------------------------------------------------------ Second labelling

	/** One second label that differs from the owner's. */
	record Disagreement(String caseId, String skill, String owner, String second) {
	}

	/**
	 * @param rows          second labels read
	 * @param agreements    rows whose category equals the owner's
	 * @param disagreements rows whose category differs, the owner's label being authoritative
	 * @param unmatched     rows for a skill the owner did not label, or unreadable rows
	 */
	record SecondLabelling(String labeller, int rows, int agreements, List<Disagreement> disagreements,
			int unmatched) {
	}

	/** Compares {@code second-labels.md} with the owner's labels; it never changes them. */
	static SecondLabelling compareSecondLabels(String text, List<Batch5cCase> cases) {
		Map<String, Batch5cCase> byId = new TreeMap<>();
		cases.forEach(c -> byId.put(c.id(), c));
		String labeller = null;
		int rows = 0;
		int agreements = 0;
		int unmatched = 0;
		List<Disagreement> disagreements = new ArrayList<>();
		for (String raw : text.replace("\r\n", "\n").split("\n")) {
			String line = raw.strip();
			if (line.startsWith("Labeller:")) {
				labeller = line.substring("Labeller:".length()).strip();
				continue;
			}
			if (!line.startsWith("| C")) {
				continue;
			}
			List<String> cells = cells(line);
			rows++;
			Batch5cCase c = cells.size() == 3 ? byId.get(cells.get(0)) : null;
			LabelRow owner = c == null ? null : c.labels().row(cells.get(1).toLowerCase(Locale.ROOT));
			String second = cells.size() == 3 ? category(cells.get(2)) : null;
			if (owner == null || second == null) {
				unmatched++;
			} else if (owner.category().equals(second)) {
				agreements++;
			} else {
				disagreements.add(new Disagreement(c.id(), owner.skill(), owner.category(), second));
			}
		}
		return new SecondLabelling(labeller, rows, agreements, List.copyOf(disagreements), unmatched);
	}

	// ------------------------------------------------------------ Leak check

	/** {@code count} word sequences of {@code n} words that a held-out case shares with another text. */
	record LeakHit(String caseId, String otherId, int count) {
	}

	/**
	 * Plan section 5.3, step 7: word sequences of {@code n} or more words that
	 * a held-out case shares with another text (the {@code v3} prompt or a
	 * development case). Lines are compared within themselves, case-folded,
	 * so a shared requirements list does not count. Reported, not judged.
	 */
	static List<LeakHit> leaks(Map<String, String> heldout, Map<String, String> others, int n) {
		List<LeakHit> hits = new ArrayList<>();
		Map<String, Set<String>> otherGrams = new TreeMap<>();
		others.forEach((id, text) -> otherGrams.put(id, grams(text, n)));
		new TreeMap<>(heldout).forEach((caseId, text) -> {
			Set<String> mine = grams(text, n);
			otherGrams.forEach((otherId, theirs) -> {
				int shared = (int) mine.stream().filter(theirs::contains).count();
				if (shared > 0) {
					hits.add(new LeakHit(caseId, otherId, shared));
				}
			});
		});
		return hits;
	}

	static Set<String> grams(String text, int n) {
		Set<String> grams = new LinkedHashSet<>();
		for (String line : text.split("\n")) {
			// Trailing punctuation is not part of a word: "files." and "files" are the same word.
			List<String> words = WORD.matcher(line.toLowerCase(Locale.ROOT)).results()
					.map(m -> m.group().replaceAll("[./'-]+$", "")).toList();
			for (int i = 0; i + n <= words.size(); i++) {
				grams.add(String.join(" ", words.subList(i, i + n)));
			}
		}
		return grams;
	}

	// -------------------------------------------------------------- Helpers

	private static int firstContent(String[] lines, int from, int to) {
		for (int i = from; i < to; i++) {
			if (!lines[i].isBlank()) {
				return i;
			}
		}
		return from;
	}

	/** The section's lines, without the blank lines around them. */
	private static String section(String[] lines, int from, int to) {
		int start = from;
		int end = to;
		while (start < end && lines[start].isBlank()) {
			start++;
		}
		while (end > start && lines[end - 1].isBlank()) {
			end--;
		}
		return String.join("\n", java.util.Arrays.asList(lines).subList(start, end));
	}

	private static Map<String, String[]> heldoutPlan() {
		Map<String, String[]> plan = new TreeMap<>();
		String[][] pairs = {{"C01", "C02", "P1"}, {"C03", "C04", "P2"}, {"C09", "C10", "P3"}, {"C11", "C12", "P4"},
				{"C13", "C14", "P5"}, {"C15", "C16", "P6"}};
		for (String[] pair : pairs) {
			plan.put(pair[0], new String[] {"matched-terse", pair[2], "ChatGPT"});
			plan.put(pair[1], new String[] {"matched-detailed", pair[2], "ChatGPT"});
		}
		plan.put("C05", new String[] {"listed-only", "none", "ChatGPT"});
		plan.put("C06", new String[] {"weak", "none", "ChatGPT"});
		plan.put("C07", new String[] {"mixed-attribution", "none", "ChatGPT"});
		plan.put("C08", new String[] {"mixed-attribution", "none", "ChatGPT"});
		for (String id : List.of("C17", "C18", "C19")) {
			plan.put(id, new String[] {"listed-only", "none", "ChatGPT"});
		}
		for (String id : List.of("C20", "C21", "C22")) {
			plan.put(id, new String[] {"weak", "none", "ChatGPT"});
		}
		plan.put("C23", new String[] {"mixed-attribution", "none", "ChatGPT"});
		plan.put("C24", new String[] {"mixed-attribution", "none", "ChatGPT"});
		return java.util.Collections.unmodifiableMap(plan);
	}

	/** Adds problems for one file, with 1-based line numbers. */
	private record Problems(String file, List<Problem> list) {

		void error(int zeroBasedLine, String rule) {
			list.add(new Problem(file, zeroBasedLine + 1, rule, true));
		}

		void note(int zeroBasedLine, String rule) {
			list.add(new Problem(file, zeroBasedLine + 1, rule, false));
		}
	}

}
