package kr.co.mate.mate_api.application.service.bid.baseamount

import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckPolicy
import kr.co.mate.mate_api.domain.bid.service.BidNoticeBaseAmountRecheckSchedule
import org.assertj.core.api.Assertions.assertThat
import org.junit.jupiter.api.DisplayName
import org.junit.jupiter.api.Test
import java.time.OffsetDateTime

class BidNoticeBaseAmountRecheckPolicyTest {
    @Test
    @DisplayName("입찰마감 30일째에는 늦은 시각에도 조회할 수 있고 다음 날부터 만료된다")
    fun expiration_usesSeoulCalendarDate() {
        val bidEndAt = OffsetDateTime.parse("2026-07-01T10:00:00+09:00")

        assertThat(
            BidNoticeBaseAmountRecheckPolicy.isExpired(
                OffsetDateTime.parse("2026-07-31T23:59:59+09:00"),
                bidEndAt,
            ),
        ).isFalse()
        assertThat(
            BidNoticeBaseAmountRecheckPolicy.isExpired(
                OffsetDateTime.parse("2026-08-01T00:00:00+09:00"),
                bidEndAt,
            ),
        ).isTrue()
    }

    @Test
    @DisplayName("마감 전에는 10분 뒤, 마감 후에는 다음 날로 재확인을 예약한다")
    fun nextSchedule_changesCadenceAtBidEnd() {
        val bidEndAt = OffsetDateTime.parse("2026-07-01T10:00:00+09:00")

        assertThat(
            BidNoticeBaseAmountRecheckPolicy.nextSchedule(
                OffsetDateTime.parse("2026-07-01T09:00:00+09:00"),
                bidEndAt,
            ),
        ).isEqualTo(
            BidNoticeBaseAmountRecheckSchedule.Next(
                OffsetDateTime.parse("2026-07-01T09:10:00+09:00"),
            ),
        )
        assertThat(
            BidNoticeBaseAmountRecheckPolicy.nextSchedule(
                OffsetDateTime.parse("2026-07-01T10:00:05+09:00"),
                bidEndAt,
            ),
        ).isEqualTo(
            BidNoticeBaseAmountRecheckSchedule.Next(
                OffsetDateTime.parse("2026-07-02T10:00:05+09:00"),
            ),
        )
    }

    @Test
    @DisplayName("마지막 조회일의 결과는 같은 completion에서 즉시 재확인 종료로 판정한다")
    fun nextSchedule_onLastCheckDate_isExhausted() {
        val schedule =
            BidNoticeBaseAmountRecheckPolicy.nextSchedule(
                checkedAt = OffsetDateTime.parse("2026-07-31T22:15:00+09:00"),
                bidEndAt = OffsetDateTime.parse("2026-07-01T10:00:00+09:00"),
            )

        assertThat(schedule).isEqualTo(BidNoticeBaseAmountRecheckSchedule.Exhausted)
    }
}
