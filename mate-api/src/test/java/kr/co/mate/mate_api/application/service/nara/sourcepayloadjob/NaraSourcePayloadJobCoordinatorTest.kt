package kr.co.mate.mate_api.application.service.nara.sourcepayloadjob

import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.NaraSourcePayloadProcessingJobPort
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobClaimCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobCompleteCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobExhaustedFailureCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobInsertCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.command.NaraSourcePayloadJobMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.query.NaraSourcePayloadJobRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobClaimResult
import kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobInsertResult
import kr.co.mate.mate_api.application.service.bid.baseamount.job.BidNoticeBaseAmountSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.bidnoticelist.job.BidNoticeListSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.bidresult.job.BidNoticeResultSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.licenselimit.job.BidNoticeLicenseLimitSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.participationregion.job.BidNoticeParticipationRegionSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.bid.purchaseitem.job.BidNoticePurchaseItemSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadJobStatus
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import kr.co.mate.mate_api.global.exception.MateException
import kr.co.mate.mate_api.global.exception.NaraRangeCollectionErrorCode
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatThrownBy
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.UUID

class NaraSourcePayloadJobCoordinatorTest {
    private val clock = Clock.fixed(Instant.parse("2026-07-13T01:00:00Z"), ZoneOffset.ofHours(9))
    private val guard =
        mock(NaraSourcePayloadJobWriteGuard::class.java) {
            when (it.method.name) {
                "beginClaim", "beginOwned" -> mock(NaraSourcePayloadJobWriteContext.Legacy::class.java)
                "verifyLockedClaim" -> it.arguments[1]
                else -> null
            }
        }
    private val properties = SourcePayloadProperties()
    private val policy = BidNoticeParticipationRegionSourcePayloadJobPolicy(properties)
    private val bidNoticeListPolicy = BidNoticeListSourcePayloadJobPolicy(properties)
    private val licenseLimitPolicy = BidNoticeLicenseLimitSourcePayloadJobPolicy(properties)
    private val baseAmountPolicy = BidNoticeBaseAmountSourcePayloadJobPolicy(properties)
    private val purchaseItemPolicy = BidNoticePurchaseItemSourcePayloadJobPolicy(properties)
    private val industryPolicy = IndustrySourcePayloadJobPolicy(SourcePayloadProperties())
    private val bidResultPolicy = BidNoticeResultSourcePayloadJobPolicy(properties)
    private val policyRegistry =
        NaraSourcePayloadJobPolicyRegistry(
            listOf(policy, bidNoticeListPolicy, licenseLimitPolicy, baseAmountPolicy, purchaseItemPolicy, bidResultPolicy, industryPolicy),
        )

    @Test
    @DisplayName("선점한 Job은 등록된 handler에서 준비하고 결과를 확정한다")
    fun process_claimedJob_preparesAndFinalizes() {
        val port = RecordingJobPort()
        val handler = RecordingHandler()
        val coordinator = coordinator(port, handler)

        coordinator.process(JOB_ID)

        assertThat(handler.preparedJobIds).containsExactly(JOB_ID)
        assertThat(handler.finalizedJobIds).containsExactly(JOB_ID)
        assertThat(port.retryCommand).isNull()
        assertThat(port.failedCommand).isNull()
    }

    @Test
    @DisplayName("선점에 실패한 Job은 handler와 실패 기록을 호출하지 않는다")
    fun process_unclaimedJob_skipsHandlerAndFailureRecording() {
        val claimService = mock(NaraSourcePayloadJobClaimService::class.java)
        val handlerRegistry = mock(NaraSourcePayloadJobHandlerRegistry::class.java)
        val failureService = mock(NaraSourcePayloadJobFailureService::class.java)
        `when`(claimService.claim(JOB_ID)).thenReturn(null)

        NaraSourcePayloadJobCoordinator(claimService, handlerRegistry, failureService).process(JOB_ID)

        verifyNoInteractions(handlerRegistry, failureService)
    }

    @Test
    @DisplayName("작업권을 잃은 handler는 실패 상태로 기록하지 않는다")
    fun process_handlerLosesClaim_doesNotRecordFailure() {
        val port = RecordingJobPort()
        val handler = RecordingHandler(finalizeResult = false)
        val coordinator = coordinator(port, handler)

        coordinator.process(JOB_ID)

        assertThat(port.retryCommand).isNull()
        assertThat(port.failedCommand).isNull()
    }

    @Test
    @DisplayName("일시적 처리 오류는 남은 시도가 있으면 RETRY_WAIT로 기록한다")
    fun process_transientFailure_marksRetryWait() {
        val port = RecordingJobPort(attemptCount = 1)
        val handler = RecordingHandler(failure = IllegalStateException("temporary database failure"))
        val coordinator = coordinator(port, handler)

        coordinator.process(JOB_ID)

        assertThat(port.retryCommand?.jobId).isEqualTo(JOB_ID)
        assertThat(port.retryCommand?.nextRetryAt).isEqualTo(OffsetDateTime.parse("2026-07-13T10:01:00+09:00"))
        assertThat(port.failedCommand).isNull()
    }

    @Test
    @DisplayName("영구 오류와 최대 시도 오류는 자동 재시도 없이 FAILED로 기록한다")
    fun process_permanentOrExhaustedFailure_marksFailed() {
        val permanentPort = RecordingJobPort(attemptCount = 1)
        coordinator(permanentPort, RecordingHandler(NaraSourcePayloadJobPermanentException("missing payload"))).process(JOB_ID)

        val exhaustedPort = RecordingJobPort(attemptCount = 3)
        coordinator(exhaustedPort, RecordingHandler(IllegalStateException("still unavailable"))).process(JOB_ID)

        assertThat(permanentPort.failedCommand?.jobId).isEqualTo(JOB_ID)
        assertThat(permanentPort.retryCommand).isNull()
        assertThat(exhaustedPort.failedCommand?.jobId).isEqualTo(JOB_ID)
        assertThat(exhaustedPort.retryCommand).isNull()
    }

    @Test
    @DisplayName("실패 상태 기록 자체가 실패해도 worker 예외를 밖으로 전파하지 않는다")
    fun process_failureRecordingFailure_doesNotPropagate() {
        val claimService = mock(NaraSourcePayloadJobClaimService::class.java)
        val handlerRegistry = mock(NaraSourcePayloadJobHandlerRegistry::class.java)
        val failureService = mock(NaraSourcePayloadJobFailureService::class.java)
        val failure = IllegalStateException("temporary failure")
        val handler = RecordingHandler(failure = failure)
        val claim =
            RecordingJobPort().claim(
                NaraSourcePayloadJobClaimCommand(
                    jobId = JOB_ID,
                    processingToken = UUID.randomUUID(),
                    claimedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
                    staleStartedBefore = OffsetDateTime.parse("2026-07-13T09:55:00+09:00"),
                    maxProcessingAttempts = 3,
                ),
            )
        `when`(claimService.claim(JOB_ID)).thenReturn(claim)
        `when`(handlerRegistry.get(NaraSourcePayloadType.PARTICIPATION_REGION)).thenReturn(handler)
        doThrow(IllegalStateException("failure state write failed"))
            .`when`(failureService)
            .recordFailure(claim, failure, false)

        NaraSourcePayloadJobCoordinator(claimService, handlerRegistry, failureService).process(JOB_ID)

        verify(failureService).recordFailure(claim, failure, false)
    }

    @Test
    @DisplayName("현재 지원하는 Job 종류의 handler가 누락되거나 중복되면 registry 생성을 거부한다")
    fun handlerRegistry_missingOrDuplicateHandler_throwsIllegalArgumentException() {
        val duplicateHandlers = listOf(RecordingHandler(), RecordingHandler())

        assertThatThrownBy {
            NaraSourcePayloadJobHandlerRegistry(emptyList(), policyRegistry)
        }.isInstanceOf(IllegalArgumentException::class.java)
        assertThatThrownBy {
            NaraSourcePayloadJobHandlerRegistry(duplicateHandlers, policyRegistry)
        }.isInstanceOf(IllegalArgumentException::class.java)
    }

    @Test
    fun process_claimWriteRejection_neverInvokesHandlerOrFailure() {
        listOf(
            NaraRangeCollectionErrorCode.WRITE_FENCED,
            NaraRangeCollectionErrorCode.INVALID_HISTORY,
            NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION,
        ).forEach { code ->
            val claims = mock(NaraSourcePayloadJobClaimService::class.java)
            val handlers = mock(NaraSourcePayloadJobHandlerRegistry::class.java)
            val failures = mock(NaraSourcePayloadJobFailureService::class.java)
            `when`(claims.claim(JOB_ID)).thenThrow(MateException(code))
            NaraSourcePayloadJobCoordinator(claims, handlers, failures).process(JOB_ID)
            verifyNoInteractions(handlers, failures)
        }
    }

    @Test
    fun process_handlerWriteRejection_neverConsumesTechnicalFailure() {
        listOf(
            NaraRangeCollectionErrorCode.WRITE_FENCED,
            NaraRangeCollectionErrorCode.INVALID_HISTORY,
            NaraRangeCollectionErrorCode.INVALID_WRITE_TRANSACTION,
        ).forEach { code ->
            val port = RecordingJobPort()
            coordinator(port, RecordingHandler(MateException(code))).process(JOB_ID)
            assertThat(port.retryCommand).isNull()
            assertThat(port.failedCommand).isNull()
        }
    }

    private fun coordinator(
        port: RecordingJobPort,
        handler: RecordingHandler,
    ): NaraSourcePayloadJobCoordinator {
        val claimService = NaraSourcePayloadJobClaimService(port, policyRegistry, clock, guard)
        val handlerRegistry =
            NaraSourcePayloadJobHandlerRegistry(
                listOf(
                    handler,
                    BidNoticeListNoopHandler,
                    LicenseLimitNoopHandler,
                    BaseAmountNoopHandler,
                    PurchaseItemNoopHandler,
                    BidResultNoopHandler,
                    IndustryNoopHandler,
                ),
                policyRegistry,
            )
        val terminalRegistry =
            NaraSourcePayloadJobTerminalFailureHandlerRegistry(listOf(BaseAmountTerminalNoopFailureHandler))
        val failureService = NaraSourcePayloadJobFailureService(port, policyRegistry, terminalRegistry, clock, guard)
        return NaraSourcePayloadJobCoordinator(claimService, handlerRegistry, failureService)
    }

    private class RecordingHandler(
        private val failure: RuntimeException? = null,
        private val finalizeResult: Boolean = true,
    ) : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
        val preparedJobIds = mutableListOf<Long>()
        val finalizedJobIds = mutableListOf<Long>()

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult {
            preparedJobIds += claim.jobId
            failure?.let { throw it }
            return PreparedResult
        }

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean {
            finalizedJobIds += claim.jobId
            return finalizeResult
        }
    }

    private data object PreparedResult : NaraSourcePayloadJobPreparedResult {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION
    }

    private data object BidNoticeListNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_NOTICE_LIST

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object LicenseLimitNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.LICENSE_LIMIT

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object BaseAmountNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object PurchaseItemNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.PURCHASE_ITEM

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object BidResultNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BID_RESULT

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object IndustryNoopHandler : NaraSourcePayloadJobHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.INDUSTRY_MASTER

        override fun prepare(claim: NaraSourcePayloadJobClaimResult): NaraSourcePayloadJobPreparedResult = error("호출되지 않습니다.")

        override fun finalize(
            claim: NaraSourcePayloadJobClaimResult,
            preparedResult: NaraSourcePayloadJobPreparedResult,
        ): Boolean = error("호출되지 않습니다.")
    }

    private data object BaseAmountTerminalNoopFailureHandler : NaraSourcePayloadJobTerminalFailureHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT

        override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) = Unit
    }

    private class RecordingJobPort(
        private val attemptCount: Int = 1,
    ) : NaraSourcePayloadProcessingJobPort {
        var retryCommand: NaraSourcePayloadJobMarkRetryWaitCommand? = null
        var failedCommand: NaraSourcePayloadJobMarkFailedCommand? = null

        override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = null

        override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult = error("호출되지 않습니다.")

        override fun findPayloadType(jobId: Long): NaraSourcePayloadType = NaraSourcePayloadType.PARTICIPATION_REGION

        override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult =
            NaraSourcePayloadJobClaimResult(
                jobId = command.jobId,
                payloadType = NaraSourcePayloadType.PARTICIPATION_REGION,
                requestKey = "request-key",
                processingToken = command.processingToken,
                status = NaraSourcePayloadJobStatus.PROCESSING,
                processingAttemptCount = attemptCount,
                processingStartedAt = command.claimedAt,
                itemCount = 1,
                collectionRunId = null,
                collectionOperation = null,
                pageNo = null,
            )

        override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean {
            retryCommand = command
            return true
        }

        override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean {
            failedCommand = command
            return true
        }

        override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

        override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> = error("호출되지 않습니다.")

        override fun findExhaustedRecoveryCandidateForUpdate(command: NaraSourcePayloadJobExhaustedFailureCommand) = error("호출되지 않습니다.")

        override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean =
            error("호출되지 않습니다.")

        override fun findClaimForUpdate(
            jobId: Long,
            processingToken: UUID,
        ): NaraSourcePayloadJobClaimResult? =
            claim(
                NaraSourcePayloadJobClaimCommand(
                    jobId = jobId,
                    processingToken = processingToken,
                    claimedAt = OffsetDateTime.parse("2026-07-13T10:00:00+09:00"),
                    staleStartedBefore = OffsetDateTime.parse("2026-07-13T09:55:00+09:00"),
                    maxProcessingAttempts = 3,
                ),
            )

        override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = error("호출되지 않습니다.")
    }

    private companion object {
        private const val JOB_ID = 10L
    }
}
