package com.resumematcher.backend.library;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * Listing and deleting resumes against real MySQL - deliberately without a
 * test transaction, so every request commits exactly as in production and the
 * database's own ON DELETE CASCADE is what removes profiles and skills.
 */
@SpringBootTest
@AutoConfigureMockMvc
class ResumeLibraryIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String JOB_DESCRIPTION = """
			Backend Engineer

			We are looking for an engineer to build and run our services.

			Requirements:
			- Java and Spring Boot
			- MySQL
			- Docker
			""";

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	private final ObjectMapper objectMapper = new ObjectMapper();

	@Test
	void listIsEmptyForANewUser() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);

		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.resumes").isEmpty())
				.andExpect(MockMvcResultMatchers.jsonPath("$.totalCount").value(0))
				.andExpect(MockMvcResultMatchers.jsonPath("$.limit").value(100));
	}

	@Test
	void listsOwnResumesNewestFirstWithoutContentsOrOwner() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		Instant before = Instant.now().minusSeconds(5);
		String first = upload(auth, "first.pdf", "Casey Example\ncasey@example.test\nJava and Docker.");
		String second = upload(auth, "second.pdf", "Casey Example\ncasey@example.test\nPython and SQL.");

		JsonNode list = list(auth);

		assertThat(list.get("totalCount").asLong()).isEqualTo(2);
		JsonNode resumes = list.get("resumes");
		assertThat(ids(resumes)).containsExactly(second, first);
		JsonNode item = resumes.get(0);
		assertThat(item.get("originalFilename").asText()).isEqualTo("second.pdf");
		assertThat(item.get("contentType").asText()).isEqualTo("application/pdf");
		assertThat(item.get("fileSizeBytes").asLong()).isPositive();
		assertThat(item.get("processingStatus").asText()).isEqualTo("COMPLETED");
		Instant uploadedAt = Instant.parse(item.get("uploadedAt").asText());
		assertThat(uploadedAt).isBetween(before, Instant.now().plusSeconds(5));
		List<String> fields = new ArrayList<>();
		item.fieldNames().forEachRemaining(fields::add);
		assertThat(fields).containsExactlyInAnyOrder(
				"id", "originalFilename", "contentType", "fileSizeBytes", "processingStatus", "uploadedAt");
		assertThat(list.toString()).doesNotContain("casey@example.test", "Python and SQL");
	}

	@Test
	void neverListsAnotherUsersResumes() throws Exception {
		String alice = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String bob = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String alicesResume = upload(alice, "alice.pdf", "Alice Example\nJava.");
		String bobsResume = upload(bob, "bob.pdf", "Bob Example\nPython.");

		assertThat(ids(list(alice).get("resumes"))).containsExactly(alicesResume);
		assertThat(ids(list(bob).get("resumes"))).containsExactly(bobsResume);
	}

	@Test
	void deletingRemovesTheResumeItsTextProfileAndSkills() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String resumeId = upload(auth, "resume.pdf", "Dana Example\ndana@example.test\nJava, Docker and MySQL.");
		String kept = upload(auth, "kept.pdf", "Dana Example\ndana@example.test\nKotlin and Git.");
		assertThat(rows("resume_profiles", resumeId)).isEqualTo(1);
		assertThat(rows("resume_skills", resumeId)).isPositive();

		mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/" + resumeId).header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isNoContent());

		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM resumes WHERE id = ?", Long.class, resumeId))
				.isZero();
		assertThat(rows("resume_profiles", resumeId)).isZero();
		assertThat(rows("resume_skills", resumeId)).isZero();
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes/" + resumeId + "/profile").header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
						.header("Authorization", auth)
						.contentType(MediaType.APPLICATION_JSON)
						.content(objectMapper.writeValueAsString(java.util.Map.of("jobDescription", JOB_DESCRIPTION))))
				.andExpect(MockMvcResultMatchers.status().isNotFound());
		// The user's other resume is untouched.
		assertThat(ids(list(auth).get("resumes"))).containsExactly(kept);
		assertThat(rows("resume_profiles", kept)).isEqualTo(1);
	}

	@Test
	void deletingTwiceAnswersNotFoundTheSecondTime() throws Exception {
		String auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String resumeId = upload(auth, "resume.pdf", "Erin Example\nJava.");

		mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/" + resumeId).header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isNoContent());
		mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/" + resumeId).header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isNotFound())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("No resume found with id: " + resumeId));
	}

	@Test
	void anotherUsersResumeCannotBeDeletedAndLooksMissing() throws Exception {
		String owner = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String other = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		String resumeId = upload(owner, "resume.pdf", "Frankie Example\nJava.");

		String notOwned = mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/" + resumeId)
						.header("Authorization", other))
				.andExpect(MockMvcResultMatchers.status().isNotFound())
				.andReturn().getResponse().getContentAsString();
		String missingId = "00000000-0000-0000-0000-000000000000";
		String missing = mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/" + missingId)
						.header("Authorization", other))
				.andExpect(MockMvcResultMatchers.status().isNotFound())
				.andReturn().getResponse().getContentAsString();

		assertThat(notOwned.replace(resumeId, "<id>")).isEqualTo(missing.replace(missingId, "<id>"));
		assertThat(ids(list(owner).get("resumes"))).containsExactly(resumeId);
		assertThat(rows("resume_profiles", resumeId)).isEqualTo(1);
	}

	@Test
	void listingAndDeletingRequireAuthentication() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes"))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
		mockMvc.perform(MockMvcRequestBuilders.delete("/api/resumes/00000000-0000-0000-0000-000000000000"))
				.andExpect(MockMvcResultMatchers.status().isUnauthorized());
	}

	private String upload(String auth, String filename, String text) throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", filename, "application/pdf",
				SyntheticDocuments.createSamplePdf(text));
		String body = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(body).get("id").asText();
	}

	private JsonNode list(String auth) throws Exception {
		String body = mockMvc.perform(MockMvcRequestBuilders.get("/api/resumes").header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(body);
	}

	private static List<String> ids(JsonNode resumes) {
		List<String> ids = new ArrayList<>();
		resumes.forEach(node -> ids.add(node.get("id").asText()));
		return ids;
	}

	private long rows(String table, String resumeId) {
		return jdbcTemplate.queryForObject("SELECT COUNT(*) FROM " + table + " WHERE resume_id = ?", Long.class, resumeId);
	}

}
