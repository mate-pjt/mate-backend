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
import java.time.OffsetDateTime
import java.util.UUID
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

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
        val workerWaitExpired = AtomicBoolean(false)
        val httpExecutor = Executors.newSingleThreadExecutor()

        try {
            doAnswer { invocation ->
                workerStarted.countDown()
                // 입력된 작업은 명시적 해제 뒤에만 실제로 준비한다. 시간 만료는 정상 해제가 아니다.
                // 만료를 별도로 남겨 제품 코드가 오류를 처리하고 HTTP를 반환해도 성공으로 오인하지 않는다.
                if (!releaseWorker.await(30, TimeUnit.SECONDS)) {
                    workerWaitExpired.set(true)
                    error("테스트가 명시적으로 해제하기 전에 처리 작업의 대기 상한이 끝났습니다.")
                }
                invocation.callRealMethod()
            }.`when`(jobHandler).prepare(anyClaim())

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

            // 처리 작업을 풀지 않은 상태에서 HTTP 결과부터 받아 요청 예외와 응답 검증 실패를 전파한다.
            // 각 상한은 무한 대기를 막는 안전장치이며 응답 성능 기준이 아니다.
            response.get(10, TimeUnit.SECONDS)
            assertThat(workerStarted.await(10, TimeUnit.SECONDS))
                .describedAs("HTTP 접수 후 처리 작업이 원문 준비에 진입해야 합니다")
                .isTrue()
            assertThat(workerWaitExpired.get())
                .describedAs("HTTP 반환 전에 처리 작업이 대기 만료로 빠져나오면 안 됩니다")
                .isFalse()
            assertThat(findJobStatus(requestKey)).isEqualTo(NaraSourcePayloadJobStatus.PROCESSING.name)
            assertThat(findLinkedPayloadCount(requestKey)).isOne()

            // 접수 응답과 처리 중 상태, 원문 연결을 모두 확인한 뒤 실제 처리를 허용한다.
            releaseWorker.countDown()
            assertThat(awaitJobStatus(requestKey, NaraSourcePayloadJobStatus.PROCESSED.name))
                .describedAs(
                    "면허제한 테스트 요청 %s: 명시적 해제 후 안전 상한 안에 PROCESSED에 도달해야 합니다",
                    requestKey,
                ).isTrue()
            assertThat(workerWaitExpired.get())
                .describedAs("명시적 해제 직전의 대기 만료도 최종 성공으로 가려지면 안 됩니다")
                .isFalse()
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

    /**
     * 요청 키의 저장 상태가 기대 상태가 될 때까지 확인한다.
     * true는 상태 도달, false는 안전 상한 내 미도달이며 DB 조회 오류는 그대로 전파한다.
     * 시스템 시계 보정에 영향을 받지 않도록 경과 시간으로 대기 상한을 정한다.
     */
    private fun awaitJobStatus(
        requestKey: String,
        expectedStatus: String,
    ): Boolean {
        val deadline = System.nanoTime() + Duration.ofSeconds(3).toNanos()
        while (System.nanoTime() < deadline) {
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
