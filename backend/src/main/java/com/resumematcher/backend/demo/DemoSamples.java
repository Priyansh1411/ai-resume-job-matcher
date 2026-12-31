package com.resumematcher.backend.demo;

import java.util.List;
import java.util.Optional;

import org.springframework.stereotype.Component;

/**
 * The only resumes and job descriptions the public demo accepts. Every
 * person, employer, address and number here is invented: emails use the
 * reserved example.test domain, phone numbers the fictional 555-0100 to 555-0199 range.
 */
@Component
public class DemoSamples {

	public record SampleResume(String id, String title, String filename, String text) {
	}

	public record SampleJobDescription(String id, String title, String text) {
	}

	private static final List<SampleResume> RESUMES = List.of(
			new SampleResume("backend-engineer", "Alex Example - Senior Backend Engineer",
					"sample-alex-example-backend-engineer.txt", """
					Alex Example
					alex.example@example.test | 202-555-0123
					Senior Backend Engineer

					Summary: backend engineer with eight years of experience building and running Java services.

					Skills: Java, Spring Boot, MySQL, Docker, Kubernetes, REST APIs, Git, React, TypeScript, AWS

					Experience
					Senior Backend Engineer, Example Hiring Co. (fictional)
					- Built Java microservices with Spring Boot and MySQL; designed REST APIs and SQL schemas.
					- Shipped the services in Docker on Kubernetes in AWS; Git and CI/CD with GitHub Actions.
					- Worked in an Agile team of six engineers.

					Education
					B.Sc. Computer Science, Example University (fictional)
					"""),
			new SampleResume("data-engineer", "Jordan Sample - Data Engineer",
					"sample-jordan-sample-data-engineer.txt", """
					Jordan Sample
					jordan.sample@example.test | 202-555-0145
					Data Engineer

					Summary: data engineer who builds batch pipelines and internal reporting tools.

					Skills: Python, Django, PostgreSQL, SQL, Pandas, NumPy, Docker, Git

					Experience
					Data Engineer, Sample Analytics Ltd. (fictional)
					- Wrote Python pipelines with Pandas and NumPy loading data into PostgreSQL.
					- Built an internal reporting site with Django; packaged services with Docker.

					Education
					B.Sc. Mathematics, Example University (fictional)
					"""),
			new SampleResume("pastry-chef", "Casey Placeholder - Pastry Chef",
					"sample-casey-placeholder-pastry-chef.txt", """
					Casey Placeholder
					casey.placeholder@example.test | 202-555-0178
					Pastry Chef

					Summary: pastry chef with ten years in restaurant and hotel kitchens.

					Experience
					Head Pastry Chef, Placeholder Bistro (fictional)
					- Laminated doughs, sourdough fermentation and seasonal menu design.
					- Ran food safety and stock control for a team of four.

					Education
					Diploma in Pastry Arts, Example Culinary School (fictional)
					"""));

	private static final List<SampleJobDescription> JOB_DESCRIPTIONS = List.of(
			new SampleJobDescription("senior-backend-engineer", "Senior Backend Engineer", """
					Senior Backend Engineer

					We are hiring a backend engineer to build and operate our hiring platform services.

					Requirements:
					- Strong Java and Spring Boot experience
					- MySQL and SQL schema design
					- Docker and Kubernetes in production
					- REST API design

					Preferred:
					- AWS
					- React and TypeScript
					- Terraform
					"""),
			new SampleJobDescription("data-engineer", "Data Engineer", """
					Data Engineer

					We are looking for a data engineer to build reliable data pipelines.

					Requirements:
					- Python and SQL
					- PostgreSQL
					- Pandas and NumPy
					- Docker

					Preferred:
					- Django
					- AWS
					- Machine learning
					"""),
			new SampleJobDescription("frontend-developer", "Frontend Developer", """
					Frontend Developer

					Join a small team building a hiring web app.

					Requirements:
					- React and TypeScript
					- JavaScript, HTML and CSS
					- REST API integration
					- Git

					Preferred:
					- Next.js
					- Tailwind CSS
					"""));

	public List<SampleResume> resumes() {
		return RESUMES;
	}

	public List<SampleJobDescription> jobDescriptions() {
		return JOB_DESCRIPTIONS;
	}

	public Optional<SampleResume> resume(String id) {
		return RESUMES.stream().filter(sample -> sample.id().equals(id)).findFirst();
	}

	/**
	 * Whether {@code text} is one of the sample job descriptions, ignoring
	 * only line-ending style and surrounding whitespace.
	 */
	public boolean isSampleJobDescription(String text) {
		if (text == null) {
			return false;
		}
		String normalized = normalize(text);
		return JOB_DESCRIPTIONS.stream().anyMatch(sample -> normalize(sample.text()).equals(normalized));
	}

	private static String normalize(String text) {
		return text.replace("\r\n", "\n").replace('\r', '\n').strip();
	}

}
