package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidForecastScoringUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow

class BidForecastScoringSchedulerTest {
    @Test
    fun `한 번 실패해도 다음 차례에 다시 넣어 본다`() {
        val results = ArrayDeque(listOf({ error("연결 끊김") }, { 0 }, { 3 }))
        val scheduler = BidForecastScoringScheduler(BidForecastScoringUseCase { results.removeFirst()() })

        repeat(3) { assertDoesNotThrow { scheduler.score() } }

        assertThat(results).isEmpty()
    }
}
