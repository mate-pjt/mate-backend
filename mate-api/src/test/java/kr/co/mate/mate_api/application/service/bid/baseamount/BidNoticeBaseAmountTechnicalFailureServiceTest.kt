package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountCollectionRecoveryPort
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountFailureEventInsertCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResetCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateResumeCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.command.BidNoticeBaseAmountTechnicalStateUpdateCommand
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountCollectionFailureEventResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResult
import kr.co.mate.mate_api.application.port.out.bid.baseamount.result.BidNoticeBaseAmountTechnicalStateResumeLockResult
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionFailureSource
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountCollectionTargetType
import kr.co.mate.mate_api.domain.bid.entity.enums.BidNoticeBaseAmountTechnicalStatus
import kr.co.mate.mate_api.global.exception.GlobalErrorCode
import kr.co.mate.mate_api.global.exception.MateException
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset

class BidNoticeBaseAmountTechnicalFailureServiceTest {
    private val port = InMemoryRecoveryPort()
    private val clock = Clock.fixed(Instant.parse("2026-07-29T06:00:00Z"), ZoneOffset.UTC)
    private val service = BidNoticeBaseAmountTechnicalFailureService(port, clock)

    @DisplayName("연속 기술 실패는 10분, 30분, 2시간 backoff 후 네 번째에 NEEDS_REVIEW로 전환한다")
    @Test
    fun recordFailure_consecutiveFailures_applyEveryBackoffBoundary() {
        val results = (1..4).map { service.recordFailure(command(requestKey = "failure-$it")) }

        assertThat(results.map { it.consecutiveFailureCount }).containsExactly(1, 2, 3, 4)
        assertThat(results.map { it.technicalRetryAt })
            .containsExactly(
                NOW.plusMinutes(10),
                NOW.plusMinutes(30),
                NOW.plusHours(2),
                null,
            )
        assertThat(results.take(3).map { it.technicalStatus })
            .containsOnly(BidNoticeBaseAmountTechnicalStatus.ACTIVE)
        assertThat(results.last().technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW)
        assertThat(results.last().needsReviewAt).isEqualTo(NOW)
    }

    @DisplayName("NEEDS_REVIEW 이후 들어온 별도 실패도 상태를 유지하고 최초 검토 필요 시각을 보존한다")
    @Test
    fun recordFailure_afterNeedsReview_preservesNeedsReviewLifecycle() {
        (1..4).forEach { service.recordFailure(command(requestKey = "failure-$it")) }

        val result = service.recordFailure(command(requestKey = "failure-5"))

        assertThat(result.technicalStatus).isEqualTo(BidNoticeBaseAmountTechnicalStatus.NEEDS_REVIEW)
        assertThat(result.consecutiveFailureCount).isEqualTo(5)
        assertThat(result.technicalRetryAt).isNull()
        assertThat(result.needsReviewAt).isEqualTo(NOW)
    }

    @DisplayName("같은 requestKey를 다른 실패 발생 위치에서 다시 보고해도 최초 이력과 실패 횟수를 보존한다")
    @Test
    fun recordFailure_sameRequestKeyFromDifferentSource_returnsDuplicateWithoutIncrement() {
        val first = service.recordFailure(command())

        val duplicate =
            service.recordFailure(
                command(
                    failureSource = BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
                    processingJobId = 91L,
                ),
            )

        assertThat(first.duplicate).isFalse()
        assertThat(duplicate.duplicate).isTrue()
        assertThat(duplicate.consecutiveFailureCount).isOne()
        assertThat(port.events.single().failureSource)
            .isEqualTo(BidNoticeBaseAmountCollectionFailureSource.NARA_CALL)
        assertThat(port.events.single().processingJobId).isNull()
        assertThat(port.updateCommands).hasSize(1)
    }

    @DisplayName("같은 requestKey가 다른 Run, 공고 또는 대상에 사용되면 C006으로 거부한다")
    @Test
    fun recordFailure_duplicateKeyWithDifferentIdentity_rejectsEveryMismatch() {
        service.recordFailure(command())
        val mismatches =
            listOf(
                command(collectionRunId = COLLECTION_RUN_ID + 1),
                command(bidNoticeId = BID_NOTICE_ID + 1),
                command(targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE),
            )

        mismatches.forEach { mismatch ->
            val exception = assertThrows<MateException> { service.recordFailure(mismatch) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        assertThat(port.updateCommands).hasSize(1)
    }

    @DisplayName("BASE_AMOUNT와 A_VALUE 기술 실패 횟수는 같은 공고에서도 독립적으로 증가한다")
    @Test
    fun recordFailure_differentTargetTypes_keepIndependentStates() {
        service.recordFailure(command(requestKey = "base-1"))
        service.recordFailure(command(requestKey = "base-2"))

        val aValue =
            service.recordFailure(
                command(
                    requestKey = "a-value-1",
                    targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                ),
            )

        assertThat(port.state(BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT).consecutiveFailureCount).isEqualTo(2)
        assertThat(aValue.consecutiveFailureCount).isOne()
    }

    @DisplayName("failureSource와 processingJobId 조합 불변식 위반은 C006이며 이력을 저장하지 않는다")
    @Test
    fun recordFailure_invalidFailureSourceJobCombination_rejectsBeforeWrite() {
        val invalidCommands =
            listOf(
                command(processingJobId = 91L),
                command(
                    failureSource = BidNoticeBaseAmountCollectionFailureSource.SOURCE_PAYLOAD_JOB,
                    processingJobId = null,
                ),
            )

        invalidCommands.forEach { invalid ->
            val exception = assertThrows<MateException> { service.recordFailure(invalid) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INTERNAL_SERVER_ERROR)
        }
        assertThat(port.events).isEmpty()
    }

    @DisplayName("빈 값과 최대 길이 초과 입력은 C001이며 이력을 저장하지 않는다")
    @Test
    fun recordFailure_invalidTextBoundaries_rejectWithInvalidInput() {
        val invalidCommands =
            listOf(
                command(requestKey = " "),
                command(requestKey = "r".repeat(251)),
                command(errorCode = ""),
                command(errorCode = "e".repeat(101)),
                command(errorMessage = "\t"),
                command(errorMessage = "m".repeat(1001)),
            )

        invalidCommands.forEach { invalid ->
            val exception = assertThrows<MateException> { service.recordFailure(invalid) }

            assertThat(exception.errorCode).isEqualTo(GlobalErrorCode.INVALID_INPUT_VALUE)
        }
        assertThat(port.events).isEmpty()
    }

    @DisplayName("정상 결과 초기화는 대상과 Backend 현재 시각만 전달한다")
    @Test
    fun reset_successfulObservation_resetsOnlyRequestedTargetAtBackendTime() {
        service.reset(BID_NOTICE_ID, BidNoticeBaseAmountCollectionTargetType.A_VALUE)

        assertThat(port.resetCommands)
            .containsExactly(
                BidNoticeBaseAmountTechnicalStateResetCommand(
                    bidNoticeId = BID_NOTICE_ID,
                    targetType = BidNoticeBaseAmountCollectionTargetType.A_VALUE,
                    resetAt = NOW,
                ),
            )
    }

    private fun command(
        requestKey: String = REQUEST_KEY,
        collectionRunId: Long = COLLECTION_RUN_ID,
        bidNoticeId: Long = BID_NOTICE_ID,
        targetType: BidNoticeBaseAmountCollectionTargetType = BidNoticeBaseAmountCollectionTargetType.BASE_AMOUNT,
        failureSource: BidNoticeBaseAmountCollectionFailureSource = BidNoticeBaseAmountCollectionFailureSource.NARA_CALL,
        processingJobId: Long? = null,
        errorCode: String = "NARA_TIMEOUT",
        errorMessage: String = "나라장터 호출 시간이 초과됐습니다.",
    ) = BidNoticeBaseAmountTechnicalFailureCommand(
        requestKey = requestKey,
        collectionRunId = collectionRunId,
        bidNoticeId = bidNoticeId,
        targetType = targetType,
        failureSource = failureSource,
        processingJobId = processingJobId,
        errorCode = errorCode,
        errorMessage = errorMessage,
    )

    private class InMemoryRecoveryPort : BidNoticeBaseAmountCollectionRecoveryPort {
        val events = mutableListOf<BidNoticeBaseAmountFailureEventInsertCommand>()
        val updateCommands = mutableListOf<BidNoticeBaseAmountTechnicalStateUpdateCommand>()
        val resetCommands = mutableListOf<BidNoticeBaseAmountTechnicalStateResetCommand>()
        private val states = mutableMapOf<BidNoticeBaseAmountCollectionTargetType, BidNoticeBaseAmountTechnicalStateResult>()

        override fun existsAutomaticFailureContext(
            collectionRunId: Long,
            bidNoticeId: Long,
        ): Boolean = true

        override fun insertFailureEventIfAbsent(
            command: BidNoticeBaseAmountFailureEventInsertCommand,
        ): BidNoticeBaseAmountCollectionFailureEventResult {
            val existing = events.firstOrNull { it.requestKey == command.requestKey }
            val saved = existing ?: command.also(events::add)
            return BidNoticeBaseAmountCollectionFailureEventResult(
                id = (events.indexOf(saved) + 1).toLong(),
                requestKey = saved.requestKey,
                collectionRunId = saved.collectionRunId,
                bidNoticeId = saved.bidNoticeId,
                targetType = saved.targetType,
                failureSource = saved.failureSource,
                processingJobId = saved.processingJobId,
                duplicate = existing != null,
            )
        }

        override fun lockOrCreateTechnicalState(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
            createdAt: OffsetDateTime,
        ): BidNoticeBaseAmountTechnicalStateResult =
            states.getOrPut(targetType) {
                BidNoticeBaseAmountTechnicalStateResult(
                    technicalStatus = BidNoticeBaseAmountTechnicalStatus.ACTIVE,
                    consecutiveFailureCount = 0,
                    technicalRetryAt = null,
                    needsReviewAt = null,
                )
            }

        override fun findTechnicalState(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
        ): BidNoticeBaseAmountTechnicalStateResult? = states[targetType]

        override fun updateTechnicalState(command: BidNoticeBaseAmountTechnicalStateUpdateCommand) {
            updateCommands += command
            states[command.targetType] =
                BidNoticeBaseAmountTechnicalStateResult(
                    technicalStatus = command.technicalStatus,
                    consecutiveFailureCount = command.consecutiveFailureCount,
                    technicalRetryAt = command.technicalRetryAt,
                    needsReviewAt = command.needsReviewAt,
                )
        }

        override fun resetTechnicalState(command: BidNoticeBaseAmountTechnicalStateResetCommand) {
            resetCommands += command
        }

        override fun findResumeTargetForUpdate(
            bidNoticeId: Long,
            targetType: BidNoticeBaseAmountCollectionTargetType,
        ): BidNoticeBaseAmountTechnicalStateResumeLockResult? = error("호출되지 않습니다.")

        override fun resumeTechnicalState(command: BidNoticeBaseAmountTechnicalStateResumeCommand) {
            error("호출되지 않습니다.")
        }

        fun state(targetType: BidNoticeBaseAmountCollectionTargetType): BidNoticeBaseAmountTechnicalStateResult =
            requireNotNull(states[targetType])
    }

    private companion object {
        private const val COLLECTION_RUN_ID = 81L
        private const val BID_NOTICE_ID = 71L
        private const val REQUEST_KEY = "base-amount-recheck-81"
        private val NOW = OffsetDateTime.parse("2026-07-29T06:00:00Z")
    }
}
