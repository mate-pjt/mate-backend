package kr.co.mate.mate_api.adapter.input.scheduler.nara

import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryResult
import kr.co.mate.mate_api.application.port.input.nara.sourcepayloadjob.NaraSourcePayloadJobRecoveryUseCase
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doReturn
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify

class NaraSourcePayloadJobRecoverySchedulerTest {
    @Test
    @DisplayName("스케줄 실행 시 공통 Job 복구 기능을 호출한다")
    fun recoverJobs_callsUseCase() {
        val useCase = mock(NaraSourcePayloadJobRecoveryUseCase::class.java)
        doReturn(NaraSourcePayloadJobRecoveryResult(2, 2, 0, 1)).`when`(useCase).recover()
        val scheduler = NaraSourcePayloadJobRecoveryScheduler(useCase)

        scheduler.recoverJobs()

        verify(useCase).recover()
    }

    @Test
    @DisplayName("복구 실행 오류는 스케줄러 밖으로 전파하지 않는다")
    fun recoverJobs_failure_doesNotEscapeScheduler() {
        val useCase = mock(NaraSourcePayloadJobRecoveryUseCase::class.java)
        doThrow(IllegalStateException("DB unavailable")).`when`(useCase).recover()
        val scheduler = NaraSourcePayloadJobRecoveryScheduler(useCase)

        scheduler.recoverJobs()

        verify(useCase).recover()
    }
}
