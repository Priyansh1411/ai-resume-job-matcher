package com.resumematcher.backend.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.reset;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;

import com.resumematcher.backend.extraction.ExtractionLimits;
import com.resumematcher.backend.extraction.ResumeTextExtractionService;
import com.resumematcher.backend.testsupport.AbstractMySqlIntegrationTest;
import com.resumematcher.backend.testsupport.SyntheticDocuments;
import com.resumematcher.backend.testsupport.TestAuthSupport;
import io.micrometer.core.instrument.Counter;
import io.micrometer.core.instrument.MeterRegistry;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders;

/**
 * The parsing gate seen through the upload endpoint: one parse at a time,
 * half a second to wait for it, one second to parse. Parses are slowed or
 * held through a spy, so the timings are the test's, not a document's.
 */
// Its own properties, so its own context; closed afterwards rather than cached.
@DirtiesContext
@SpringBootTest
@AutoConfigureMockMvc
@TestPropertySource(properties = {
		"upload.parsing.max-concurrent=1",
		"upload.parsing.queue-timeout=PT0.5S",
		"upload.parsing.timeout=PT1S"
})
class UploadParsingLimitsIntegrationTest extends AbstractMySqlIntegrationTest {

	@Autowired
	private MockMvc mockMvc;

	@Autowired
	private JdbcTemplate jdbcTemplate;

	@Autowired
	private MeterRegistry meterRegistry;

	@MockitoSpyBean
	private ResumeTextExtractionService resumeTextExtractionService;

	private final ExecutorService requests = Executors.newFixedThreadPool(8);
	private final CountDownLatch release = new CountDownLatch(1);
	private String auth;

	@BeforeEach
	void register() throws Exception {
		auth = TestAuthSupport.registerAndGetAuthorizationHeader(mockMvc);
	}

	@AfterEach
	void cleanUp() {
		release.countDown();
		reset(resumeTextExtractionService);
		requests.shutdownNow();
	}

	private MockHttpServletResponse upload() throws Exception {
		MockMultipartFile file = new MockMultipartFile("file", "resume.pdf", "application/pdf",
				SyntheticDocuments.createSamplePdf("Jane Doe\nSkilled in Java, Docker and MySQL."));
		return mockMvc.perform(MockMvcRequestBuilders.multipart("/api/resumes/upload").file(file)
						.header("Authorization", auth))
				.andReturn().getResponse();
	}

	private int resumeCount() {
		Integer count = jdbcTemplate.queryForObject("SELECT COUNT(*) FROM resumes", Integer.class);
		return count == null ? 0 : count;
	}

	private double rejected(String reason) {
		Counter counter = meterRegistry.find("resume.upload.rejected").tag("reason", reason).counter();
		return counter == null ? 0 : counter.count();
	}

	private void holdParsesUntilReleased(CountDownLatch started, boolean ignoreInterrupts) {
		doAnswer(invocation -> {
			started.countDown();
			while (true) {
				try {
					if (release.await(30, TimeUnit.SECONDS)) {
						break;
					}
				} catch (InterruptedException e) {
					if (!ignoreInterrupts) {
						throw e;
					}
				}
			}
			return invocation.callRealMethod();
		}).when(resumeTextExtractionService).extractText(any(), any(), any());
	}

	@Test
	void anUploadThatFindsTheParserBusyGets503WithRetryAfterAndStoresNothing() throws Exception {
		// The first upload's parse holds the only permit until released, past
		// its own deadline if need be, so the second one certainly finds it held.
		CountDownLatch started = new CountDownLatch(1);
		holdParsesUntilReleased(started, true);
		int before = resumeCount();
		double busyBefore = rejected("busy");

		Future<MockHttpServletResponse> first = requests.submit(this::upload);
		assertThat(started.await(10, TimeUnit.SECONDS)).isTrue();

		MockHttpServletResponse busy = upload();

		assertThat(busy.getStatus()).isEqualTo(503);
		assertThat(busy.getHeader("Retry-After")).isEqualTo("1");
		assertThat(busy.getContentAsString(StandardCharsets.UTF_8))
				.isEqualTo("{\"error\":\"The server is busy processing other documents. Please try again in a few seconds.\"}");
		assertThat(rejected("busy")).isEqualTo(busyBefore + 1);
		assertThat(resumeCount()).isEqualTo(before);

		// The first upload gave up at its 1 s deadline (400); once its parse is
		// released, the permit is free again.
		MockHttpServletResponse firstResponse = first.get(30, TimeUnit.SECONDS);
		assertThat(firstResponse.getStatus()).isEqualTo(400);
		release.countDown();
		reset(resumeTextExtractionService);
		assertThat(awaitNonBusyUpload().getStatus()).isEqualTo(201);
		assertThat(resumeCount()).isEqualTo(before + 1);
	}

	@Test
	void aParseThatOverrunsItsDeadlineGets400AndStoresNothing() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		holdParsesUntilReleased(started, false);
		int before = resumeCount();
		double timeoutsBefore = rejected("timeout");

		long start = System.nanoTime();
		MockHttpServletResponse response = upload();
		long elapsedMillis = (System.nanoTime() - start) / 1_000_000;

		assertThat(response.getStatus()).isEqualTo(400);
		assertThat(response.getContentAsString(StandardCharsets.UTF_8))
				.isEqualTo("{\"error\":\"" + ExtractionLimits.TOO_SLOW + "\"}");
		assertThat(elapsedMillis).isBetween(900L, 10_000L);
		assertThat(rejected("timeout")).isEqualTo(timeoutsBefore + 1);
		assertThat(resumeCount()).isEqualTo(before);
	}

	@Test
	void aParseThatIgnoresItsDeadlineKeepsItsPermitSoLaterUploadsGet503UntilItEnds() throws Exception {
		CountDownLatch started = new CountDownLatch(1);
		holdParsesUntilReleased(started, true);
		int before = resumeCount();

		MockHttpServletResponse overrun = upload();
		assertThat(overrun.getStatus()).isEqualTo(400);

		// The parse is still running, holding the only permit.
		reset(resumeTextExtractionService);
		assertThat(upload().getStatus()).isEqualTo(503);
		assertThat(resumeCount()).isEqualTo(before);

		release.countDown();
		// Once it has ended, uploads are parsed again - and its own late result
		// was discarded, not written.
		MockHttpServletResponse after = awaitNonBusyUpload();
		assertThat(after.getStatus()).isEqualTo(201);
		assertThat(resumeCount()).isEqualTo(before + 1);
	}

	@Test
	void concurrentUploadsAreEachStoredOrRefusedAsBusyNeverFailed() throws Exception {
		int before = resumeCount();
		List<Future<MockHttpServletResponse>> responses = new ArrayList<>();
		for (int i = 0; i < 8; i++) {
			responses.add(requests.submit(this::upload));
		}

		int created = 0;
		for (Future<MockHttpServletResponse> response : responses) {
			int status = response.get(60, TimeUnit.SECONDS).getStatus();
			assertThat(status).isIn(201, 503);
			if (status == 201) {
				created++;
			}
		}
		assertThat(created).isPositive();
		assertThat(resumeCount()).isEqualTo(before + created);
	}

	@Test
	void anErrorWhileParsingGetsTheGeneric500AndStoresNothing() throws Exception {
		int before = resumeCount();
		doAnswer(invocation -> {
			throw new StackOverflowError("synthetic: Jane Doe");
		}).when(resumeTextExtractionService).extractText(any(), any(), any());

		MockHttpServletResponse response = upload();

		assertThat(response.getStatus()).isEqualTo(500);
		assertThat(response.getContentAsString(StandardCharsets.UTF_8))
				.isEqualTo("{\"error\":\"An unexpected error occurred. Please try again.\"}");
		assertThat(resumeCount()).isEqualTo(before);
		reset(resumeTextExtractionService);
		assertThat(awaitNonBusyUpload().getStatus()).isEqualTo(201);
	}

	private MockHttpServletResponse awaitNonBusyUpload() throws Exception {
		long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
		MockHttpServletResponse response = upload();
		while (response.getStatus() == 503 && System.nanoTime() < deadline) {
			Thread.sleep(100);
			response = upload();
		}
		return response;
	}

}
