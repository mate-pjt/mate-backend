package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.application.port.input.bid.analysis.BidderRankingUseCase
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertDoesNotThrow
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.springframework.core.env.StandardEnvironment
import org.springframework.scheduling.annotation.Scheduled
import org.springframework.scheduling.support.CronExpression
import java.time.ZoneId
import java.time.ZonedDateTime

class BidderRankingRefreshSchedulerTest {
    @Test
    fun `한 번 실패해도 다음 차례에 다시 만든다`() {
        val useCase = mock(BidderRankingUseCase::class.java)
        doThrow(IllegalStateException("연결 끊김")).doNothing().`when`(useCase).refresh()
        val scheduler = BidderRankingRefreshScheduler(useCase)

        repeat(2) { assertDoesNotThrow { scheduler.refresh() } }

        verify(useCase, times(2)).refresh()
    }

    @Test
    fun `서버를 켠 시각과 상관없이 한국 시각으로 정한 네 번만 돈다`() {
        val scheduled = BidderRankingRefreshScheduler::class.java.getMethod("refresh").getAnnotation(Scheduled::class.java)
        val cron = CronExpression.parse(StandardEnvironment().resolveRequiredPlaceholders(scheduled.cron))
        val startedAt = ZonedDateTime.of(2026, 12, 27, 0, 0, 0, 0, ZoneId.of(scheduled.zone))

        val runs = generateSequence(cron.next(startedAt)) { cron.next(it) }.take(5).map { it.toOffsetDateTime().toString() }

        assertThat(runs.toList()).containsExactly(
            "2026-12-27T05:40+09:00",
            "2026-12-27T11:40+09:00",
            "2026-12-27T17:40+09:00",
            "2026-12-27T23:40+09:00",
            "2026-12-28T05:40+09:00",
        )
        assertThat(scheduled.fixedDelayString).isEmpty()
        assertThat(scheduled.initialDelayString).isEmpty()
    }
}
