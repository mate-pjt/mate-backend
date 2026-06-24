package kr.co.mate.mate_api.application.service.bid.sourcepayload

import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessResult
import kr.co.mate.mate_api.application.port.input.bid.sourcepayload.SourcePayloadProcessingUseCase
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.SourcePayloadProcessingPort
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadClaimCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadCompleteCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadFailureSaveCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkFailedCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadMarkRetryWaitCommand
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.command.SourcePayloadRecoveryCandidateQuery
import kr.co.mate.mate_api.application.port.out.bid.sourcepayload.result.SourcePayloadClaimResult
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

class SourcePayloadRecoveryServiceTest {
    private val clock = Clock.fixed(Instant.parse("2026-06-24T00:00:00Z"), ZoneId.of("Asia/Seoul"))

    @Test
    @DisplayName("recovery 후보를 조회하고 dispatcher에 순서대로 제출한다")
    fun recover_dispatchesCandidates() {
        val port = FakeSourcePayloadProcessingPort(candidateIds = listOf(11L, 12L))
        val useCase = RecordingProcessingUseCase()
        val dispatcher = SourcePayloadProcessingDispatcher(useCase)
        val service = createService(port, dispatcher)

        val result = service.recover()

        assertThat(port.query?.now?.toInstant()).isEqualTo(clock.instant())
        assertThat(port.query?.staleStartedBefore?.toInstant()).isEqualTo(clock.instant().minusSeconds(300))
        assertThat(port.query?.limit).isEqualTo(10)
        assertThat(useCase.processedIds).containsExactly(11L, 12L)
        assertThat(result.candidateCount).isEqualTo(2)
        assertThat(result.submittedCount).isEqualTo(2)
        assertThat(result.submissionFailedCount).isZero()
    }

    @Test
    @DisplayName("recovery 후보가 없으면 dispatcher를 호출하지 않는다")
    fun recover_noCandidates_returnsZeroResult() {
        val port = FakeSourcePayloadProcessingPort(candidateIds = emptyList())
        val useCase = RecordingProcessingUseCase()
        val dispatcher = SourcePayloadProcessingDispatcher(useCase)
        val service = createService(port, dispatcher)

        val result = service.recover()

        assertThat(useCase.processedIds).isEmpty()
        assertThat(result.candidateCount).isZero()
        assertThat(result.submittedCount).isZero()
        assertThat(result.submissionFailedCount).isZero()
    }

    @Test
    @DisplayName("dispatcher 제출 실패는 실패 건수로 집계하고 다음 후보 처리를 계속한다")
    fun recover_dispatchFailure_countsFailureAndContinues() {
        val port = FakeSourcePayloadProcessingPort(candidateIds = listOf(11L, 12L, 13L))
        val dispatcher = mock(SourcePayloadProcessingDispatcher::class.java)
        doThrow(IllegalStateException("queue saturated")).`when`(dispatcher).dispatch(12L)
        val service = createService(port, dispatcher)

        val result = service.recover()

        verify(dispatcher).dispatch(11L)
        verify(dispatcher).dispatch(12L)
        verify(dispatcher).dispatch(13L)
        assertThat(result.candidateCount).isEqualTo(3)
        assertThat(result.submittedCount).isEqualTo(2)
        assertThat(result.submissionFailedCount).isEqualTo(1)
    }

    private fun createService(
        port: SourcePayloadProcessingPort,
        dispatcher: SourcePayloadProcessingDispatcher,
    ): SourcePayloadRecoveryService =
        SourcePayloadRecoveryService(
            sourcePayloadProcessingPort = port,
            dispatcher = dispatcher,
            properties =
                SourcePayloadProperties(
                    asyncConcurrency = 4,
                    processingTimeout = Duration.ofMinutes(5),
                    retryDelay = Duration.ofMinutes(1),
                    maxProcessingAttempts = 3,
                    recoveryFixedDelay = Duration.ofMinutes(1),
                    recoveryBatchSize = 10,
                    recoveryLockAtLeastFor = Duration.ofSeconds(5),
                    recoveryLockAtMostFor = Duration.ofMinutes(5),
                ),
            clock = clock,
        )

    private class RecordingProcessingUseCase : SourcePayloadProcessingUseCase {
        val processedIds = mutableListOf<Long>()

        override fun process(sourcePayloadId: Long): SourcePayloadProcessResult {
            processedIds += sourcePayloadId
            return SourcePayloadProcessResult.skipped(sourcePayloadId)
        }
    }

    private class FakeSourcePayloadProcessingPort(
        private val candidateIds: List<Long>,
    ) : SourcePayloadProcessingPort {
        var query: SourcePayloadRecoveryCandidateQuery? = null

        override fun findRecoveryCandidateIds(query: SourcePayloadRecoveryCandidateQuery): List<Long> {
            this.query = query
            return candidateIds
        }

        override fun claim(command: SourcePayloadClaimCommand): SourcePayloadClaimResult? = unused()

        override fun findClaimForUpdate(
            sourcePayloadId: Long,
            processingToken: UUID,
        ): SourcePayloadClaimResult? = unused()

        override fun saveFailures(commands: List<SourcePayloadFailureSaveCommand>) = unused()

        override fun complete(command: SourcePayloadCompleteCommand): Boolean = unused()

        override fun markRetryWait(command: SourcePayloadMarkRetryWaitCommand): Boolean = unused()

        override fun markFailed(command: SourcePayloadMarkFailedCommand): Boolean = unused()

        private fun unused(): Nothing = error("이 테스트에서 사용하지 않는 port 메서드입니다.")
    }
}
