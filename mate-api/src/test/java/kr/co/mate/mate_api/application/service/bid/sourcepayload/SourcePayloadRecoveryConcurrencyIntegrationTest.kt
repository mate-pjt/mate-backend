package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.TestcontainersConfiguration
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadRecoveryUseCase
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadCompleteCommand
import kr.co.mate.mate_api.domain.bid.entity.enums.SourcePayloadStatus
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.beans.factory.annotation.Autowired
import org.springframework.boot.test.context.SpringBootTest
import org.springframework.boot.test.context.TestConfiguration
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc
import org.springframework.context.annotation.Bean
import org.springframework.context.annotation.Import
import org.springframework.context.annotation.Primary
import org.springframework.http.MediaType
import org.springframework.jdbc.core.JdbcTemplate
import org.springframework.test.context.ActiveProfiles
import org.springframework.test.web.servlet.MockMvc
import org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath
import org.springframework.test.web.servlet.result.MockMvcResultMatchers.status
import java.time.Clock
import java.time.OffsetDateTime
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicReference

@SpringBootTest(
    properties = [
        "mate.internal-api.token-required=false",
        "mate.source-payload.async-concurrency=2",
        "mate.source-payload.recovery-batch-size=10",
    ],
)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(TestcontainersConfiguration::class, SourcePayloadRecoveryConcurrencyIntegrationTestConfiguration::class)
class SourcePayloadRecoveryConcurrencyIntegrationTest {
    @Autowired
    private lateinit var mockMvc: MockMvc

    @Autowired
    private lateinit var jdbcTemplate: JdbcTemplate

    @Autowired
    private lateinit var recoveryUseCase: SourcePayloadRecoveryUseCase

    @Autowired
    private lateinit var recordingProcessingUseCase: ConcurrentClaimRecordingProcessingUseCase

    @BeforeEach
    fun setUp() {
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payload_failures RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notice_source_payloads RESTART IDENTITY CASCADE")
        jdbcTemplate.execute("TRUNCATE TABLE bid_notices RESTART IDENTITY CASCADE")
        recordingProcessingUseCase.reset()
    }

    @AfterEach
    fun tearDown() {
        recordingProcessingUseCase.release()
    }

    @Test
    @DisplayName("event와 recovery가 같은 payload를 동시에 제출해도 DB claim은 한 번만 성공한다")
    fun recover_samePayloadSubmittedByEventAndRecovery_onlyOneClaimSucceeds() {
        val requestKey = "request-key-${System.nanoTime()}"

        mockMvc
            .perform(
                post("/internal/v1/nara/source-payloads")
                    .contentType(MediaType.APPLICATION_JSON)
                    .content(validRequestJson(requestKey)),
            ).andExpect(status().isCreated)
            .andExpect(jsonPath("$.data.duplicate").value(false))
            .andExpect(jsonPath("$.data.status").value(SourcePayloadStatus.RECEIVED.name))

        assertThat(recordingProcessingUseCase.awaitInvocations(1)).isTrue()

        val recoveryResult = recoveryUseCase.recover()

        assertThat(recoveryResult.candidateCount).isEqualTo(1)
        assertThat(recoveryResult.submittedCount).isEqualTo(1)
        assertThat(recoveryResult.submissionFailedCount).isZero()
        assertThat(recordingProcessingUseCase.awaitInvocations(2)).isTrue()
        recordingProcessingUseCase.release()
        assertThat(recordingProcessingUseCase.awaitFinished()).isTrue()

        val row = findSourcePayload(requestKey)
        assertThat(recordingProcessingUseCase.invocationCount.get()).isEqualTo(2)
        assertThat(recordingProcessingUseCase.successfulClaimCount.get()).isEqualTo(1)
        assertThat(recordingProcessingUseCase.skippedClaimCount.get()).isEqualTo(1)
        assertThat(recordingProcessingUseCase.sourcePayloadIds.get()).containsOnly(findSourcePayloadId(requestKey))
        assertThat(row["status"]).isEqualTo(SourcePayloadStatus.PROCESSED.name)
        assertThat(row["processing_attempt_count"]).isEqualTo(1)
        assertThat(row["processed_at"]).isNotNull()
        assertThat(row["processing_token"]).isNull()
        assertThat(row["processing_started_at"]).isNull()
        assertThat(row["next_retry_at"]).isNull()
    }

    private fun findSourcePayloadId(requestKey: String): Long = findSourcePayload(requestKey)["id"] as Long

    private fun findSourcePayload(requestKey: String): Map<String, Any?> =
        jdbcTemplate.queryForMap(
            "SELECT * FROM bid_notice_source_payloads WHERE request_key = ?",
            requestKey,
        )

    private fun validRequestJson(requestKey: String): String =
        """
        {
          "source": "NARA",
          "operation": "GET_BID_PBLANC_LIST_INFO_CNSTWK",
          "collectionMode": "INCREMENTAL",
          "requestKey": "$requestKey",
          "requestParams": {"pageNo": 1, "numOfRows": 100},
          "payloadJson": {"response":{"header":{"resultCode":"00","resultMsg":"NORMAL SERVICE."},"body":{"items":{"item":[]}}}},
          "fetchedAt": "2026-06-18T03:00:00+09:00"
        }
        """.trimIndent()
}

@TestConfiguration(proxyBeanMethods = false)
class SourcePayloadRecoveryConcurrencyIntegrationTestConfiguration {
    @Bean
    @Primary
    fun concurrentClaimRecordingProcessingUseCase(
        claimService: SourcePayloadClaimService,
        sourcePayloadProcessingPort: SourcePayloadProcessingPort,
        clock: Clock,
    ): ConcurrentClaimRecordingProcessingUseCase =
        ConcurrentClaimRecordingProcessingUseCase(
            claimService = claimService,
            sourcePayloadProcessingPort = sourcePayloadProcessingPort,
            clock = clock,
        )
}

class ConcurrentClaimRecordingProcessingUseCase(
    private val claimService: SourcePayloadClaimService,
    private val sourcePayloadProcessingPort: SourcePayloadProcessingPort,
    private val clock: Clock,
) : SourcePayloadProcessingUseCase {
    private val firstInvocationStarted = AtomicReference(CountDownLatch(1))
    private val bothInvocationsStarted = AtomicReference(CountDownLatch(2))
    private val releaseClaims = AtomicReference(CountDownLatch(1))
    private val finished = AtomicReference(CountDownLatch(2))
    val invocationCount = AtomicInteger(0)
    val successfulClaimCount = AtomicInteger(0)
    val skippedClaimCount = AtomicInteger(0)
    val sourcePayloadIds = AtomicReference<List<Long>>(emptyList())

    override fun process(sourcePayloadId: Long): SourcePayloadProcessResult {
        invocationCount.incrementAndGet()
        sourcePayloadIds.updateAndGet { it + sourcePayloadId }
        firstInvocationStarted.get().countDown()
        bothInvocationsStarted.get().countDown()
        releaseClaims.get().await(2, TimeUnit.SECONDS)

        val claim = claimService.claim(sourcePayloadId)
        val result =
            if (claim == null) {
                skippedClaimCount.incrementAndGet()
                SourcePayloadProcessResult.skipped(sourcePayloadId)
            } else {
                successfulClaimCount.incrementAndGet()
                sourcePayloadProcessingPort.complete(
                    SourcePayloadCompleteCommand(
                        sourcePayloadId = claim.id,
                        processingToken = claim.processingToken,
                        status = SourcePayloadStatus.PROCESSED,
                        succeededItemCount = 0,
                        failedItemCount = 0,
                        completedAt = OffsetDateTime.now(clock),
                    ),
                )
                SourcePayloadProcessResult(
                    sourcePayloadId = sourcePayloadId,
                    processed = true,
                    status = SourcePayloadStatus.PROCESSED,
                    succeededItemCount = 0,
                    failedItemCount = 0,
                )
            }

        finished.get().countDown()
        return result
    }

    fun reset() {
        invocationCount.set(0)
        successfulClaimCount.set(0)
        skippedClaimCount.set(0)
        sourcePayloadIds.set(emptyList())
        firstInvocationStarted.set(CountDownLatch(1))
        bothInvocationsStarted.set(CountDownLatch(2))
        releaseClaims.set(CountDownLatch(1))
        finished.set(CountDownLatch(2))
    }

    fun awaitInvocations(count: Int): Boolean =
        if (count == 1) {
            firstInvocationStarted.get().await(2, TimeUnit.SECONDS)
        } else {
            bothInvocationsStarted.get().await(2, TimeUnit.SECONDS)
        }

    fun release() {
        releaseClaims.get().countDown()
    }

    fun awaitFinished(): Boolean = finished.get().await(2, TimeUnit.SECONDS)
}
