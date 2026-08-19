package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentApproveCommand
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReprocessResult
import kr.co.mate.mate_api.application.port.input.bid.baseamount.BidNoticeAValueComponentReviewResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessClaim
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReprocessPayload
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeAValueComponentReviewPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeAValueComponentReprocessFinalizeCommand
import kr.co.mate.mate_api.application.service.bid.baseamount.parser.NaraBidNoticeBaseAmountPayloadParser
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeAValueComponentReprocessStatus
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountSourceOperation
import kr.co.mate.mate_api.domain.bid.entity.enums.BidType
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.BeforeEach
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.springframework.dao.TransientDataAccessResourceException
import tools.jackson.databind.json.JsonMapper
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneId

class BidNoticeAValueComponentReprocessServiceTest {
    private val jsonMapper = JsonMapper.builder().build()
    private val clock = Clock.fixed(Instant.parse("2026-07-25T01:30:00Z"), ZoneId.of("Asia/Seoul"))
    private lateinit var port: RecordingReviewPort
    private lateinit var service: BidNoticeAValueComponentReprocessService

    @BeforeEach
    fun setUp() {
        port = RecordingReviewPort()
        service =
            BidNoticeAValueComponentReprocessService(
                reviewPort = port,
                finalizer = BidNoticeAValueComponentReprocessFinalizer(port),
                parser = NaraBidNoticeBaseAmountPayloadParser(clock),
                clock = clock,
            )
    }

    @DisplayName("재처리 대상이 없으면 저장소를 더 조회하지 않고 false를 반환한다")
    @Test
    fun processNext_noClaim_returnsFalse() {
        port.claim = null

        assertThat(service.processNext()).isFalse()
        assertThat(port.findPayloadBatchCalls).isZero()
    }

    @DisplayName("승인 정의는 저장된 A 원문을 다시 해석해 component 결과로 확정한다")
    @Test
    fun processNext_validPayload_finalizesComponentResult() {
        port.payloads = listOf(validPayload(101L, amount = 7_000L))

        assertThat(service.processNext()).isTrue()

        val command = requireNotNull(port.finalizeCommand)
        assertThat(command.claim).isEqualTo(port.claim)
        assertThat(command.payloads).hasSize(1)
        assertThat(command.hasMore).isFalse()
        assertThat(command.finalizedAt).isEqualTo(CURRENT_AT)
        assertThat(command.items).hasSize(1)
        val item = command.items.single()
        assertThat(item.sourcePayloadId).isEqualTo(101L)
        assertThat(item.amount).isEqualTo(7_000L)
        assertThat(item.included).isTrue()
        assertThat(item.errorCode).isNull()
    }

    @DisplayName("101건을 읽으면 한 batch에는 100건만 넣고 다음 cursor가 있음을 표시한다")
    @Test
    fun processNext_moreThanBatchSize_limitsBatchAndMarksHasMore() {
        port.payloads = (1L..101L).map { validPayload(it, amount = it) }

        assertThat(service.processNext()).isTrue()

        val command = requireNotNull(port.finalizeCommand)
        assertThat(command.payloads).hasSize(100)
        assertThat(command.items).hasSize(100)
        assertThat(command.hasMore).isTrue()
    }

    @DisplayName("저장된 원문의 envelope가 깨졌으면 영구 실패로 기록한다")
    @Test
    fun processNext_invalidStoredEnvelope_recordsPermanentFailure() {
        port.payloads =
            listOf(
                BidNoticeAValueComponentReprocessPayload(
                    sourcePayloadId = 101L,
                    sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
                    businessType = BidType.CONSTRUCTION,
                    fetchedAt = CURRENT_AT.minusMinutes(1),
                    payloadJson = jsonMapper.readTree("{}"),
                ),
            )

        assertThat(service.processNext()).isTrue()

        assertThat(port.permanentFailure?.errorCode).isEqualTo("INVALID_STORED_PAYLOAD_ENVELOPE")
        assertThat(port.finalizeCommand).isNull()
    }

    @DisplayName("DB 일시 오류는 연속 실패 횟수와 안전한 코드로 재시도 실패를 기록한다")
    @Test
    fun processNext_transientDatabaseFailure_recordsTransientFailure() {
        port.findPayloadException = TransientDataAccessResourceException("temporary")

        assertThat(service.processNext()).isTrue()

        assertThat(port.transientFailure?.previousFailureCount).isEqualTo(requireNotNull(port.claim).consecutiveFailureCount)
        assertThat(port.transientFailure?.errorCode).isEqualTo("DATABASE_TEMPORARILY_UNAVAILABLE")
    }

    @DisplayName("batch cursor 확정 실패는 불변식 영구 실패로 기록한다")
    @Test
    fun processNext_finalizeCursorChanged_recordsInvariantFailure() {
        port.payloads = listOf(validPayload(101L, amount = 7_000L))
        port.finalizeResult = false

        assertThat(service.processNext()).isTrue()

        assertThat(port.permanentFailure?.errorCode).isEqualTo("REPROCESS_INVARIANT_VIOLATION")
    }

    @DisplayName("수동 retry는 요청 ID와 현재 시각을 finalizer에 전달한다")
    @Test
    fun retry_failedRequest_returnsPortResult() {
        val result = service.retry(REQUEST_ID)

        assertThat(result).isSameAs(port.retryResult)
        assertThat(port.retriedRequestId).isEqualTo(REQUEST_ID)
        assertThat(port.retriedAt).isEqualTo(CURRENT_AT)
    }

    private fun validPayload(
        sourcePayloadId: Long,
        amount: Long,
    ): BidNoticeAValueComponentReprocessPayload =
        BidNoticeAValueComponentReprocessPayload(
            sourcePayloadId = sourcePayloadId,
            sourceOperation = BidNoticeBaseAmountSourceOperation.A_VALUE,
            businessType = BidType.CONSTRUCTION,
            fetchedAt = CURRENT_AT.minusMinutes(1),
            payloadJson =
                jsonMapper.readTree(
                    """
                    {
                      "response": {
                        "header": {"resultCode": "00"},
                        "body": {
                          "items": {
                            "item": {
                              "bidNtceNo": "R26BK000001",
                              "bidNtceOrd": "000",
                              "newCost": "$amount"
                            }
                          }
                        }
                      }
                    }
                    """.trimIndent(),
                ),
        )

    private inner class RecordingReviewPort : BidNoticeAValueComponentReviewPort {
        var claim: BidNoticeAValueComponentReprocessClaim? =
            BidNoticeAValueComponentReprocessClaim(
                requestId = REQUEST_ID,
                definitionId = 41L,
                sourceAmountField = "newCost",
                inclusionMode = "ALWAYS_WHEN_A_APPLIES",
                sourceFlagField = null,
                effectiveFrom = null,
                effectiveTo = null,
                reprocessFromAt = CURRENT_AT.minusDays(30),
                lastSourcePayloadId = null,
                consecutiveFailureCount = 2,
            )
        var payloads: List<BidNoticeAValueComponentReprocessPayload> = emptyList()
        var findPayloadException: RuntimeException? = null
        var findPayloadBatchCalls = 0
        var finalizeResult = true
        var finalizeCommand: BidNoticeAValueComponentReprocessFinalizeCommand? = null
        var transientFailure: TransientFailure? = null
        var permanentFailure: PermanentFailure? = null
        var retriedRequestId: Long? = null
        var retriedAt: OffsetDateTime? = null
        val retryResult =
            BidNoticeAValueComponentReprocessResult(
                requestId = REQUEST_ID,
                status = BidNoticeAValueComponentReprocessStatus.PENDING,
                lastSourcePayloadId = null,
                processedPayloadCount = 0,
                succeededItemCount = 0,
                failedItemCount = 0,
                duplicate = false,
            )

        override fun claimNextBatch(currentAt: OffsetDateTime): BidNoticeAValueComponentReprocessClaim? = claim

        override fun findPayloadBatch(
            claim: BidNoticeAValueComponentReprocessClaim,
            limit: Int,
        ): List<BidNoticeAValueComponentReprocessPayload> {
            findPayloadBatchCalls += 1
            findPayloadException?.let { throw it }
            assertThat(limit).isEqualTo(101)
            return payloads
        }

        override fun finalizeBatch(command: BidNoticeAValueComponentReprocessFinalizeCommand): Boolean {
            finalizeCommand = command
            return finalizeResult
        }

        override fun recordTransientFailure(
            requestId: Long,
            previousFailureCount: Int,
            failedAt: OffsetDateTime,
            errorCode: String,
            errorMessage: String,
        ) {
            transientFailure = TransientFailure(requestId, previousFailureCount, failedAt, errorCode, errorMessage)
        }

        override fun recordPermanentFailure(
            requestId: Long,
            failedAt: OffsetDateTime,
            errorCode: String,
            errorMessage: String,
        ) {
            permanentFailure = PermanentFailure(requestId, failedAt, errorCode, errorMessage)
        }

        override fun retry(
            requestId: Long,
            retriedAt: OffsetDateTime,
        ): BidNoticeAValueComponentReprocessResult {
            retriedRequestId = requestId
            this.retriedAt = retriedAt
            return retryResult
        }

        override fun findReviewTargets(limit: Int): List<BidNoticeAValueComponentReviewResult> = unsupported()

        override fun approve(
            command: BidNoticeAValueComponentApproveCommand,
            approvedAt: OffsetDateTime,
        ): BidNoticeAValueComponentReviewResult = unsupported()

        override fun reject(
            definitionId: Long,
            rejectedAt: OffsetDateTime,
        ): BidNoticeAValueComponentReviewResult = unsupported()

        private fun <T> unsupported(): T = error("재처리 테스트에서 호출하지 않는 검토 포트 메서드입니다.")
    }

    private data class TransientFailure(
        val requestId: Long,
        val previousFailureCount: Int,
        val failedAt: OffsetDateTime,
        val errorCode: String,
        val errorMessage: String,
    )

    private data class PermanentFailure(
        val requestId: Long,
        val failedAt: OffsetDateTime,
        val errorCode: String,
        val errorMessage: String,
    )

    private companion object {
        private const val REQUEST_ID = 51L
        private val CURRENT_AT = OffsetDateTime.parse("2026-07-25T10:30:00+09:00")
    }
}
