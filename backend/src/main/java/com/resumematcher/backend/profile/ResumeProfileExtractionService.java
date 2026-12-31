package com.resumematcher.backend.profile;

import com.resumematcher.backend.entity.ProfileStatus;
import com.resumematcher.backend.entity.ResumeProfile;
import com.resumematcher.backend.entity.ResumeSkill;
import com.resumematcher.backend.repository.ResumeProfileRepository;
import com.resumematcher.backend.repository.ResumeSkillRepository;
import org.springframework.stereotype.Service;

/**
 * Extracts a resume's profile (name, email, phone, skills) and stores it.
 *
 * <p>Two steps, so an upload can do all the work before it writes anything:
 * {@link #extract} only computes, in memory; {@link #store} only writes, once,
 * with the final status - inside the upload's one transaction, so no reader
 * ever sees a half-written profile (there is no PROCESSING row any more).
 */
@Service
public class ResumeProfileExtractionService {

	private final ResumeProfileExtractor resumeProfileExtractor;
	private final ResumeProfileRepository resumeProfileRepository;
	private final ResumeSkillRepository resumeSkillRepository;

	/** The outcome of {@link #extract}: the profile, or null if extraction failed. */
	public record ProfileOutcome(ExtractedProfile profile) {

		public boolean completed() {
			return profile != null;
		}

	}

	public ResumeProfileExtractionService(ResumeProfileExtractor resumeProfileExtractor,
			ResumeProfileRepository resumeProfileRepository, ResumeSkillRepository resumeSkillRepository) {
		this.resumeProfileExtractor = resumeProfileExtractor;
		this.resumeProfileRepository = resumeProfileRepository;
		this.resumeSkillRepository = resumeSkillRepository;
	}

	/** Computes the profile; writes nothing. A failure becomes a FAILED outcome. */
	public ProfileOutcome extract(String resumeText) {
		try {
			return new ProfileOutcome(resumeProfileExtractor.extract(resumeText));
		} catch (Exception e) {
			return new ProfileOutcome(null);
		}
	}

	/** Writes the profile row once, with its final status, and its skills. */
	public void store(String resumeId, ProfileOutcome outcome) {
		ResumeProfile profile = new ResumeProfile();
		profile.setResumeId(resumeId);
		if (outcome.completed()) {
			ExtractedProfile extracted = outcome.profile();
			profile.setFullName(extracted.fullName());
			profile.setEmail(extracted.email());
			profile.setPhone(extracted.phone());
			profile.setProfileStatus(ProfileStatus.COMPLETED);
		} else {
			profile.setProfileStatus(ProfileStatus.FAILED);
		}
		resumeProfileRepository.save(profile);
		if (outcome.completed()) {
			outcome.profile().skills().forEach(skill -> resumeSkillRepository.save(new ResumeSkill(resumeId, skill)));
		}
	}

	public void extractAndStoreProfile(String resumeId, String resumeText) {
		store(resumeId, extract(resumeText));
	}

}
