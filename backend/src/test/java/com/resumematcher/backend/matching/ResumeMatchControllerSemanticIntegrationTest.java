package com.resumematcher.backend.matching;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.Mockito.when;

import java.util.List;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "matching.semantic.enabled=true")
class ResumeMatchControllerSemanticIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@MockitoBean
	private EmbeddingClient embeddingClient;

	private final ObjectMapper objectMapper = new ObjectMapper();
	private String authHeader;

	@BeforeEach
	void authenticate() throws Exception {
		authHeader = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		org.mockito.Mockito.lenient().when(embeddingClient.maxInputTokens()).thenReturn(4000L);
	}

	private String uploadCanaryResume() throws Exception {
		byte[] content = SyntheticDocuments.createSamplePdf(
				"Jane Doe\njane.doe@example.com\n+1 415 555 0199\nSkilled in Java, Docker and MySQL.");
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", content);
		String uploadResponseBody = mockMvc.perform(
						MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
								.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(uploadResponseBody).get("id").asText();
	}

	private JsonNode match(String resumeId, String body) throws Exception {
		String response = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
						.header("Authorization", authHeader)
						.contentType(MediaType.APPLICATION_JSON)
						.content(body))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn().getResponse().getContentAsString();
		return objectMapper.readTree(response);
	}

	private static final String JOB = "We are looking for a backend engineer experienced with Java, "
			+ "Kubernetes and AWS to help build and operate our cloud platform at scale.";

	@Test
	void sendsNothingToTheProviderUnlessTheUserOptsIn() throws Exception {
		String resumeId = uploadCanaryResume();

		JsonNode withoutFlag = match(resumeId, "{\"jobDescription\":\"" + JOB + "\"}");
		JsonNode declined = match(resumeId, "{\"jobDescription\":\"" + JOB + "\",\"useExternalAi\":false}");

		for (JsonNode json : List.of(withoutFlag, declined)) {
			assertThat(json.get("matchingMode").asText()).isEqualTo("KEYWORD");
			assertThat(json.get("matchScorePercentage").asInt()).isEqualTo(33);
		}
		org.mockito.Mockito.verify(embeddingClient, org.mockito.Mockito.never()).embed(anyList());
	}

	@Test
	@SuppressWarnings("unchecked")
	void sendsOnlyMinimisedTextToTheProvider() throws Exception {
		when(embeddingClient.embed(anyList()))
				.thenReturn(List.of(new float[] { 1f, 0f }, new float[] { 1f, 0f }));
		String resumeId = uploadCanaryResume();

		JsonNode json = match(resumeId, "{\"jobDescription\":\"" + JOB + "\",\"useExternalAi\":true}");

		assertThat(json.get("matchingMode").asText()).isEqualTo("SEMANTIC");
		org.mockito.ArgumentCaptor<List<String>> sent = org.mockito.ArgumentCaptor.forClass(List.class);
		org.mockito.Mockito.verify(embeddingClient).embed(sent.capture());
		String resumeSent = sent.getValue().get(0);
		assertThat(resumeSent).contains("Java", "[email]", "[phone]", "[name]")
				.doesNotContain("jane.doe@example.com", "555 0199", "Jane Doe");
	}

	@Test
	void reportsSemanticSimilarityBesideTheKeywordScoreWhenEnabled() throws Exception {
		when(embeddingClient.embed(anyList()))
				.thenReturn(List.of(new float[] { 1f, 0f }, new float[] { 1f, 0f }));

		byte[] content = SyntheticDocuments.createSamplePdf(
				"Jane Doe\njane.doe@example.com\nSkilled in Java, Docker and MySQL.");
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", content);

		String uploadResponseBody = mockMvc.perform(
						MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
								.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		String resumeId = objectMapper.readTree(uploadResponseBody).get("id").asText();

		String jobDescription = "We are looking for a backend engineer experienced with Java, "
				+ "Kubernetes and AWS to help build and operate our cloud platform at scale.";

		String matchResponseBody = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
						.header("Authorization", authHeader)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + jobDescription + "\",\"useExternalAi\":true}"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn().getResponse().getContentAsString();

		JsonNode matchJson = objectMapper.readTree(matchResponseBody);

		// The mocked client always returns identical vectors, so cosine similarity
		// is 1.0 => 100%, reported beside the score. The score stays the keyword
		// score: Java evidenced, Kubernetes and AWS not, all required => 2/6 = 33%.
		assertThat(matchJson.get("semanticSimilarityPercentage").asInt()).isEqualTo(100);
		assertThat(matchJson.get("matchScorePercentage").asInt()).isEqualTo(33);
		assertThat(matchJson.get("matchingMode").asText()).isEqualTo("SEMANTIC");
		assertThat(matchJson.get("scoringVersion").asText()).isEqualTo("keyword-v2");

		// The skill breakdown must still be the keyword-derived one.
		assertThat(matchJson.get("matchedSkills").toString()).contains("java");
		assertThat(matchJson.get("missingSkills").toString()).contains("kubernetes", "aws");
	}

	@Test
	void fallsBackToKeywordScoreEndToEndWhenTheEmbeddingProviderFails() throws Exception {
		when(embeddingClient.embed(anyList())).thenThrow(new EmbeddingException("provider unreachable"));

		byte[] content = SyntheticDocuments.createSamplePdf(
				"Jane Doe\njane.doe@example.com\nSkilled in Java, Docker and MySQL.");
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", content);

		String uploadResponseBody = mockMvc.perform(
						MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
								.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		String resumeId = objectMapper.readTree(uploadResponseBody).get("id").asText();

		String jobDescription = "We are looking for a backend engineer experienced with Java, "
				+ "Kubernetes and AWS to help build and operate our cloud platform at scale.";

		String matchResponseBody = mockMvc.perform(MockMvcRequestBuilders.post("/api/resumes/" + resumeId + "/match")
						.header("Authorization", authHeader)
						.contentType(MediaType.APPLICATION_JSON)
						.content("{\"jobDescription\":\"" + jobDescription + "\",\"useExternalAi\":true}"))
				.andExpect(MockMvcResultMatchers.status().isOk())
				.andReturn().getResponse().getContentAsString();

		JsonNode matchJson = objectMapper.readTree(matchResponseBody);

		// The embedding provider always fails, so this must equal the exact
		// keyword-only score for this input (proven elsewhere to be 33%).
		assertThat(matchJson.get("matchScorePercentage").asInt()).isEqualTo(33);
		// ...and says so, instead of silently changing what the score means.
		assertThat(matchJson.get("matchingMode").asText()).isEqualTo("KEYWORD_FALLBACK");
		assertThat(matchJson.get("notice").asText()).contains("Semantic matching was unavailable");
	}

}
