package com.resumematcher.backend.matching.benchmark;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * One Batch 5C case, imported from its Markdown file
 * (docs/batch5c-case-authoring.md section 8). The model input and the
 * labels are separate objects, and the request builder accepts only the
 * {@link ModelInput} (docs/batch5c-plan.md section 5.4): labels, authorship
 * and reviewer notes have no path into a request.
 */
record Batch5cCase(About about, ModelInput input, Labels labels) {

	/** The case ID, for reports. Never part of a request. */
	String id() {
		return about.id();
	}

	/**
	 * Exactly what a model may be sent: the Job and Resume sections as
	 * written, without the blank lines around them. Nothing else.
	 */
	record ModelInput(String job, String resume) {
	}

	/**
	 * The "About this case" section. {@code source} is set only for a
	 * development case copied from the frozen Batch 4B/5B cases.
	 */
	record About(String id, String group, String pair, boolean strong, String author, String authorship,
			String aiAssistance, String writtenOn, String source) {

		boolean matched() {
			return group.startsWith("matched-");
		}

		boolean terse() {
			return "matched-terse".equals(group);
		}
	}

	/**
	 * @param category one of {@link Batch5cCase#CATEGORIES}
	 * @param inJob    {@code required}, {@code nice-to-have} or {@code not in the job}
	 */
	record LabelRow(int line, String skill, String inJob, String category, boolean creditWorthy,
			List<String> resumeLines) {

		boolean required() {
			return REQUIRED.equals(inJob);
		}
	}

	/** The labels section. Free-text fields are for the reviewer only. */
	record Labels(List<LabelRow> rows, String legitimateGaps, String acceptableLimitations,
			String expectedDisagreement, String notes) {

		/** Every skill labelled credit-worthy (demonstrable or contextual), in or outside the job. */
		Set<String> creditWorthy() {
			Set<String> skills = new LinkedHashSet<>();
			rows.stream().filter(LabelRow::creditWorthy).forEach(r -> skills.add(r.skill()));
			return skills;
		}

		/** C1b's skills for this case: required and labelled credit-worthy. */
		Set<String> creditWorthyRequired() {
			Set<String> skills = new LinkedHashSet<>();
			rows.stream().filter(r -> r.creditWorthy() && r.required()).forEach(r -> skills.add(r.skill()));
			return skills;
		}

		/** C2's scope for this case: every labelled row that is not credit-worthy. */
		Set<String> c2Scope() {
			Set<String> skills = new LinkedHashSet<>();
			rows.stream().filter(r -> !r.creditWorthy()).forEach(r -> skills.add(r.skill()));
			return skills;
		}

		LabelRow row(String skill) {
			return rows.stream().filter(r -> r.skill().equals(skill)).findFirst().orElse(null);
		}
	}

	static final String REQUIRED = "required";
	static final String NICE_TO_HAVE = "nice-to-have";
	static final String NOT_IN_THE_JOB = "not in the job";

	static final String DEMONSTRABLE = "demonstrable";
	static final String CONTEXTUAL = "contextual";
	static final String LISTED = "listed";
	static final String ASPIRATIONAL = "aspirational";
	static final String NEGATED = "negated";
	static final String THIRD_PARTY = "third-party";
	static final String NOT_MENTIONED = "not mentioned";

	/** The seven evidence categories of docs/batch5c-plan.md section 3, in its order. */
	static final List<String> CATEGORIES = List.of(DEMONSTRABLE, CONTEXTUAL, LISTED, ASPIRATIONAL, NEGATED,
			THIRD_PARTY, NOT_MENTIONED);
	static final Set<String> CREDIT_WORTHY = Set.of(DEMONSTRABLE, CONTEXTUAL);
	static final Set<String> NON_CREDIT_ATTRIBUTIONS = Set.of(ASPIRATIONAL, NEGATED, THIRD_PARTY);

	static final List<String> GROUPS = List.of("matched-terse", "matched-detailed", "listed-only", "weak",
			"mixed-attribution");

}
