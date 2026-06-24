package kr.co.mate.mate_api.adapter.input.scheduler.bid

import kr.co.mate.mate_api.adapter.input.scheduler.bid.BidNoticeSyncScheduler
import kr.co.mate.mate_api.application.port.input.bid.notice.BidNoticeSyncUseCase
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.extension.ExtendWith
import org.mockito.InjectMocks
import org.mockito.Mock
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.times
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import org.mockito.junit.jupiter.MockitoExtension
import java.time.Clock
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId

@ExtendWith(MockitoExtension::class)
class BidNoticeSyncSchedulerTest {
    @Mock
    private lateinit var bidNoticeSyncUseCase: BidNoticeSyncUseCase

    @Mock
    private lateinit var clock: Clock

    @InjectMocks
    private lateinit var bidNoticeSyncScheduler: BidNoticeSyncScheduler

    @Test
    @DisplayName("정상호출시_정확한_TimeWindow_파라미터가_전달됨")
    fun syncBidNotices_NormalExecution_PassesTimeWindowCorrectly() {
        val fixedClock = Clock.fixed(Instant.parse("2024-01-01T10:00:00Z"), ZoneId.of("UTC"))
        `when`(clock.instant()).thenReturn(fixedClock.instant())
        `when`(clock.zone).thenReturn(fixedClock.zone)
        val expectedTo = LocalDateTime.now(fixedClock)
        val expectedFrom = expectedTo.minusMinutes(30)

        bidNoticeSyncScheduler.syncBidNotices()

        verify(bidNoticeSyncUseCase, times(1)).syncNotices(expectedFrom, expectedTo)
    }

    @Test
    @DisplayName("Service계층에러발생시_크래시없이_에러로깅후_정상종료됨")
    fun syncBidNotices_UseCaseThrowsException_LogsErrorAndTerminatesGracefully() {
        val fixedClock = Clock.fixed(Instant.parse("2024-01-01T10:00:00Z"), ZoneId.of("UTC"))
        `when`(clock.instant()).thenReturn(fixedClock.instant())
        `when`(clock.zone).thenReturn(fixedClock.zone)
        val expectedTo = LocalDateTime.now(fixedClock)
        val expectedFrom = expectedTo.minusMinutes(30)

        doThrow(RuntimeException("의도된 예외")).`when`(bidNoticeSyncUseCase).syncNotices(expectedFrom, expectedTo)

        bidNoticeSyncScheduler.syncBidNotices()

        verify(bidNoticeSyncUseCase, times(1)).syncNotices(expectedFrom, expectedTo)
    }
}
