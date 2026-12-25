package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify

class BidderRankingRefreshSchedulerTest {
    @Test
    fun `한 번 실패해도 다음 차례에 다시 만든다`() {
        val useCase = mock(BidderRankingUseCase::class.java)
        doThrow(IllegalStateException("연결 끊김")).doNothing().`when`(useCase).refresh()
        val scheduler = BidderRankingRefreshScheduler(useCase)

        repeat(2) { assertDoesNotThrow { scheduler.refresh() } }

        verify(useCase, times(2)).refresh()
    }
}
