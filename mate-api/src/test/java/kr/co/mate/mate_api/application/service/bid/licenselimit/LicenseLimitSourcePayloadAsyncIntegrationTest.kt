package kr.co.mate.mate_api.application.service.bid.licenselimit

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.licenselimit.job.BidNoticeLicenseLimitSourcePayloadJobHandler
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.ArgumentMatchers.any
import org.mockito.Mockito.doAnswer
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Import
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Duration
import java.time.Instant
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit

@SpringBootTest(
    properties = [
        "mate.internal-api.token-required=false",
        "mate.source-payload.async-concurrency=1",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class)
class LicenseLimitSourcePayloadAsyncIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var jobHandler: BidNoticeLicenseLimitSourcePayloadJobHandler

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_license_limit_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("면허제한 worker가 처리 중이어도 HTTP 응답은 commit 후 먼저 반환된다")
    fun ingest_workerBlocked_returnsCommittedResponseBeforeProcessingCompletes() {
        val requestKey = "license-limit-request-${System.nanoTime()}"
        val workerStarted = CountDownLatch(1)
        val releaseWorker = CountDownLatch(1)
        val httpExecutor = Executors.newSingleThreadExecutor()
        doAnswer { invocation ->
            workerStarted.countDown()
            check(releaseWorker.await(2, TimeUnit.SECONDS)) { "테스트 worker 대기가 시간 내에 해제되지 않았습니다." }
            invocation.callRealMethod()
        }.`when`(jobHandler).prepare(anyClaim())

        try {
            val response =
                httpExecutor.submit {
                    mockMvc
                        .perform(
                            post("/internal/v1/nara/bid-notice-license-limits/source-payloads/ingest")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validRequestJson(requestKey)),
                        ).andExpect(status().isOk)
                        .andExpect(jsonPath("$.data.requestKey").value(requestKey))
                        .andExpect(jsonPath("$.data.status").value(NaraSourcePayloadJobStatus.RECEIVED.name))
                        .andExpect(jsonPath("$.data.receivedItemCount").value(0))
                        .andExpect(jsonPath("$.data.succeededItemCount").value(0))
                        .andExpect(jsonPath("$.data.failedItemCount").value(0))
                        .andExpect(jsonPath("$.data.duplicate").value(false))
                }

            assertThat(workerStarted.await(2, TimeUnit.SECONDS)).isTrue()
            response.get(1, TimeUnit.SECONDS)
            assertThat(findJobStatus(requestKey)).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
            assertThat(findLinkedPayloadCount(requestKey)).isOne()

            releaseWorker.countDown()
            assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PROCESSED.name)).isTrue()
        } finally {
            releaseWorker.countDown()
            httpExecutor.shutdownNow()
            httpExecutor.awaitTermination(2, TimeUnit.SECONDS)
        }
    }

    private fun findJobStatus(requestKey: String): String? =
        jdbcTemplate.queryForObject(
            "SELECT status FROM nara_source_payload_processing_jobs WHERE request_key = ?",
            String::class.java,
            requestKey,
        )

    private fun findLinkedPayloadCount(requestKey: String): Int =
        jdbcTemplate.queryForObject(
            """
            SELECT COUNT(*)
            FROM bid_notice_license_limit_source_payloads payload
            JOIN nara_source_payload_processing_jobs job ON job.id = payload.processing_job_id
            WHERE job.request_key = ?
            """.trimIndent(),
            Int::class.java,
            requestKey,
        ) ?: 0

    private fun awaitJobStatus(
        requestKey: String,
        expectedStatus: String,
    ): Boolean {
        val deadline = Instant.now().plus(Duration.ofSeconds(3))
        while (Instant.now().isBefore(deadline)) {
            if (findJobStatus(requestKey) == expectedStatus) return true
            Thread.sleep(20)
        }
        return false
    }

    private fun anyClaim(): NaraSourcePayloadJobClaimResult =
        any(NaraSourcePayloadJobClaimResult::class.java)
            ?: NaraSourcePayloadJobClaimResult(
                jobId = 0L,
                payloadType = NaraSourcePayloadType.LICENSE_LIMIT,
                requestKey = "matcher-placeholder",
                processingToken = UUID(0L, 0L),
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = OffsetDateTime.parse("2026-07-15T00:00:00Z"),
                itemCount = 0,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )

    private fun validRequestJson(requestKey: String): String =
        """
        {
          "source": "NARA",
          "operation": "getBidPblancListInfoLicenseLimit",
          "requestKey": "$requestKey",
          "bidNtceNo": "20260700001",
          "bidNtceOrd": "00",
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}},
          "fetchedAt": "2026-07-05T10:30:00+09:00"
        }
        """.trimIndent()
}
