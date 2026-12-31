package com.resumematcher.backend.demo;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.ApplicationContext;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;

/**
 * Outside the public demo - the default - nothing changes: no expiry, no
 * cleanup, uploads and any job description accepted, the sample endpoint
 * absent.
 */
@SpringBootTest
@AutoConfigureMockMvc
class PublicDemoOffIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final ObjectMapper OBJECT_MAPPER = new ObjectMapper();

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private ApplicationContext applicationContext;

	private record Credentials(String email, String password) {
	}

	private record MatchBody(String jobDescription) {
	}

	@Test
	void behavesExactlyAsBefore() throws Exception {
		mockMvc.perform(MockMvcRequestBuilders.get("/api/demo"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.enabled").value(false))
				.andExpect(MockMvcResultMatchers.jsonPath("$.sampleResumes.length()").value(0))
				.andExpect(MockMvcResultMatchers.jsonPath("$.sampleJobDescriptions.length()").value(0));
		assertThat(applicationContext.getBeansOfType(RetentionCleanupConfiguration.RetentionCleanupJob.class)).isEmpty();

		String email = "not-demo-" + UUID.randomUUID() + "@example.test";
		String body = mockMvc.perform(MockMvcRequestBuilders.post("/api/auth/register").contentType(MediaType.APPLICATION_JSON)
						.content(OBJECT_MAPPER.writeValueAsString(new Credentials(email, "correct-horse-battery-staple"))))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String auth = "Bearer " + OBJECT_MAPPER.readTree(body).get("token").asText();

		mockMvc.perform(MockMvcRequestBuilders.get("/api/account").header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andExpect(MockMvcResultMatchers.jsonPath("$.email").value(email))
				.andExpect(MockMvcResultMatchers.jsonPath("$.createdAt").isString())
				.andExpect(MockMvcResultMatchers.jsonPath("$.expiresAt").doesNotExist());
		assertThat(jdbcTemplate.queryForObject("SELECT COUNT(*) FROM users WHERE email = ? AND expires_at IS NULL",
				Integer.class, email)).isEqualTo(1);

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/samples/backend-engineer").header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isNotFound());

		MockMultipartFile file = new MockMultipartFile("file", "cv.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Synthetic Person Java Spring Boot MySQL Docker"));
		String upload = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", auth))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		String resumeId = OBJECT_MAPPER.readTree(upload).get("id").asText();

		mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match").header("Authorization", auth)
						.contentType(MediaType.APPLICATION_JSON)
						.content(OBJECT_MAPPER.writeValueAsString(new MatchBody("Any job description at all, "
								+ "written by whoever is hiring: Java, Spring Boot, MySQL and Docker experience required."))))
				.andExpect(MockMvcResultMatchers.status().isOk());
	}

}
