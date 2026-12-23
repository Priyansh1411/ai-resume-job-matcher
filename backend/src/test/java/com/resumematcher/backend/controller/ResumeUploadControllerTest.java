package com.resumematcher.backend.controller;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.Optional;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.resumematcher.backend.entity.ProcessingStatus;
import com.resumematcher.backend.entity.Resume;
import com.resumematcher.backend.repository.ResumeRepository;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import jakarta.persistence.EntityManager;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;
import org.springframework.test.web.servlet.result.MockMvcResultMatchers;
import org.springframework.transaction.annotation.Transactional;

@SpringBootTest
@AutoConfigureMockMvc
@Transactional
class ResumeUploadControllerTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private ResumeRepository resumeRepository;

	@Autowired
	private EntityManager entityManager;

	private final ObjectMapper objectMapper = new ObjectMapper();
	private String authHeader;

	@BeforeEach
	void authenticate() throws Exception {
		authHeader = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
	}

	@Test
	void uploadsPdfResumeSuccessfully() throws Exception {
		byte[] content = SyntheticDocuments.createSamplePdf("Synthetic resume content for testing");
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", content);

		String responseBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload")
						.file(file)
						.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		JsonNode json = objectMapper.readTree(responseBody);

		assertThat(json.get("id").asText()).isNotBlank();
		assertThat(json.get("originalFilename").asText()).isEqualTo("resume.pdf");
		assertThat(json.get("contentType").asText()).isEqualTo("application/pdf");
		assertThat(json.get("fileSizeBytes").asLong()).isEqualTo(content.length);
		assertThat(json.get("processingStatus").asText()).isEqualTo("COMPLETED");
		assertThat(json.has("extractedText")).isFalse();

		Optional<Resume> saved = resumeRepository.findById(json.get("id").asText());
		assertThat(saved).isPresent();
		assertThat(saved.get().getOriginalFilename()).isEqualTo("resume.pdf");
		assertThat(saved.get().getContentType()).isEqualTo("application/pdf");
		assertThat(saved.get().getFileSizeBytes()).isEqualTo(content.length);
		assertThat(saved.get().getProcessingStatus()).isEqualTo(ProcessingStatus.COMPLETED);
		assertThat(saved.get().getExtractedText()).isNotBlank();
		assertThat(saved.get().getOwnerId()).isNotBlank();
	}

	@Test
	void uploadsDocxResumeSuccessfully() throws Exception {
		byte[] content = SyntheticDocuments.createSampleDocx("Synthetic resume content for testing");
		MockMultipartFile file = new MockMultipartFile(
				"file", "resume.docx",
				"application/vnd.openxmlformats-officedocument.wordprocessingml.document",
				content);

		String responseBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload")
						.file(file)
						.header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		JsonNode json = objectMapper.readTree(responseBody);

		assertThat(json.get("originalFilename").asText()).isEqualTo("resume.docx");
		assertThat(json.get("contentType").asText())
				.isEqualTo("application/vnd.openxmlformats-officedocument.wordprocessingml.document");
		assertThat(json.get("fileSizeBytes").asLong()).isEqualTo(content.length);
		assertThat(json.get("processingStatus").asText()).isEqualTo("COMPLETED");
		assertThat(json.has("extractedText")).isFalse();

		Optional<Resume> saved = resumeRepository.findById(json.get("id").asText());
		assertThat(saved).isPresent();
		assertThat(saved.get().getProcessingStatus()).isEqualTo(ProcessingStatus.COMPLETED);
		assertThat(saved.get().getExtractedText()).isNotBlank();
	}

	@Test
	void uploadWithCorruptPdfBytesResultsInFailedExtractionStatus() throws Exception {
		byte[] corruptContent = "this is not a real pdf file".getBytes();
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf", corruptContent);

		String responseBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		JsonNode json = objectMapper.readTree(responseBody);

		assertThat(json.get("processingStatus").asText()).isEqualTo("FAILED");
		assertThat(json.has("extractedText")).isFalse();

		Optional<Resume> saved = resumeRepository.findById(json.get("id").asText());
		assertThat(saved).isPresent();
		assertThat(saved.get().getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
		assertThat(saved.get().getExtractedText()).isNull();
	}

	@Test
	void uploadWithCorruptDocxBytesResultsInFailedExtractionStatus() throws Exception {
		byte[] corruptContent = "this is not a real docx file".getBytes();
		MockMultipartFile file = new MockMultipartFile(
				"file", "resume.docx",
				"application/vnd.openxmlformats-officedocument.wordprocessingml.document",
				corruptContent);

		String responseBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString();

		JsonNode json = objectMapper.readTree(responseBody);

		assertThat(json.get("processingStatus").asText()).isEqualTo("FAILED");
		assertThat(json.has("extractedText")).isFalse();

		Optional<Resume> saved = resumeRepository.findById(json.get("id").asText());
		assertThat(saved).isPresent();
		assertThat(saved.get().getProcessingStatus()).isEqualTo(ProcessingStatus.FAILED);
		assertThat(saved.get().getExtractedText()).isNull();
	}

	@Test
	void rejectsEmptyFile() throws Exception {
		long countBefore = resumeRepository.count();

		MockMultipartFile file = new MockMultipartFile("file", "empty.pdf", "application/pdf", new byte[0]);

		mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isBadRequest());

		assertThat(resumeRepository.count()).isEqualTo(countBefore);
	}

	@Test
	void rejectsUnsupportedContentType() throws Exception {
		long countBefore = resumeRepository.count();

		MockMultipartFile file = new MockMultipartFile("file", "resume.txt", "text/plain", "plain text".getBytes());

		mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isBadRequest());

		assertThat(resumeRepository.count()).isEqualTo(countBefore);
	}

	@Test
	void rejectsAFilenameLongerThanTheOriginalFilenameColumn() throws Exception {
		// resumes.original_filename is VARCHAR(255); a 256-character name used to
		// reach the INSERT and fail there as an unhandled 500.
		long countBefore = resumeRepository.count();
		String filename = "a".repeat(252) + ".pdf";

		MockMultipartFile file = new MockMultipartFile("file", filename, "application/pdf", "pdf content".getBytes());

		mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isBadRequest())
				.andExpect(MockMvcResultMatchers.jsonPath("$.error").value("Uploaded filename is too long"));

		assertThat(resumeRepository.count()).isEqualTo(countBefore);
	}

	@Test
	void acceptsA255CharacterFilenameCountingCharactersTheWayMySqlDoes() throws Exception {
		// 255 characters but 455 UTF-16 units: each emoji is one character to MySQL's
		// utf8mb4 VARCHAR(255), so the name must be accepted - and must really fit.
		String filename = "\uD83D\uDE80".repeat(200) + "a".repeat(51) + ".pdf";
		assertThat(filename.codePointCount(0, filename.length())).isEqualTo(255);

		MockMultipartFile file = new MockMultipartFile("file", filename, "application/pdf", "pdf content".getBytes());

		String responseBody = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andExpect(MockMvcResultMatchers.status().isCreated())
				.andReturn().getResponse().getContentAsString(StandardCharsets.UTF_8);
		String id = objectMapper.readTree(responseBody).get("id").asText();

		// Force the INSERT/UPDATE to MySQL now (this test is @Transactional) and
		// read the row back from the database rather than the persistence context.
		resumeRepository.flush();
		entityManager.clear();
		assertThat(resumeRepository.findById(id)).get()
				.extracting(Resume::getOriginalFilename)
				.isEqualTo(filename);
	}

	@Test
	void rejectsOrSanitizesUnsafeFilename() throws Exception {
		long countBefore = resumeRepository.count();

		MockMultipartFile file = new MockMultipartFile(
				"file", "../../resume.pdf", "application/pdf", "pdf content".getBytes());

		MvcResult result = mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file).header("Authorization", authHeader))
				.andReturn();

		int status = result.getResponse().getStatus();
		assertThat(status).isIn(201, 400);

		if (status == 201) {
			JsonNode json = objectMapper.readTree(result.getResponse().getContentAsString());
			assertThat(json.get("originalFilename").asText()).doesNotContain("..");

			Optional<Resume> saved = resumeRepository.findById(json.get("id").asText());
			assertThat(saved).isPresent();
			assertThat(saved.get().getOriginalFilename()).doesNotContain("..");
		} else {
			assertThat(resumeRepository.count()).isEqualTo(countBefore);
		}
	}

}
