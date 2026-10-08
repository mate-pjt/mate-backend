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
import kr.co.mate.mate_api.application.service.bid.purchaseitem.job.BidNoticePurchaseItemSourcePayloadJobPolicy
import kr.co.mate.mate_api.application.service.industry.sourcepayload.job.IndustrySourcePayloadJobPolicy
import kr.co.mate.mate_api.domain.nara.entity.enums.NaraSourcePayloadType
import kr.co.mate.mate_api.global.config.properties.SourcePayloadProperties
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import java.time.Clock
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.util.UUID

class NaraSourcePayloadJobRecoveryServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-07-13T01:00:00Z"), ZoneId.of("Asia/Seoul"))
    private val guard =
        mock(NaraSourcePayloadJobWriteGuard::class.java) {
            if (it.method.name == "beginExhausted") mock(NaraSourcePayloadJobWriteContext.Legacy::class.java) else null
        }
    private val bidNoticeListPolicy = BidNoticeListSourcePayloadJobPolicy(SourcePayloadProperties())
    private val licenseLimitPolicy = BidNoticeLicenseLimitSourcePayloadJobPolicy(SourcePayloadProperties())
    private val baseAmountPolicy = BidNoticeBaseAmountSourcePayloadJobPolicy(SourcePayloadProperties())
    private val purchaseItemPolicy = BidNoticePurchaseItemSourcePayloadJobPolicy(SourcePayloadProperties())
    private val industryPolicy = IndustrySourcePayloadJobPolicy(SourcePayloadProperties())
    private val bidResultPolicy = BidNoticeResultSourcePayloadJobPolicy(SourcePayloadProperties())
    private val policy =
        object : NaraSourcePayloadJobPolicy {
            override val payloadType = NaraSourcePayloadType.PARTICIPATION_REGION
            override val processingTimeout: Duration = Duration.ofMinutes(5)
            override val retryDelay: Duration = Duration.ofMinutes(1)
            override val maxProcessingAttempts: Int = 3
            override val recoveryBatchSize: Int = 100
        }

    @Test
    @DisplayName("5분 timeout과 최대 세 번 정책으로 복구 후보를 조회해 Job ID를 다시 제출한다")
    fun recover_dispatchesCandidatesWithPayloadPolicy() {
        val port = FakeProcessingJobPort(candidateIds = listOf(11L, 12L), exhaustedFailedCount = 1)
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        val service = createService(port, dispatcher)

        val result = service.recover()

        assertThat(port.exhaustedCommand?.staleStartedBefore?.toInstant()).isEqualTo(clock.instant().minusSeconds(300))
        assertThat(port.exhaustedCommand?.maxProcessingAttempts).isEqualTo(3)
        assertThat(port.recoveryQuery?.staleStartedBefore?.toInstant()).isEqualTo(clock.instant().minusSeconds(300))
        assertThat(port.recoveryQuery?.maxProcessingAttempts).isEqualTo(3)
        assertThat(port.recoveryQuery?.limit).isEqualTo(100)
        verify(dispatcher).dispatch(11L)
        verify(dispatcher).dispatch(12L)
        assertThat(result.candidateCount).isEqualTo(2)
        assertThat(result.submittedCount).isEqualTo(2)
        assertThat(result.submissionFailedCount).isZero()
        assertThat(result.exhaustedFailedCount).isEqualTo(1)
    }

    @Test
    @DisplayName("대기열 제출 실패는 Job 상태를 변경하지 않고 실패 건수로만 남긴다")
    fun recover_dispatchFailure_countsFailureAndContinues() {
        val port = FakeProcessingJobPort(candidateIds = listOf(11L, 12L, 13L), exhaustedFailedCount = 0)
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)
        doThrow(IllegalStateException("queue saturated")).`when`(dispatcher).dispatch(12L)
        val service = createService(port, dispatcher)

        val result = service.recover()

        verify(dispatcher).dispatch(11L)
        verify(dispatcher).dispatch(12L)
        verify(dispatcher).dispatch(13L)
        assertThat(result.submittedCount).isEqualTo(2)
        assertThat(result.submissionFailedCount).isEqualTo(1)
        assertThat(port.markFailedCommands).isEmpty()
        assertThat(port.retryWaitCommands).isEmpty()
    }

    @Test
    @DisplayName("복구 후보가 없으면 Job을 제출하지 않고 모든 결과 건수를 0으로 반환한다")
    fun recover_withoutCandidates_returnsZeroCounts() {
        val port = FakeProcessingJobPort(candidateIds = emptyList(), exhaustedFailedCount = 0)
        val dispatcher = mock(NaraSourcePayloadJobDispatcher::class.java)

        val result = createService(port, dispatcher).recover()

        assertThat(result.candidateCount).isZero()
        assertThat(result.submittedCount).isZero()
        assertThat(result.submissionFailedCount).isZero()
        assertThat(result.exhaustedFailedCount).isZero()
    }

    private fun createService(
        port: NaraSourcePayloadProcessingJobPort,
        dispatcher: NaraSourcePayloadJobDispatcher,
    ): NaraSourcePayloadJobRecoveryService =
        NaraSourcePayloadJobRecoveryService(
            processingJobPort = port,
            policyRegistry =
                NaraSourcePayloadJobPolicyRegistry(
                    listOf(
                        policy,
                        bidNoticeListPolicy,
                        licenseLimitPolicy,
                        baseAmountPolicy,
                        purchaseItemPolicy,
                        bidResultPolicy,
                        industryPolicy,
                    ),
                ),
            dispatcher = dispatcher,
            exhaustedFailureService =
                NaraSourcePayloadJobExhaustedFailureService(
                    port,
                    NaraSourcePayloadJobTerminalFailureHandlerRegistry(listOf(BaseAmountTerminalNoopHandler)),
                    guard,
                    clock,
                ),
            clock = clock,
        )

    private class FakeProcessingJobPort(
        private val candidateIds: List<Long>,
        private val exhaustedFailedCount: Int,
    ) : NaraSourcePayloadProcessingJobPort {
        var recoveryQuery: NaraSourcePayloadJobRecoveryCandidateQuery? = null
        var exhaustedCommand: NaraSourcePayloadJobExhaustedFailureCommand? = null
        val markFailedCommands = mutableListOf<NaraSourcePayloadJobMarkFailedCommand>()
        val retryWaitCommands = mutableListOf<NaraSourcePayloadJobMarkRetryWaitCommand>()

        override fun findByRequestKeyIncludingDeleted(requestKey: String): NaraSourcePayloadJobInsertResult? = null

        override fun findRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> {
            if (query.payloadType != NaraSourcePayloadType.PARTICIPATION_REGION) return emptyList()
            recoveryQuery = query
            return candidateIds
        }

        override fun findExhaustedRecoveryCandidateIds(query: NaraSourcePayloadJobRecoveryCandidateQuery): List<Long> =
            if (query.payloadType == NaraSourcePayloadType.PARTICIPATION_REGION) {
                (1..exhaustedFailedCount).map { 100L + it }
            } else {
                emptyList()
            }

        override fun findExhaustedRecoveryCandidateForUpdate(
            command: NaraSourcePayloadJobExhaustedFailureCommand,
        ): kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result.NaraSourcePayloadJobExhaustedCandidateResult? {
            exhaustedCommand = command
            return kr.co.mate.mate_api.application.port.out.nara.sourcepayloadjob.result
                .NaraSourcePayloadJobExhaustedCandidateResult(
                    jobId = command.jobId,
                    payloadType = command.payloadType,
                    requestKey = "request-${command.jobId}",
                    collectionRunId = null,
                    collectionOperation = null,
                )
        }

        override fun markExhaustedRecoveryCandidateFailed(command: NaraSourcePayloadJobExhaustedFailureCommand): Boolean = true

        override fun markRetryWait(command: NaraSourcePayloadJobMarkRetryWaitCommand): Boolean {
            retryWaitCommands += command
            return true
        }

        override fun markFailed(command: NaraSourcePayloadJobMarkFailedCommand): Boolean {
            markFailedCommands += command
            return true
        }

        override fun insertIfAbsent(command: NaraSourcePayloadJobInsertCommand): NaraSourcePayloadJobInsertResult = unused()

        override fun findPayloadType(jobId: Long): NaraSourcePayloadType? = unused()

        override fun claim(command: NaraSourcePayloadJobClaimCommand): NaraSourcePayloadJobClaimResult? = unused()

        override fun findClaimForUpdate(
            jobId: Long,
            processingToken: UUID,
        ): NaraSourcePayloadJobClaimResult? = unused()

        override fun complete(command: NaraSourcePayloadJobCompleteCommand): Boolean = unused()

        private fun unused(): Nothing = error("이 테스트에서 사용하지 않는 port 메서드입니다.")
    }

    private data object BaseAmountTerminalNoopHandler : NaraSourcePayloadJobTerminalFailureHandler {
        override val payloadType: NaraSourcePayloadType = NaraSourcePayloadType.BASE_AMOUNT

        override fun handle(context: NaraSourcePayloadJobTerminalFailureContext) = Unit
    }
}
