package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.adapter.input.scheduler.bid.BidNoticeBaseAmountManualCollectionRecoveryScheduler
import kr.co.mate.mate_api.application.port.out.bid.baseamount.BidNoticeBaseAmountManualCollectionTriggerPort
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountManualCollectionRequestedEventListener
import kr.co.mate.mate_api.application.service.bid.baseamount.event.BidNoticeBaseAmountManualCollectionRequestedPayload
import kr.co.mate.mate_api.global.event.MateEvent
import org.assertj.core.api.Assertions.assertThat
import org.assertj.core.api.Assertions.assertThatCode
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import org.mockito.Mockito.doThrow
import org.mockito.Mockito.mock
import org.mockito.Mockito.`when`
import java.time.Clock
import java.time.Instant
import java.time.ZoneOffset

class BidNoticeBaseAmountManualCollectionBoundaryTest {
    @DisplayName("commit 이후 실행 트리거 실패는 요청 트랜잭션 밖에서 흡수되어 안전망 재처리를 허용한다")
    @Test
    fun eventListener_triggerFailure_doesNotEscape() {
        val listener =
            BidNoticeBaseAmountManualCollectionRequestedEventListener(
                BidNoticeBaseAmountManualCollectionTriggerPort {
                    throw IllegalStateException("airflow unavailable")
                },
            )

        assertThatCode { listener.handle(event()) }.doesNotThrowAnyException()
    }

    @DisplayName("stale 복구 스케줄 한 번의 실패는 다음 주기 실행을 막지 않는다")
    @Test
    fun recoveryScheduler_failure_doesNotEscape() {
        val service = mock(BidNoticeBaseAmountManualCollectionRecoveryService::class.java)
        doThrow(IllegalStateException("database unavailable")).`when`(service).recover()
        val scheduler = BidNoticeBaseAmountManualCollectionRecoveryScheduler(service)

        assertThatCode { scheduler.recover() }.doesNotThrowAnyException()
    }

    @DisplayName("stale 복구 스케줄은 후보가 없거나 여러 건이어도 정상 종료한다")
    @Test
    fun recoveryScheduler_successfulCounts_completeNormally() {
        listOf(0, 3).forEach { count ->
            val service = mock(BidNoticeBaseAmountManualCollectionRecoveryService::class.java)
            `when`(service.recover()).thenReturn(count)
            val scheduler = BidNoticeBaseAmountManualCollectionRecoveryScheduler(service)

            assertThatCode { scheduler.recover() }.doesNotThrowAnyException()
            assertThat(service.recover()).isEqualTo(count)
        }
    }

    private fun event() =
        MateEvent.create(
            BidNoticeBaseAmountManualCollectionRequestedPayload(requestId = 71L),
            Clock.fixed(Instant.parse("2026-07-29T01:00:00Z"), ZoneOffset.UTC),
        )
}
