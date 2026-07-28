package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.service.bid.baseamount.job.BidNoticeBaseAmountSourcePayloadJobHandler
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
class BidNoticeBaseAmountSourcePayloadAsyncIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @MockitoSpyBean
    private lateinit var jobHandler: BidNoticeBaseAmountSourcePayloadJobHandler

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_base_amount_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_source_payload_processing_jobs RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE nara_collection_runs RESTART IDENTITY CASCADE")
    }

    @Test
    @DisplayName("기초금액 worker가 처리 중이어도 원문과 Job을 commit한 HTTP 응답이 먼저 반환된다")
    fun ingest_workerBlocked_returnsCommittedResponseBeforeProcessingCompletes() {
        val collectionRunId = insertCollectionRun()
        val requestKey = "base-amount-async-${System.nanoTime()}"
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
                            post("/internal/v1/nara/bid-notice-base-amounts/source-payloads")
                                .contentType(MediaType.APPLICATION_JSON)
                                .content(validRequestJson(requestKey, collectionRunId)),
                        ).andExpect(status().isCreated)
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

    private fun insertCollectionRun(): Long {
        val collectionRunId =
            jdbcTemplate.queryForObject(
                """
                INSERT INTO nara_collection_runs (
                    collection_run_key,
                    collection_mode,
                    window_start,
                    window_end,
                    status,
                    started_at
                )
                VALUES (?, 'INCREMENTAL', ?, ?, 'RUNNING', ?)
                RETURNING id
                """.trimIndent(),
                Long::class.java,
                "base-amount-async-run-${UUID.randomUUID()}",
                FETCHED_AT.minusMinutes(10),
                FETCHED_AT,
                FETCHED_AT.minusMinutes(10),
            )!!
        jdbcTemplate.update(
            """
            INSERT INTO nara_collection_run_operations (collection_run_id, operation, status)
            VALUES (?, 'BASE_AMOUNT', 'PENDING')
            """.trimIndent(),
            collectionRunId,
        )
        return collectionRunId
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
            FROM bid_notice_base_amount_source_payloads payload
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
                jobId = 0,
                payloadType = NaraSourcePayloadType.BASE_AMOUNT,
                requestKey = "matcher-placeholder",
                processingToken = UUID(0, 0),
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = 1,
                processingStartedAt = FETCHED_AT,
                itemCount = 0,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )

    private fun validRequestJson(
        requestKey: String,
        collectionRunId: Long,
    ): String =
        """
        {
          "requestKey": "$requestKey",
          "collectionRunId": $collectionRunId,
          "collectionOperation": "BASE_AMOUNT",
          "sourceOperation": "BASE_AMOUNT",
          "requestScope": "WINDOW",
          "pageNo": 1,
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "fetchedAt": "$FETCHED_AT",
          "payload": {
            "response": {
              "header": {"resultCode": "00"},
              "body": {"items": {"item": []}}
            }
          }
        }
        """.trimIndent()

    private companion object {
        private val FETCHED_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}
