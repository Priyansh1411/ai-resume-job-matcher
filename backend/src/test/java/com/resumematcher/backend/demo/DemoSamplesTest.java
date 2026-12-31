package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.resumematcher.backend.dto.JobDescriptionText;
import org.junit.jupiter.api.Test;

class DemoSamplesTest {

	private final DemoSamples samples = new DemoSamples();

	@Test
	void everySampleIsSynthetic() {
		Pattern email = Pattern.compile("[A-Za-z0-9._%+-]+@([A-Za-z0-9.-]+)");
		Pattern phone = Pattern.compile("\\b(\\d{3})-(\\d{3})-(\\d{4})\\b");
		for (DemoSamples.SampleResume resume : samples.resumes()) {
			Matcher emails = email.matcher(resume.text());
			assertThat(emails.find()).as(resume.id()).isTrue();
			do {
				assertThat(emails.group(1)).as("reserved test domain only").isEqualTo("example.test");
			} while (emails.find());
			Matcher phones = phone.matcher(resume.text());
			assertThat(phones.find()).as(resume.id()).isTrue();
			do {
				assertThat(phones.group(2) + "-" + phones.group(3)).as("fictional 555-0100 to 555-0199 only")
						.matches("555-01\\d\\d");
			} while (phones.find());
			assertThat(resume.text()).contains("(fictional)");
		}
	}

	@Test
	void everySampleJobDescriptionIsAValidJobDescription() {
		for (DemoSamples.SampleJobDescription sample : samples.jobDescriptions()) {
			assertThat(sample.text().strip().length()).as(sample.id())
					.isBetween(JobDescriptionText.MIN_CHARACTERS, JobDescriptionText.MAX_CHARACTERS);
		}
	}

	@Test
	void idsAreUniqueAndLookupsWork() {
		assertThat(samples.resumes()).extracting(DemoSamples.SampleResume::id).doesNotHaveDuplicates();
		assertThat(samples.jobDescriptions()).extracting(DemoSamples.SampleJobDescription::id).doesNotHaveDuplicates();
		assertThat(samples.resume("backend-engineer")).isPresent();
		assertThat(samples.resume("../backend-engineer")).isEmpty();
		assertThat(samples.resume("")).isEmpty();
	}

	@Test
	void acceptsASampleJobDescriptionWhateverItsLineEndingsAndSurroundingSpace() {
		String sample = samples.jobDescriptions().get(0).text();
		assertThat(samples.isSampleJobDescription(sample)).isTrue();
		assertThat(samples.isSampleJobDescription(sample.replace("\n", "\r\n"))).isTrue();
		assertThat(samples.isSampleJobDescription("  \n" + sample + "\n\n  ")).isTrue();
	}

	@Test
	void refusesAnythingElseEvenANearCopy() {
		String sample = samples.jobDescriptions().get(0).text();
		assertThat(samples.isSampleJobDescription(sample + "My name is Jane and my email is jane@example.com")).isFalse();
		assertThat(samples.isSampleJobDescription(sample.replace("Java", "java"))).isFalse();
		assertThat(samples.isSampleJobDescription(sample.replace("Requirements", "Requirements "))).isFalse();
		assertThat(samples.isSampleJobDescription("")).isFalse();
		assertThat(samples.isSampleJobDescription(null)).isFalse();
	}

}
