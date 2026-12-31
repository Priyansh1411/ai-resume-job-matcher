package com.resumematcher.backend.demo;

import org.springframework.stereotype.Component;

/**
 * What the public demo accepts as input, enforced here on the server: no
 * uploaded files, and only the sample job descriptions. The frontend hides
 * the other inputs too, but that is a convenience, not the control. Outside
 * the demo everything is allowed, as before.
 */
@Component
public class DemoInputPolicy {

	static final String UPLOADS_DISABLED = "Uploads are turned off in this public demo. "
			+ "Choose one of the sample resumes instead.";
	static final String SAMPLE_JOB_DESCRIPTIONS_ONLY = "This public demo only accepts its sample job descriptions. "
			+ "Choose one of them instead.";

	private final PublicDemoSettings settings;
	private final DemoSamples samples;

	public DemoInputPolicy(PublicDemoSettings settings, DemoSamples samples) {
		this.settings = settings;
		this.samples = samples;
	}

	public void requireUploadsAllowed() {
		if (settings.isEnabled()) {
			throw new DemoRestrictionException(UPLOADS_DISABLED);
		}
	}

	public void requireAllowedJobDescription(String jobDescription) {
		if (settings.isEnabled() && !samples.isSampleJobDescription(jobDescription)) {
			throw new DemoRestrictionException(SAMPLE_JOB_DESCRIPTIONS_ONLY);
		}
	}

}
