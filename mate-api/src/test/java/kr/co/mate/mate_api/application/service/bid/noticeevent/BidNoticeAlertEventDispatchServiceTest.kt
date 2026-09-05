package kr.co.mate.mate_api.application.service.bid.noticeevent

import kr.co.mate.mate_api.application.port.out.bid.noticeevent.BidNoticeAlertEventDispatchPort
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.command.BidNoticeAlertEventDispatchCommand
import kr.co.mate.mate_api.application.port.out.bid.noticeevent.result.BidNoticeAlertEventDispatchResult
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.Test
import org.mockito.Mockito.mock
import org.mockito.Mockito.verify
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BidNoticeAlertEventDispatchServiceTest {
    private val port: BidNoticeAlertEventDispatchPort = mock()
    private val clock = Clock.fixed(Instant.parse("2026-09-04T08:00:00Z"), ZoneOffset.UTC)
    private val service = BidNoticeAlertEventDispatchService(port, clock)

    @Test
    fun `공개 공고 범위와 한 번 얻은 생성 시각을 전달하고 완료한 사건 수를 반환한다`() {
        val command = BidNoticeAlertEventDispatchCommand(setOf(3L, 1L), clock.instant().atOffset(ZoneOffset.UTC))
        `when`(port.dispatch(command)).thenReturn(BidNoticeAlertEventDispatchResult(2))

        val result = service.dispatchPublishedNotices(setOf(3L, 1L))

        assertThat(result.dispatchedEventCount).isEqualTo(2)
        verify(port).dispatch(command)
    }

    @Test
    fun `공고 범위가 비면 저장 계층을 호출하지 않는다`() {
        assertThat(service.dispatchPublishedNotices(emptySet()).dispatchedEventCount).isZero()
    }
}
