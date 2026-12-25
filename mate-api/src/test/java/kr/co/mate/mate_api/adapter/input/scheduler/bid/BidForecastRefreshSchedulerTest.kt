package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshResult
import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastRefreshUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

class BidForecastRefreshSchedulerTest {
    @Test
    fun `한 번 실패해도 다음 차례에 다시 만든다`() {
        val results =
            ArrayDeque(listOf({ error("연결 끊김") }, { BidForecastRefreshResult(0, 0) }, { BidForecastRefreshResult(3, 0) }))
        val scheduler = BidForecastRefreshScheduler(BidForecastRefreshUseCase { results.removeFirst()() })

        repeat(3) { assertDoesNotThrow { scheduler.refresh() } }

        assertThat(results).isEmpty()
    }
}
