package com.resumematcher.backend.security;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.UUID;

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
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.transaction.annotation.Transactional;

/**
 * For every endpoint that takes a resume id, another user's resume and a
 * resume id that doesn't exist at all produce the same response - same
 * status, same body apart from echoing the requested id - so ids can't be
 * probed for existence. The owner keeps full access.
 *
 * <p>Analysis is enabled but never reached: the ownership check comes first,
 * and the owner's own request is only checked for not being a 404 (no AI
 * provider is configured in tests, so it ends in 503).
 */
@SpringBootTest
@AutoConfigureMockMvc
@Transactional
@TestPropertySource(properties = "analysis.enabled=true")
class ResumeExistenceNotDisclosedIntegrationTest extends AbstractMySqlIntegrationTest {

	private static final String JOB_DESCRIPTION = "We are looking for a backend engineer experienced with Java, "
			+ "Kubernetes and AWS to help build and operate our cloud platform at scale.";

	@Autowired
	private MockMvc mockMvc;

	private final ObjectMapper objectMapper = new ObjectMapper();

	private String ownerAuthHeader;
	private String otherUserAuthHeader;
	private String ownersResumeId;

	@BeforeEach
	void uploadAResumeAsTheOwner() throws Exception {
		ownerAuthHeader = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		otherUserAuthHeader = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Jane Doe\njane.doe@example.com\nSkilled in Java, Docker and MySQL."));
		String body = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", ownerAuthHeader))
				.andReturn().getResponse().getContentAsString();
		ownersResumeId = objectMapper.readTree(body).get("id").asText();
	}

	@Test
	void profileLookupDoesNotRevealWhetherAResumeExists() throws Exception {
		assertIndistinguishable(id -> MockMvcRequestBuilders.get("/api/resumes/" + id + "/profile"));
	}

	@Test
	void matchingDoesNotRevealWhetherAResumeExists() throws Exception {
		assertIndistinguishable(id -> jsonPost("/api/resumes/" + id + "/match"));
	}

	@Test
	void analysisDoesNotRevealWhetherAResumeExists() throws Exception {
		assertIndistinguishable(id -> jsonPost("/api/resumes/" + id + "/analysis", ",\"externalAiConsent\":true"));
	}

	@Test
	void theConsentCheckAlsoRevealsNothingAboutTheResume() throws Exception {
		// Consent is checked before ownership; the refusal must not depend on the resume.
		assertIndistinguishable(id -> jsonPost("/api/resumes/" + id + "/analysis"), 400);
	}

	private interface RequestForId {
		MockHttpServletRequestBuilder build(String resumeId);
	}

	private void assertIndistinguishable(RequestForId request) throws Exception {
		assertIndistinguishable(request, 404);
	}

	private void assertIndistinguishable(RequestForId request, int expectedStatus) throws Exception {
		String missingId = UUID.randomUUID().toString();

		MockHttpServletResponse othersResume = mockMvc.perform(
				request.build(ownersResumeId).header("Authorization", otherUserAuthHeader)).andReturn().getResponse();
		MockHttpServletResponse missingResume = mockMvc.perform(
				request.build(missingId).header("Authorization", otherUserAuthHeader)).andReturn().getResponse();

		assertThat(othersResume.getStatus()).isEqualTo(expectedStatus);
		assertThat(missingResume.getStatus()).isEqualTo(expectedStatus);
		assertThat(othersResume.getContentType()).isEqualTo(missingResume.getContentType());
		assertThat(othersResume.getContentAsString().replace(ownersResumeId, "{id}"))
				.isEqualTo(missingResume.getContentAsString().replace(missingId, "{id}"));

		// Ownership checks are unchanged for the actual owner.
		MockHttpServletResponse ownersRequest = mockMvc.perform(
				request.build(ownersResumeId).header("Authorization", ownerAuthHeader)).andReturn().getResponse();
		assertThat(ownersRequest.getStatus()).isNotEqualTo(404).isNotEqualTo(403).isNotEqualTo(401);
	}

	private static MockHttpServletRequestBuilder jsonPost(String path) {
		return jsonPost(path, "");
	}

	private static MockHttpServletRequestBuilder jsonPost(String path, String extraFields) {
		return MockMvcRequestBuilders.post(path)
				.contentType(MediaType.APPLICATION_JSON)
				.content("{\"jobDescription\":\"" + JOB_DESCRIPTION + "\"" + extraFields + "}");
	}

}
