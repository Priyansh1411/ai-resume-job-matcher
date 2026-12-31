package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThatCode;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.junit.jupiter.api.Test;

class DemoInputPolicyTest {

	private final DemoSamples samples = new DemoSamples();

	private DemoInputPolicy policy(boolean demo) {
		return new DemoInputPolicy(new PublicDemoSettings(demo, false, false, false), samples);
	}

	@Test
	void outsideTheDemoEverythingIsAllowedAsBefore() {
		assertThatCode(() -> policy(false).requireUploadsAllowed()).doesNotThrowAnyException();
		assertThatCode(() -> policy(false).requireAllowedJobDescription("Any job description at all"))
				.doesNotThrowAnyException();
	}

	@Test
	void inTheDemoUploadsAndOtherJobDescriptionsAreRefused() {
		assertThatThrownBy(() -> policy(true).requireUploadsAllowed())
				.isInstanceOf(DemoRestrictionException.class)
				.hasMessage(DemoInputPolicy.UPLOADS_DISABLED);
		assertThatThrownBy(() -> policy(true).requireAllowedJobDescription("Any job description at all"))
				.isInstanceOf(DemoRestrictionException.class)
				.hasMessage(DemoInputPolicy.SAMPLE_JOB_DESCRIPTIONS_ONLY);
		assertThatCode(() -> policy(true).requireAllowedJobDescription(samples.jobDescriptions().get(1).text()))
				.doesNotThrowAnyException();
	}

}
