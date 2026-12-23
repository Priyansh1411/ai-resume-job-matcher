package com.resumematcher.backend.matching;

import java.util.List;

/**
 * How one job requirement is supported by the resume (matching v2).
 *
 * @param importance whether the job requires or prefers the skill
 * @param status     EVIDENCED (claimed in experience or other narrative),
 *                   LISTED_ONLY (claimed only in a skills list - supported by
 *                   nothing else, so uncertain) or NOT_EVIDENCED. Not
 *                   evidenced is not proof the candidate lacks the skill:
 *                   the resume may just not say so.
 * @param reason     why it is LISTED_ONLY or NOT_EVIDENCED: LISTED_ONLY,
 *                   NOT_MENTIONED, NEGATED, ASPIRATIONAL, THIRD_PARTY or
 *                   INSTRUCTION_LIKE; null when EVIDENCED
 * @param evidence   up to two lines of the candidate's own resume (personal
 *                   data removed, at most 200 characters each); never generated
 */
public record RequirementEvidence(String skill, Importance importance, Status status, String reason,
		List<String> evidence) {

	public enum Importance {
		REQUIRED, PREFERRED
	}

	public enum Status {
		EVIDENCED, LISTED_ONLY, NOT_EVIDENCED
	}

}
